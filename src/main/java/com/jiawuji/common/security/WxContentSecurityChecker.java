package com.jiawuji.common.security;

import com.jiawuji.auth.infrastructure.UserRepository;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.wx.WxAccessTokenProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.HashMap;
import java.util.Map;

/**
 * 生产环境内容安全检测：共用全局微信 access_token，调用微信 msgSecCheck v2。
 * 命中 87014 直接拒绝；token 失效自动刷新重试一次；微信接口异常时放行，避免影响正常用户。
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

    public WxContentSecurityChecker(WxAccessTokenProvider tokenProvider,
                                    RestClient.Builder restClientBuilder,
                                    UserRepository userRepository) {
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
                if (attempt == 0 && WxAccessTokenProvider.isTokenExpiredCode(response.errcode())) {
                    tokenProvider.evict();
                    continue;
                }
                if (response.errcode() != null && response.errcode() != 0) {
                    log.warn("内容安全检测返回异常：code={}, msg={}", response.errcode(), response.errmsg());
                }
                return;
            } catch (BizException ex) {
                throw ex;
            } catch (RuntimeException ex) {
                log.warn("内容安全检测调用失败，放行本次操作", ex);
                return;
            }
        }
    }

    record CheckResponse(Integer errcode, String errmsg) {
    }
}
