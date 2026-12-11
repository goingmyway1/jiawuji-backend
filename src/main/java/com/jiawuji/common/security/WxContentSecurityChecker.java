package com.jiawuji.common.security;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.jiawuji.auth.infrastructure.UserRepository;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * 生产环境内容安全检测：access_token 缓存在 Redis，调用微信 msgSecCheck v2。
 * 命中 87014 直接拒绝；微信接口异常时放行，避免影响正常用户。
 */
@Service
@Profile("!dev")
public class WxContentSecurityChecker implements ContentSecurityChecker {

    private static final Logger log = LoggerFactory.getLogger(WxContentSecurityChecker.class);
    private static final String TOKEN_URL = "https://api.weixin.qq.com/cgi-bin/token";
    private static final String CHECK_URL = "https://api.weixin.qq.com/wxa/msg_sec_check";
    private static final String TOKEN_KEY = "wx:content:access_token";
    private static final Duration TOKEN_TTL = Duration.ofSeconds(7000);
    private static final int RISKY_CODE = 87014;

    private final AppProperties properties;
    private final RestClient restClient;
    private final StringRedisTemplate redis;
    private final UserRepository userRepository;

    public WxContentSecurityChecker(AppProperties properties, RestClient.Builder restClientBuilder,
                                    StringRedisTemplate redis, UserRepository userRepository) {
        this.properties = properties;
        this.restClient = restClientBuilder.build();
        this.redis = redis;
        this.userRepository = userRepository;
    }

    @Override
    public void check(String content, long userId) {
        if (content == null || content.isBlank()) {
            return;
        }
        String openid = userRepository.findById(userId)
                .map(UserRepository.UserRow::openid)
                .orElse("");
        if (openid.isBlank()) {
            return;
        }
        String token = accessToken();
        if (token == null) {
            return;
        }
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("content", content);
            body.put("version", 2);
            body.put("scene", 2);
            body.put("openid", openid);
            CheckResponse response = restClient.post()
                    .uri(CHECK_URL + "?access_token={token}", token)
                    .body(body)
                    .retrieve()
                    .body(CheckResponse.class);
            if (response == null) {
                log.warn("内容安全检测无响应，放行本次操作");
                return;
            }
            if (response.errcode() != null && response.errcode() == RISKY_CODE) {
                throw new BizException(ErrorCode.CONTENT_RISKY);
            }
            if (response.errcode() != null && response.errcode() != 0) {
                log.warn("内容安全检测返回异常：code={}, msg={}", response.errcode(), response.errmsg());
            }
        } catch (BizException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("内容安全检测调用失败，放行本次操作", ex);
        }
    }

    private String accessToken() {
        try {
            String cached = redis.opsForValue().get(TOKEN_KEY);
            if (cached != null && !cached.isBlank()) {
                return cached;
            }
            String appId = properties.getWx().getAppId();
            String secret = properties.getWx().getAppSecret();
            if (appId.isBlank() || secret.isBlank()) {
                log.warn("未配置微信 appId/appSecret，跳过内容安全检测");
                return null;
            }
            TokenResponse response = restClient.get()
                    .uri(TOKEN_URL + "?grant_type=client_credential&appid={appId}&secret={secret}",
                            appId, secret)
                    .retrieve()
                    .body(TokenResponse.class);
            if (response == null || response.accessToken() == null || response.accessToken().isBlank()) {
                log.warn("获取微信 access_token 失败，跳过内容安全检测");
                return null;
            }
            redis.opsForValue().set(TOKEN_KEY, response.accessToken(), TOKEN_TTL);
            return response.accessToken();
        } catch (RuntimeException ex) {
            log.warn("获取微信 access_token 异常，跳过内容安全检测", ex);
            return null;
        }
    }

    record TokenResponse(@JsonProperty("access_token") String accessToken,
                         @JsonProperty("expires_in") Integer expiresIn,
                         Integer errcode, String errmsg) {
    }

    record CheckResponse(Integer errcode, String errmsg) {
    }
}
