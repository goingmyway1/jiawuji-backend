package com.jiawuji.common.security;

/** 用户生成内容安全检测，生产环境调用微信 msgSecCheck。 */
public interface ContentSecurityChecker {

    /**
     * 校验文本内容，命中敏感信息时抛出业务异常。
     *
     * @param content 待校验文本
     * @param userId  当前登录用户，用于换取 openid
     */
    void check(String content, long userId);
}
