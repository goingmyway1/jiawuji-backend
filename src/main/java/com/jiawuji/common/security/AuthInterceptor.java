package com.jiawuji.common.security;

import com.jiawuji.common.context.FamilyContext;
import com.jiawuji.common.context.UserContext;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.web.TraceId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 鉴权拦截器：解析 Bearer Token 写入 UserContext。
 * familyId 由家庭相关的 application 层按成员关系解析，此处不信任请求参数。
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String DENY_KEY_PREFIX = "auth:deny:";

    private final JwtProvider jwtProvider;
    private final StringRedisTemplate redis;

    public AuthInterceptor(JwtProvider jwtProvider, StringRedisTemplate redis) {
        this.jwtProvider = jwtProvider;
        this.redis = redis;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            return writeUnauthorized(response);
        }
        Long userId = jwtProvider.parseUserId(header.substring(BEARER_PREFIX.length()).trim());
        if (userId == null || isDenied(userId)) {
            return writeUnauthorized(response);
        }
        UserContext.set(userId);
        return true;
    }

    /** 已注销账号的 token 在有效期内同样拒绝。Redis 异常时放行，避免全站不可用。 */
    private boolean isDenied(long userId) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(DENY_KEY_PREFIX + userId));
        } catch (RuntimeException ex) {
            return false;
        }
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        UserContext.clear();
        FamilyContext.clear();
    }

    /** 拦截器阶段不经过消息转换器，直接写固定结构的 JSON，避免依赖具体 JSON 实现。 */
    private boolean writeUnauthorized(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String body = "{\"code\":" + ErrorCode.UNAUTHORIZED.getCode()
                + ",\"message\":\"" + ErrorCode.UNAUTHORIZED.getMessage()
                + "\",\"data\":null,\"traceId\":\"" + safe(TraceId.current()) + "\"}";
        response.getWriter().write(body);
        return false;
    }

    private String safe(String value) {
        return value == null ? "" : value.replaceAll("[^A-Za-z0-9_-]", "");
    }
}
