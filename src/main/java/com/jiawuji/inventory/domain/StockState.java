package com.jiawuji.inventory.domain;

import java.math.BigDecimal;

/** 库存状态：数量 = 0 缺货，数量 ≤ 最低库存 偏低，其余充足。最低库存为空按 0 处理。 */
public enum StockState {
    OUT, LOW, NORMAL;

    public static StockState of(BigDecimal quantity, BigDecimal minQuantity) {
        BigDecimal qty = quantity == null ? BigDecimal.ZERO : quantity;
        BigDecimal min = minQuantity == null ? BigDecimal.ZERO : minQuantity;
        if (qty.signum() <= 0) {
            return OUT;
        }
        if (qty.compareTo(min) <= 0) {
            return LOW;
        }
        return NORMAL;
    }
}
