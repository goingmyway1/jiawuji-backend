package com.jiawuji.common.web;

import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;

/** 写接口幂等键校验，缺失直接拒绝。 */
public final class IdempotencyKeys {

    private IdempotencyKeys() {
    }

    public static String require(String key) {
        if (key == null || key.isBlank()) {
            throw new BizException(ErrorCode.MISSING_IDEMPOTENCY_KEY);
        }
        String trimmed = key.trim();
        if (trimmed.length() > 64) {
            throw new BizException(ErrorCode.PARAM_INVALID, "Idempotency-Key 长度不能超过 64");
        }
        return trimmed;
    }
}
