package com.jiawuji.common.util;

import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;

import java.math.BigDecimal;
import java.util.Set;

/**
 * 数量校验规则：库存与使用同单位，计数类单位只能取整数，重量类允许小数。
 * 精度上限 3 位小数，与 DECIMAL(14,3) 对齐。
 */
public final class QuantityPolicy {

    private static final Set<String> COUNT_UNITS = Set.of(
            "个", "件", "包", "盒", "瓶", "罐", "袋", "卷", "箱", "组", "桶",
            "支", "条", "片", "张", "本", "台", "套", "双", "只", "颗", "根", "块", "枚", "粒");

    private QuantityPolicy() {
    }

    public static void requireUsageAmount(BigDecimal value, String unit) {
        if (value == null || value.signum() <= 0) {
            throw new BizException(ErrorCode.USAGE_AMOUNT_INVALID);
        }
        requireScale(value, unit);
    }

    public static void requirePositive(BigDecimal value, String unit) {
        if (value == null || value.signum() <= 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "数量必须大于 0");
        }
        requireScale(value, unit);
    }

    public static void requireNonNegative(BigDecimal value, String unit) {
        if (value == null) {
            return;
        }
        if (value.signum() < 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "数量不能为负数");
        }
        requireScale(value, unit);
    }

    private static void requireScale(BigDecimal value, String unit) {
        BigDecimal normalized = value.stripTrailingZeros();
        if (normalized.scale() > 3) {
            throw new BizException(ErrorCode.PARAM_INVALID, "数量最多保留 3 位小数");
        }
        if (unit != null && COUNT_UNITS.contains(unit) && normalized.scale() > 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, unit + " 为计数单位，数量必须为整数");
        }
    }
}
