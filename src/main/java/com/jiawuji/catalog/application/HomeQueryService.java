package com.jiawuji.catalog.application;

import com.jiawuji.auth.application.AuthApplicationService;
import com.jiawuji.catalog.infrastructure.HomeRepository;
import com.jiawuji.family.application.FamilyApplicationService;
import com.jiawuji.notification.application.NotificationApplicationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

@Service
public class HomeQueryService {
    private final FamilyApplicationService families;
    private final AuthApplicationService auth;
    private final NotificationApplicationService notifications;
    private final HomeRepository home;

    public HomeQueryService(FamilyApplicationService families, AuthApplicationService auth,
                            NotificationApplicationService notifications, HomeRepository home) {
        this.families = families;
        this.auth = auth;
        this.notifications = notifications;
        this.home = home;
    }

    /** 同一个只读事务内获取统计和预览，避免并发更新时数量与明细不一致。 */
    @Transactional(readOnly = true)
    public Overview overview(long userId) {
        var family = families.current(userId);
        long id = family.id();
        LocalDate cutoff = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(30);
        var counts = home.counts(id, cutoff);
        return new Overview(family, auth.getNickname(userId), counts, notifications.unreadCount(id, userId),
                counts.lowCount() + counts.outCount() > 0 ? home.lowStock(id) : List.of(),
                counts.expiringCount() > 0 ? home.expiring(id, cutoff) : List.of());
    }

    public record Overview(FamilyApplicationService.FamilyView family, AuthApplicationService.NicknameView profile,
                           HomeRepository.Counts counts, long unreadCount, List<HomeRepository.StockPreview> stock,
                           List<HomeRepository.ExpiryPreview> expiring) {}
}
