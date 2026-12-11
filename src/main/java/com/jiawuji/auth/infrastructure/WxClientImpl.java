package com.jiawuji.auth.infrastructure;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.jiawuji.auth.domain.WxClient;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 真实微信登录：用 wx.login 的 code 换取 openid。 */
@Service
@Profile("!dev")
public class WxClientImpl implements WxClient {

    private static final Logger log = LoggerFactory.getLogger(WxClientImpl.class);
    private static final String JSCODE2SESSION = "https://api.weixin.qq.com/sns/jscode2session";

    private final AppProperties properties;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public WxClientImpl(AppProperties properties, RestClient.Builder restClientBuilder, ObjectMapper objectMapper) {
        this.properties = properties;
        this.restClient = restClientBuilder.build();
        this.objectMapper = objectMapper;
    }

    @Override
    public WxSession code2Session(String jsCode) {
        String appId = properties.getWx().getAppId();
        String secret = properties.getWx().getAppSecret();
        if (appId.isBlank() || secret.isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "未配置微信小程序 appId/appSecret");
        }
        // 微信在返回错误时 Content-Type 为 text/plain，先按字符串读取再自行解析，避免直接抛 500
        String body = restClient.get()
                .uri(JSCODE2SESSION + "?appid={appId}&secret={secret}&js_code={code}&grant_type=authorization_code",
                        appId, secret, jsCode)
                .retrieve()
                .body(String.class);
        SessionResponse response = parse(body);
        if (response == null || response.openid() == null || response.openid().isBlank()) {
            log.warn("微信 jscode2session 返回失败：{}", body);
            String reason = response == null || response.errmsg() == null ? "响应异常" : response.errmsg();
            throw new BizException(ErrorCode.UNAUTHORIZED, "微信登录失败：" + reason);
        }
        return new WxSession(response.openid(), response.unionid());
    }

    private SessionResponse parse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(body, SessionResponse.class);
        } catch (JacksonException ex) {
            log.warn("微信 jscode2session 返回非 JSON：{}", body);
            return null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SessionResponse(String openid, String unionid, String session_key, Integer errcode, String errmsg) {
    }
}
