package com.jiawuji.notification.application;

import com.jiawuji.config.AppProperties;
import com.jiawuji.notification.infrastructure.NotificationRepository;
import com.jiawuji.notification.infrastructure.NotificationRepository.ExpiryInfo;
import com.jiawuji.notification.infrastructure.NotificationRepository.ItemInfo;
import com.jiawuji.notification.infrastructure.NotificationRepository.StockInfo;
import com.jiawuji.notification.infrastructure.NotificationRepository.Subscriber;
import com.jiawuji.notification.infrastructure.WxSubscribeMessageClient;
import com.jiawuji.notification.infrastructure.WxSubscribeMessageClient.SendResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** 一次性订阅消息：按成员额度与偏好下发库存、过期、家庭动态提醒。 */
@Service
public class SubscriptionMessageService {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionMessageService.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy年M月d日");
    private static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm");
    private static final int THING_MAX = 20;

    private final NotificationRepository notificationRepository;
    private final WxSubscribeMessageClient wxClient;
    private final AppProperties properties;

    public SubscriptionMessageService(NotificationRepository notificationRepository,
                                      WxSubscribeMessageClient wxClient, AppProperties properties) {
        this.notificationRepository = notificationRepository;
        this.wxClient = wxClient;
        this.properties = properties;
    }

    /** 库存偏低/缺货：向开启库存提醒且已授权的成员下发。 */
    public void sendStock(long familyId, long itemId) {
        String templateId = properties.getWx().getTemplates().getStock();
        if (!wxClient.configured(templateId)) {
            return;
        }
        ItemInfo item = notificationRepository.itemInfo(familyId, itemId).orElse(null);
        if (item == null) {
            return;
        }
        StockInfo stock = notificationRepository.stockInfo(familyId, itemId).orElse(null);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("thing1", value(thing(item.name())));
        data.put("number2", value(number(stock == null ? BigDecimal.ZERO : stock.quantity())));
        data.put("thing5", value(thing(stock == null || stock.locationName() == null
                || stock.locationName().isBlank() ? "未指定位置" : stock.locationName())));
        String page = "pkg-item/detail/index?id=" + itemId;
        for (Subscriber subscriber : notificationRepository.subscribers(familyId)) {
            if (!subscriber.subscribeEnabled() || !subscriber.stockAlert()) {
                continue;
            }
            dispatch(familyId, subscriber, "STOCK", templateId, page, data);
        }
    }

    /** 重点临期：只给对应成员发个人级提醒。 */
    public void sendExpiry(long familyId, long userId, long itemId, long days) {
        String templateId = properties.getWx().getTemplates().getExpiry();
        if (!wxClient.configured(templateId)) {
            return;
        }
        Optional<Subscriber> optional = notificationRepository.subscriber(familyId, userId);
        if (optional.isEmpty()) {
            return;
        }
        Subscriber subscriber = optional.get();
        if (!subscriber.subscribeEnabled() || !subscriber.expiryAlert()) {
            return;
        }
        ExpiryInfo item = notificationRepository.expiryInfo(familyId, itemId).orElse(null);
        if (item == null || item.expiryDate() == null) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("number4", value(number(item.quantity())));
        data.put("thing7", value(thing(item.name())));
        data.put("time6", value(date(item.expiryDate())));
        data.put("thing3", value(thing(item.note() == null || item.note().isBlank()
                ? "请尽快使用" : item.note())));
        data.put("number5", value(Long.toString(Math.max(days, 0))));
        dispatch(familyId, subscriber, "EXPIRY", templateId,
                "pkg-item/detail/index?id=" + itemId, data);
    }

    /** 家庭动态：通知除操作人外的成员。 */
    public void sendFamily(long familyId, long actorUserId, String changeType, String memberNickname) {
        String templateId = properties.getWx().getTemplates().getFamily();
        if (!wxClient.configured(templateId)) {
            return;
        }
        String familyName = notificationRepository.familyName(familyId).orElse("家庭");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("thing1", value(thing(changeType)));
        data.put("thing3", value(thing(familyName)));
        data.put("time4", value(datetime(LocalDateTime.now(ZONE))));
        data.put("thing2", value(thing(memberNickname == null || memberNickname.isBlank()
                ? "家人" : memberNickname)));
        for (Subscriber subscriber : notificationRepository.subscribers(familyId)) {
            if (subscriber.userId() == actorUserId
                    || !subscriber.subscribeEnabled() || !subscriber.familyAlert()) {
                continue;
            }
            dispatch(familyId, subscriber, "FAMILY", templateId, "pages/family/index", data);
        }
    }

    private void dispatch(long familyId, Subscriber subscriber, String templateCode,
                          String templateId, String page, Map<String, Object> data) {
        int limit = properties.getNotification().getDailyInstantLimit();
        if (notificationRepository.usedToday(subscriber.userId()) >= limit) {
            return;
        }
        Optional<Long> quota = notificationRepository.claimQuota(familyId, subscriber.userId(),
                templateCode);
        if (quota.isEmpty()) {
            return;
        }
        long quotaId = quota.get();
        SendResult result = wxClient.send(subscriber.openid(), templateId, page, data);
        if (result.success()) {
            notificationRepository.quotaSent(quotaId, result.msgId());
            log.info("订阅消息已发送：user={} template={} msgId={}", subscriber.userId(),
                    templateCode, result.msgId());
        } else {
            notificationRepository.quotaFailed(quotaId);
            log.warn("订阅消息发送失败：user={} template={} errcode={} err={}",
                    subscriber.userId(), templateCode, result.errcode(), result.errMsg());
        }
    }

    private static Map<String, String> value(String value) {
        return Map.of("value", value);
    }

    private static String thing(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.codePointCount(0, trimmed.length()) <= THING_MAX) {
            return trimmed;
        }
        int end = trimmed.offsetByCodePoints(0, THING_MAX);
        return trimmed.substring(0, end);
    }

    private static String number(BigDecimal value) {
        BigDecimal safe = value == null ? BigDecimal.ZERO : value;
        return safe.stripTrailingZeros().toPlainString();
    }

    private static String date(LocalDate date) {
        return DATE.format(date);
    }

    private static String datetime(LocalDateTime time) {
        return DATETIME.format(time);
    }
}
