package com.jiawuji.inventory.application;

/** 库存变化事件，用于补货建议与预警通知。 */
public record StockChangedEvent(long familyId, long itemId, long logId, String beforeState,
                                String afterState, String source) {

    /** 采购入库不触发自动补货，避免刚买完又生成待购项。 */
    public boolean isPurchase() {
        return "PURCHASE".equals(source);
    }
}
