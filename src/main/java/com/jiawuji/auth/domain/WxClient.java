package com.jiawuji.auth.domain;

/** 微信登录能力，接口化便于 dev 环境替换。 */
public interface WxClient {

    WxSession code2Session(String jsCode);

    record WxSession(String openid, String unionid) {
    }
}
