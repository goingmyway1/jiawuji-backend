package com.jiawuji.notification.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 每日 09:00 扫描临期（含开封 PAO）与耗材定期换新物品，生成个人级站内提醒。 */
@Component
public class ExpiryNotificationScheduler {

    private static final Logger log = LoggerFactory.getLogger(ExpiryNotificationScheduler.class);

    private final NotificationApplicationService notificationApplicationService;

    public ExpiryNotificationScheduler(NotificationApplicationService notificationApplicationService) {
        this.notificationApplicationService = notificationApplicationService;
    }

    @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Shanghai")
    public void scan() {
        try {
            notificationApplicationService.scanExpiry();
        } catch (RuntimeException ex) {
            log.error("过期提醒扫描失败", ex);
        }
        try {
            notificationApplicationService.scanReplacement();
        } catch (RuntimeException ex) {
            log.error("耗材换新提醒扫描失败", ex);
        }
    }
}
