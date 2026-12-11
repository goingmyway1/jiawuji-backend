package com.jiawuji.auth.infrastructure;

import com.jiawuji.auth.domain.WxClient;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 本地联调用的微信登录替身，仅在 dev profile 生效。
 * 用一个稳定的假 code 映射为固定 openid，便于反复调试且不污染真实用户。
 */
@Service
@Profile("dev")
public class DevWxClient implements WxClient {

    @Override
    public WxSession code2Session(String jsCode) {
        String normalized = jsCode.replaceAll("[^A-Za-z0-9_-]", "");
        if (normalized.isBlank()) {
            normalized = "anonymous";
        }
        return new WxSession("dev_" + normalized, null);
    }
}
