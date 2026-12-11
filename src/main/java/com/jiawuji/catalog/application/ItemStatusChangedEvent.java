package com.jiawuji.catalog.application;

/** 物品状态变化事件，补货模块据此取消不再需要的待购项。 */
public record ItemStatusChangedEvent(long familyId, long itemId, String status) {
}
