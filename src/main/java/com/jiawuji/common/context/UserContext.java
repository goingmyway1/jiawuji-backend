package com.jiawuji.common.context;

import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;

/** 当前登录用户上下文，由鉴权拦截器写入并在请求结束时清理。 */
public final class UserContext {

    private static final ThreadLocal<Long> USER_ID = new ThreadLocal<>();

    private UserContext() {
    }

    public static void set(Long userId) {
        USER_ID.set(userId);
    }

    public static Long get() {
        return USER_ID.get();
    }

    /** 取当前用户 ID，未登录直接抛业务异常。 */
    public static long require() {
        Long userId = USER_ID.get();
        if (userId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }

    public static void clear() {
        USER_ID.remove();
    }
}
