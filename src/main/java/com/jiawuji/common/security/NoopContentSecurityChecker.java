package com.jiawuji.common.security;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** 本地联调不做内容检测，避免依赖微信接口。 */
@Service
@Profile("dev")
public class NoopContentSecurityChecker implements ContentSecurityChecker {

    @Override
    public void check(String content, long userId) {
        // no-op
    }
}
