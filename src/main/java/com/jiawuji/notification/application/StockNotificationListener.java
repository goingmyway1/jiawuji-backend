package com.jiawuji.notification.application;

import com.jiawuji.inventory.application.StockChangedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 库存状态跃迁时生成站内提醒。 */
@Component
public class StockNotificationListener {

    private final NotificationApplicationService notificationApplicationService;

    public StockNotificationListener(NotificationApplicationService notificationApplicationService) {
        this.notificationApplicationService = notificationApplicationService;
    }

    @EventListener
    public void onStockChanged(StockChangedEvent event) {
        notificationApplicationService.onStockChanged(event);
    }
}
