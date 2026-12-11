package com.jiawuji.notification.infrastructure;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.jiawuji.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;

/** 调用微信一次性订阅消息接口，access_token 进程内缓存并在过期前刷新。 */
@Service
public class WxSubscribeMessageClient {

    private static final Logger log = LoggerFactory.getLogger(WxSubscribeMessageClient.class);
    private static final String TOKEN_URL = "https://api.weixin.qq.com/cgi-bin/token";
    private static final String SEND_URL = "https://api.weixin.qq.com/cgi-bin/message/subscribe/send";

    private final AppProperties properties;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    private volatile String accessToken;
    private volatile Instant tokenExpireAt = Instant.EPOCH;

    public WxSubscribeMessageClient(AppProperties properties, RestClient.Builder restClientBuilder,
                                    ObjectMapper objectMapper) {
        this.properties = properties;
        this.restClient = restClientBuilder.build();
        this.objectMapper = objectMapper;
    }

    public boolean configured(String templateId) {
        return !properties.getWx().getAppId().isBlank()
                && !properties.getWx().getAppSecret().isBlank()
                && templateId != null && !templateId.isBlank();
    }

    public SendResult send(String openid, String templateId, String page, Map<String, Object> data) {
        String appId = properties.getWx().getAppId();
        String secret = properties.getWx().getAppSecret();
        if (!configured(templateId)) {
            return new SendResult(false, null, -1, "未配置微信 appId/appSecret 或模板 ID");
        }
        Map<String, Object> payload = Map.of(
                "touser", openid,
                "template_id", templateId,
                "page", page == null ? "" : page,
                "data", data);
        for (int attempt = 0; attempt < 2; attempt++) {
            String token = accessToken(appId, secret);
            if (token == null) {
                return new SendResult(false, null, -1, "获取 access_token 失败");
            }
            try {
                String body = restClient.post()
                        .uri(SEND_URL + "?access_token={token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(payload)
                        .retrieve()
                        .body(String.class);
                SendResponse response = parse(body);
                if (response != null && response.errcode() == null) {
                    return new SendResult(true, response.msgid(), 0, "ok");
                }
                if (response != null && response.errcode() != null) {
                    int code = response.errcode();
                    // access_token 失效时清缓存重试一次
                    if (attempt == 0 && (code == 40001 || code == 40014 || code == 42001)) {
                        clearToken();
                        continue;
                    }
                    return new SendResult(false, null, code, response.errmsg());
                }
                return new SendResult(false, null, -1, "微信返回异常");
            } catch (RuntimeException ex) {
                log.warn("订阅消息发送失败：template={} err={}", templateId, ex.getMessage());
                return new SendResult(false, null, -1, ex.getMessage());
            }
        }
        return new SendResult(false, null, -1, "access_token 重试失败");
    }

    private synchronized String accessToken(String appId, String secret) {
        if (accessToken != null && Instant.now().isBefore(tokenExpireAt)) {
            return accessToken;
        }
        try {
            String body = restClient.get()
                    .uri(TOKEN_URL + "?grant_type=client_credential&appid={appId}&secret={secret}",
                            appId, secret)
                    .retrieve()
                    .body(String.class);
            TokenResponse response = parseToken(body);
            if (response == null || response.access_token() == null || response.access_token().isBlank()) {
                log.warn("微信 access_token 获取失败：{}", body);
                return null;
            }
            int expiresIn = response.expires_in() == null ? 7200 : response.expires_in();
            accessToken = response.access_token();
            tokenExpireAt = Instant.now().plusSeconds(Math.max(expiresIn - 300, 60));
            return accessToken;
        } catch (RuntimeException ex) {
            log.warn("微信 access_token 请求异常：{}", ex.getMessage());
            return null;
        }
    }

    private synchronized void clearToken() {
        accessToken = null;
        tokenExpireAt = Instant.EPOCH;
    }

    private SendResponse parse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(body, SendResponse.class);
        } catch (JacksonException ex) {
            log.warn("订阅消息返回非 JSON：{}", body);
            return null;
        }
    }

    private TokenResponse parseToken(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(body, TokenResponse.class);
        } catch (JacksonException ex) {
            log.warn("access_token 返回非 JSON：{}", body);
            return null;
        }
    }

    public record SendResult(boolean success, String msgId, int errcode, String errMsg) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SendResponse(Integer errcode, String errmsg, String msgid) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TokenResponse(String access_token, Integer expires_in, Integer errcode, String errmsg) {
    }
}
