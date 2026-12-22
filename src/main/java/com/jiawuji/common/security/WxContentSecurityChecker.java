package com.jiawuji.common.security;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.jiawuji.auth.infrastructure.UserRepository;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.wx.WxAccessTokenProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClient;

import java.util.HashMap;
import java.util.Map;

/**
 * 生产环境内容安全检测：共用全局微信 access_token，调用微信 msgSecCheck v2。
 * 对风险和待复核内容提示修改；token 失效自动刷新重试一次；微信接口异常时放行，避免影响正常用户。
 */
@Service
@Profile("!dev")
public class WxContentSecurityChecker implements ContentSecurityChecker {

    private static final Logger log = LoggerFactory.getLogger(WxContentSecurityChecker.class);
    private static final String CHECK_URL = "https://api.weixin.qq.com/wxa/msg_sec_check";
    private static final int RISKY_CODE = 87014;

    private final WxAccessTokenProvider tokenProvider;
    private final RestClient restClient;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;

    public WxContentSecurityChecker(WxAccessTokenProvider tokenProvider,
                                    RestClient.Builder restClientBuilder,
                                    UserRepository userRepository, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.tokenProvider = tokenProvider;
        this.restClient = restClientBuilder.build();
        this.userRepository = userRepository;
    }

    @Override
    public void check(String content, long userId) {
        if (content == null || content.isBlank()) {
            return;
        }
        if (!tokenProvider.isConfigured()) {
            log.debug("未配置微信 appId/appSecret，跳过内容安全检测");
            return;
        }
        String openid = userRepository.findById(userId)
                .map(UserRepository.UserRow::openid)
                .orElse("");
        if (openid.isBlank()) {
            return;
        }
        Map<String, Object> body = new HashMap<>();
        body.put("content", content);
        body.put("version", 2);
        body.put("scene", 2);
        body.put("openid", openid);

        for (int attempt = 0; attempt < 2; attempt++) {
            String token = tokenProvider.getToken();
            if (token == null) {
                return;
            }
            try {
                // 微信网关可能拒绝 chunked 请求。按 UTF-8 实际字节数指定长度。
                byte[] payload = objectMapper.writeValueAsBytes(body);
                CheckResponse response = restClient.post()
                        .uri(CHECK_URL + "?access_token={token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .contentLength(payload.length)
                        .body(payload)
                        .retrieve()
                        .body(CheckResponse.class);
                if (response == null) {
                    log.warn("内容安全检测无响应，放行本次操作");
                    return;
                }
                if (response.errcode() != null && response.errcode() == RISKY_CODE) {
                    throw new BizException(ErrorCode.CONTENT_RISKY);
                }
                if (attempt == 0 && WxAccessTokenProvider.isTokenExpiredCode(response.errcode())) {
                    tokenProvider.evict();
                    continue;
                }
                if (response.errcode() == null || response.errcode() != 0) {
                    log.warn("内容安全检测返回异常，放行本次操作：code={}", response.errcode());
                    return;
                }
                String suggest = response.result() == null ? null : response.result().suggest();
                if ("risky".equals(suggest)) {
                    throw new BizException(ErrorCode.CONTENT_RISKY);
                }
                if ("review".equals(suggest)) {
                    throw new BizException(ErrorCode.CONTENT_REVIEW);
                }
                if (!"pass".equals(suggest)) {
                    log.warn("内容安全检测缺少有效结论，放行本次操作");
                }
                return;
            } catch (BizException ex) {
                throw ex;
            } catch (RestClientResponseException ex) {
                log.warn("内容安全检测调用失败，放行本次操作：HTTP {}", ex.getStatusCode().value());
                return;
            } catch (RuntimeException ex) {
                log.warn("内容安全检测调用失败，放行本次操作：{}", ex.getClass().getSimpleName());
                return;
            }
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CheckResponse(Integer errcode, CheckResult result) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CheckResult(String suggest) {
    }
}
