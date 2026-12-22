package com.jiawuji.common.wx;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.jiawuji.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;

/**
 * 统一管理微信小程序全局 access_token。
 * 优先使用 Redis 共享缓存（避免内容安全与订阅消息各自刷新导致旧 token 提前失效），
 * Redis 临时不可用时降级到进程内短缓存。
 */
@Service
public class WxAccessTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(WxAccessTokenProvider.class);
    private static final String TOKEN_URL = "https://api.weixin.qq.com/cgi-bin/token";
    private static final String REDIS_KEY_PREFIX = "wx:access_token:";

    private final AppProperties properties;
    private final RestClient restClient;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    private volatile String localToken;
    private volatile Instant localExpireAt = Instant.EPOCH;

    public WxAccessTokenProvider(AppProperties properties,
                                 RestClient.Builder restClientBuilder,
                                 StringRedisTemplate redis,
                                 ObjectMapper objectMapper) {
        this.properties = properties;
        this.restClient = restClientBuilder.build();
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    public boolean isConfigured() {
        return !properties.getWx().getAppId().isBlank()
                && !properties.getWx().getAppSecret().isBlank();
    }

    public static boolean isTokenExpiredCode(Integer errcode) {
        return errcode != null && (errcode == 40001 || errcode == 40014 || errcode == 42001);
    }

    /** 获取有效 access_token；未配置或微信接口异常时返回 null。 */
    public String getToken() {
        String appId = properties.getWx().getAppId();
        String secret = properties.getWx().getAppSecret();
        if (appId.isBlank() || secret.isBlank()) {
            return null;
        }
        String redisKey = REDIS_KEY_PREFIX + appId;
        String cached = readRedis(redisKey);
        if (cached != null && !cached.isBlank()) {
            return cached;
        }
        if (localToken != null && Instant.now().isBefore(localExpireAt)) {
            return localToken;
        }
        synchronized (this) {
            cached = readRedis(redisKey);
            if (cached != null && !cached.isBlank()) {
                return cached;
            }
            if (localToken != null && Instant.now().isBefore(localExpireAt)) {
                return localToken;
            }
            return fetchAndCache(appId, secret, redisKey);
        }
    }

    /** 微信返回 40001/40014/42001 时清理缓存，以便下一次重试拉取新 token。 */
    public synchronized void evict() {
        localToken = null;
        localExpireAt = Instant.EPOCH;
        String appId = properties.getWx().getAppId();
        if (!appId.isBlank()) {
            try {
                redis.delete(REDIS_KEY_PREFIX + appId);
            } catch (RuntimeException ex) {
                log.warn("清理 Redis 微信 access_token 失败：{}", ex.getMessage());
            }
        }
    }

    private String readRedis(String key) {
        try {
            return redis.opsForValue().get(key);
        } catch (RuntimeException ex) {
            log.warn("读取 Redis 微信 access_token 异常，降级本地缓存：{}", ex.getMessage());
            return null;
        }
    }

    private String fetchAndCache(String appId, String secret, String redisKey) {
        try {
            String body = restClient.get()
                    .uri(TOKEN_URL + "?grant_type=client_credential&appid={appId}&secret={secret}",
                            appId, secret)
                    .retrieve()
                    .body(String.class);
            TokenResponse response = parse(body);
            if (response == null || response.access_token() == null || response.access_token().isBlank()) {
                log.warn("获取微信 access_token 失败：code={}", response == null ? null : response.errcode());
                return null;
            }
            int expiresIn = response.expires_in() == null ? 7200 : response.expires_in();
            long safeTtlSeconds = Math.max(expiresIn - 300L, 60L);
            String token = response.access_token();
            localToken = token;
            localExpireAt = Instant.now().plusSeconds(safeTtlSeconds);
            try {
                redis.opsForValue().set(redisKey, token, Duration.ofSeconds(safeTtlSeconds));
            } catch (RuntimeException ex) {
                log.warn("写入 Redis 微信 access_token 失败，仅保留进程内缓存：{}", ex.getMessage());
            }
            return token;
        } catch (RuntimeException ex) {
            log.warn("请求微信 access_token 异常：{}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private TokenResponse parse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(body, TokenResponse.class);
        } catch (JacksonException ex) {
            log.warn("微信 access_token 返回非 JSON");
            return null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TokenResponse(String access_token, Integer expires_in, Integer errcode, String errmsg) {
    }
}
