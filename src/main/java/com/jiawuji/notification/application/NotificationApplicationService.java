package com.jiawuji.notification.application;

import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.web.PageResult;
import com.jiawuji.inventory.application.StockChangedEvent;
import com.jiawuji.notification.infrastructure.NotificationRepository;
import com.jiawuji.notification.infrastructure.NotificationRepository.ExpiryItem;
import com.jiawuji.notification.infrastructure.NotificationRepository.ExpiryTarget;
import com.jiawuji.notification.infrastructure.NotificationRepository.ItemInfo;
import com.jiawuji.notification.infrastructure.NotificationRepository.NotificationRow;
import com.jiawuji.notification.infrastructure.NotificationRepository.PreferenceRow;
import com.jiawuji.notification.infrastructure.NotificationRepository.ReplaceDueItem;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/** 站内通知、提醒偏好与一次性订阅额度。 */
@Service
public class NotificationApplicationService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final List<String> TEMPLATE_CODES = List.of("STOCK", "EXPIRY", "FAMILY");

    private final NotificationRepository notificationRepository;
    private final SubscriptionMessageService subscriptionMessageService;

    public NotificationApplicationService(NotificationRepository notificationRepository,
                                          SubscriptionMessageService subscriptionMessageService) {
        this.notificationRepository = notificationRepository;
        this.subscriptionMessageService = subscriptionMessageService;
    }

    public PageResult<NotificationView> page(long familyId, long userId, String filter, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        long total = notificationRepository.count(familyId, userId, filter);
        List<NotificationView> list = notificationRepository
                .page(familyId, userId, filter, (safePage - 1) * safeSize, safeSize).stream()
                .map(NotificationApplicationService::toView)
                .toList();
        return PageResult.of(list, total, safePage, safeSize);
    }

    public long unreadCount(long familyId, long userId) {
        return notificationRepository.unreadCount(familyId, userId);
    }

    public void markRead(long familyId, long userId, long notificationId) {
        NotificationRow row = notificationRepository.find(familyId, notificationId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "消息不存在"));
        if ("PERSONAL".equals(row.level()) && row.targetUserId() != null
                && row.targetUserId() != userId) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        notificationRepository.markRead(notificationId, userId);
    }

    public void markAllRead(long familyId, long userId) {
        notificationRepository.markAllRead(familyId, userId);
    }

    public PreferenceView preference(long familyId, long userId) {
        PreferenceRow row = notificationRepository.preference(familyId, userId)
                .orElse(PreferenceRow.DEFAULT);
        return new PreferenceView(row.stockAlert(), row.expiryAlert(), row.familyAlert(),
                row.expiryWindowDays(), row.subscribeEnabled(), row.dailySummaryHour(),
                notificationRepository.quotas(familyId, userId));
    }

    public PreferenceView savePreference(long familyId, long userId, PreferenceCommand command) {
        int window = command.expiryWindowDays() != null && List.of(7, 15, 30).contains(command.expiryWindowDays())
                ? command.expiryWindowDays()
                : 30;
        int hour = command.dailySummaryHour() != null
                && command.dailySummaryHour() >= 8 && command.dailySummaryHour() <= 21
                ? command.dailySummaryHour()
                : 9;
        notificationRepository.upsertPreference(familyId, userId, new PreferenceRow(
                command.stockAlert() == null || command.stockAlert(),
                command.expiryAlert() == null || command.expiryAlert(),
                command.familyAlert() == null || command.familyAlert(),
                window,
                command.subscribeEnabled() != null && command.subscribeEnabled(),
                hour));
        return preference(familyId, userId);
    }

    public PreferenceView recordSubscription(long familyId, long userId, String templateCode) {
        String code = templateCode == null ? "" : templateCode.trim().toUpperCase();
        if (!TEMPLATE_CODES.contains(code)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "不支持的订阅模板");
        }
        notificationRepository.addSubscription(familyId, userId, code);
        return preference(familyId, userId);
    }

    /** 库存状态跃迁为偏低/缺货时生成家庭级站内消息。 */
    public void onStockChanged(StockChangedEvent event) {
        String after = event.afterState();
        if (after == null || after.equals(event.beforeState())) {
            return;
        }
        if (!"LOW".equals(after) && !"OUT".equals(after)) {
            return;
        }
        if (!notificationRepository.anyStockAlertEnabled(event.familyId())) {
            return;
        }
        ItemInfo item = notificationRepository.itemInfo(event.familyId(), event.itemId()).orElse(null);
        if (item == null) {
            return;
        }
        String title = "OUT".equals(after) ? "物品缺货" : "库存偏低";
        String content = "OUT".equals(after)
                ? "「" + item.name() + "」已用完，记得补货"
                : "「" + item.name() + "」库存偏低，记得及时补货";
        boolean inserted = notificationRepository.insert(event.familyId(),
                "OUT".equals(after) ? "STOCK_OUT" : "STOCK_LOW",
                "FAMILY", null, item.id(), title, content,
                "STOCK:" + item.id() + ":" + event.logId());
        if (inserted) {
            subscriptionMessageService.sendStock(event.familyId(), item.id());
        }
    }

    /** 家庭动态：加入、退出、移除、角色变更、改名、解散等。 */
    public void notifyFamily(long familyId, long actorUserId, String changeType, String memberNickname,
                             String type, String title, String content) {
        if (!notificationRepository.anyFamilyAlertEnabled(familyId)) {
            return;
        }
        boolean inserted = notificationRepository.insert(familyId, type, "FAMILY", null, null,
                title, content, null);
        if (inserted) {
            subscriptionMessageService.sendFamily(familyId, actorUserId, changeType, memberNickname);
        }
    }

    public void notifyUser(long familyId, long targetUserId, String type, String title, String content) {
        notificationRepository.insert(familyId, type, "PERSONAL", targetUserId, null, title, content, null);
    }

    /** 每日扫描到期物品（含开封保质期 PAO），按每位成员的临期窗口生成个人级通知。 */
    public void scanExpiry() {
        LocalDate today = LocalDate.now(ZONE);
        for (Long familyId : notificationRepository.familyIdsWithExpiryItems()) {
            List<ExpiryTarget> targets = notificationRepository.expiryTargets(familyId);
            for (ExpiryTarget target : targets) {
                if (!target.expiryAlert()) {
                    continue;
                }
                int window = target.windowDays() <= 0 ? 30 : target.windowDays();
                for (ExpiryItem item : notificationRepository.expiryItems(familyId, today,
                        today.plusDays(window))) {
                    long days = ChronoUnit.DAYS.between(today, item.expiryDate());
                    String dedupe = "EXPIRY:" + item.id() + ":" + target.userId() + ":" + today;
                    if (days <= 7) {
                        boolean inserted = notificationRepository.insert(familyId, "EXPIRY_URGENT",
                                "PERSONAL", target.userId(), item.id(), "重点临期",
                                "「" + item.name() + "」还有 " + days + " 天到期", dedupe);
                        if (inserted) {
                            subscriptionMessageService.sendExpiry(familyId, target.userId(),
                                    item.id(), days);
                        }
                    } else {
                        notificationRepository.insert(familyId, "EXPIRY_SOON", "PERSONAL",
                                target.userId(), item.id(), "即将过期",
                                "「" + item.name() + "」将在 " + days + " 天后到期", dedupe);
                    }
                }
                for (ExpiryItem item : notificationRepository.expiredItems(familyId, today)) {
                    notificationRepository.insert(familyId, "EXPIRED", "PERSONAL", target.userId(),
                            item.id(), "已过期", "「" + item.name() + "」已过期，请及时处理",
                            "EXPIRED:" + item.id() + ":" + target.userId() + ":" + today);
                }
            }
        }
    }

    /** 每日扫描耗材定期换新（距下次换新 <= 3 天或已超期）。 */
    public void scanReplacement() {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate cutoff = today.plusDays(3);
        for (Long familyId : notificationRepository.familyIdsWithReplaceItems()) {
            List<ReplaceDueItem> dueItems = notificationRepository.replaceDueItems(familyId, cutoff);
            if (dueItems.isEmpty()) {
                continue;
            }
            for (ExpiryTarget target : notificationRepository.expiryTargets(familyId)) {
                if (!target.expiryAlert()) {
                    continue;
                }
                for (ReplaceDueItem item : dueItems) {
                    long days = ChronoUnit.DAYS.between(today, item.nextReplaceDate());
                    String content = days < 0
                            ? "「" + item.name() + "」已超建议换新期 " + (-days) + " 天，记得更换"
                            : (days == 0
                                ? "「" + item.name() + "」今天到达建议换新日"
                                : "「" + item.name() + "」还有 " + days + " 天需要换新");
                    String dedupe = "REPLACE:" + item.id() + ":" + target.userId() + ":" + today;
                    notificationRepository.insert(familyId, "REPLACE_DUE", "PERSONAL",
                            target.userId(), item.id(), "耗材换新提醒", content, dedupe);
                }
            }
        }
    }

    private static NotificationView toView(NotificationRow row) {
        return new NotificationView(row.id(), row.type(), row.level(), row.itemId(), row.title(),
                row.content(), row.createdAt(), row.isRead());
    }

    public record NotificationView(long id, String type, String level, Long itemId, String title,
                                   String content, LocalDateTime createdAt, boolean isRead) {
    }

    public record PreferenceView(boolean stockAlert, boolean expiryAlert, boolean familyAlert,
                                 int expiryWindowDays, boolean subscribeEnabled,
                                 int dailySummaryHour, Map<String, Integer> quotas) {
    }

    public record PreferenceCommand(Boolean stockAlert, Boolean expiryAlert, Boolean familyAlert,
                                    Integer expiryWindowDays, Boolean subscribeEnabled,
                                    Integer dailySummaryHour) {
    }
}
