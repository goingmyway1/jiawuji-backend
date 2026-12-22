package com.jiawuji.notification.infrastructure;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.jiawuji.common.wx.WxAccessTokenProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

/** 调用微信一次性订阅消息接口，与内容安全共用全局 WxAccessTokenProvider。 */
@Service
public class WxSubscribeMessageClient {

    private static final Logger log = LoggerFactory.getLogger(WxSubscribeMessageClient.class);
    private static final String SEND_URL = "https://api.weixin.qq.com/cgi-bin/message/subscribe/send";

    private final WxAccessTokenProvider tokenProvider;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public WxSubscribeMessageClient(WxAccessTokenProvider tokenProvider,
                                    RestClient.Builder restClientBuilder,
                                    ObjectMapper objectMapper) {
        this.tokenProvider = tokenProvider;
        this.restClient = restClientBuilder.build();
        this.objectMapper = objectMapper;
    }

    public boolean configured(String templateId) {
        return tokenProvider.isConfigured()
                && templateId != null && !templateId.isBlank();
    }

    public SendResult send(String openid, String templateId, String page, Map<String, Object> data) {
        if (!configured(templateId)) {
            return new SendResult(false, null, -1, "未配置微信 appId/appSecret 或模板 ID");
        }
        Map<String, Object> payload = Map.of(
                "touser", openid,
                "template_id", templateId,
                "page", page == null ? "" : page,
                "data", data);
        for (int attempt = 0; attempt < 2; attempt++) {
            String token = tokenProvider.getToken();
            if (token == null) {
                return new SendResult(false, null, -1, "获取 access_token 失败");
            }
            try {
                byte[] json = objectMapper.writeValueAsBytes(payload);
                String body = restClient.post()
                        .uri(SEND_URL + "?access_token={token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .contentLength(json.length)
                        .body(json)
                        .retrieve()
                        .body(String.class);
                SendResponse response = parse(body);
                if (response != null && (response.errcode() == null || response.errcode() == 0)) {
                    return new SendResult(true, response.msgid(), 0, "ok");
                }
                if (response != null && response.errcode() != null) {
                    int code = response.errcode();
                    // access_token 失效时清缓存重试一次
                    if (attempt == 0 && WxAccessTokenProvider.isTokenExpiredCode(code)) {
                        tokenProvider.evict();
                        continue;
                    }
                    return new SendResult(false, null, code, response.errmsg());
                }
                return new SendResult(false, null, -1, "微信返回异常");
            } catch (RuntimeException ex) {
                log.warn("订阅消息发送失败：{}", ex.getClass().getSimpleName());
                return new SendResult(false, null, -1, "微信订阅消息请求失败");
            }
        }
        return new SendResult(false, null, -1, "access_token 重试失败");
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

    public record SendResult(boolean success, String msgId, int errcode, String errMsg) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SendResponse(Integer errcode, String errmsg, String msgid) {
    }
}
