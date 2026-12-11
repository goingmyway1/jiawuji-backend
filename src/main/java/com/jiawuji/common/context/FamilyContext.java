package com.jiawuji.common.context;

import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;

/**
 * 当前家庭上下文。familyId 只能由服务端根据成员关系解析后写入，
 * 禁止直接取前端传入值。
 */
public final class FamilyContext {

    private static final ThreadLocal<Long> FAMILY_ID = new ThreadLocal<>();

    private FamilyContext() {
    }

    public static void set(Long familyId) {
        FAMILY_ID.set(familyId);
    }

    public static Long get() {
        return FAMILY_ID.get();
    }

    /** 取当前家庭 ID，缺失说明成员校验未通过。 */
    public static long require() {
        Long familyId = FAMILY_ID.get();
        if (familyId == null) {
            throw new BizException(ErrorCode.NOT_MEMBER);
        }
        return familyId;
    }

    public static void clear() {
        FAMILY_ID.remove();
    }
}
