package com.jiawuji.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 业务配置，对应 application.yml 的 jiawuji 前缀。 */
@ConfigurationProperties(prefix = "jiawuji")
public class AppProperties {

    private final Jwt jwt = new Jwt();
    private final Family family = new Family();
    private final Inventory inventory = new Inventory();
    private final Notification notification = new Notification();
    private final Wx wx = new Wx();

    public Jwt getJwt() {
        return jwt;
    }

    public Family getFamily() {
        return family;
    }

    public Inventory getInventory() {
        return inventory;
    }

    public Notification getNotification() {
        return notification;
    }

    public Wx getWx() {
        return wx;
    }

    public static class Jwt {
        private String secret;
        private int expireDays = 7;

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public int getExpireDays() {
            return expireDays;
        }

        public void setExpireDays(int expireDays) {
            this.expireDays = expireDays;
        }
    }

    public static class Family {
        private int inviteCodeTtlDays = 7;
        private int memberLimit = 20;

        public int getInviteCodeTtlDays() {
            return inviteCodeTtlDays;
        }

        public void setInviteCodeTtlDays(int inviteCodeTtlDays) {
            this.inviteCodeTtlDays = inviteCodeTtlDays;
        }

        public int getMemberLimit() {
            return memberLimit;
        }

        public void setMemberLimit(int memberLimit) {
            this.memberLimit = memberLimit;
        }
    }

    public static class Inventory {
        private int undoWindowSeconds = 5;

        public int getUndoWindowSeconds() {
            return undoWindowSeconds;
        }

        public void setUndoWindowSeconds(int undoWindowSeconds) {
            this.undoWindowSeconds = undoWindowSeconds;
        }
    }

    public static class Notification {
        private int expiryWindowDays = 30;
        private int urgentWindowDays = 7;
        private int dailyInstantLimit = 3;
        private int defaultSummaryHour = 9;

        public int getExpiryWindowDays() {
            return expiryWindowDays;
        }

        public void setExpiryWindowDays(int expiryWindowDays) {
            this.expiryWindowDays = expiryWindowDays;
        }

        public int getUrgentWindowDays() {
            return urgentWindowDays;
        }

        public void setUrgentWindowDays(int urgentWindowDays) {
            this.urgentWindowDays = urgentWindowDays;
        }

        public int getDailyInstantLimit() {
            return dailyInstantLimit;
        }

        public void setDailyInstantLimit(int dailyInstantLimit) {
            this.dailyInstantLimit = dailyInstantLimit;
        }

        public int getDefaultSummaryHour() {
            return defaultSummaryHour;
        }

        public void setDefaultSummaryHour(int defaultSummaryHour) {
            this.defaultSummaryHour = defaultSummaryHour;
        }
    }

    public static class Wx {
        private String appId = "";
        private String appSecret = "";
        private final Templates templates = new Templates();

        public Templates getTemplates() {
            return templates;
        }

        public String getAppId() {
            return appId;
        }

        public void setAppId(String appId) {
            this.appId = appId;
        }

        public String getAppSecret() {
            return appSecret;
        }

        public void setAppSecret(String appSecret) {
            this.appSecret = appSecret;
        }
    }

    /** 一次性订阅消息模板 ID。 */
    public static class Templates {
        private String stock = "";
        private String expiry = "";
        private String family = "";

        public String getStock() {
            return stock;
        }

        public void setStock(String stock) {
            this.stock = stock;
        }

        public String getExpiry() {
            return expiry;
        }

        public void setExpiry(String expiry) {
            this.expiry = expiry;
        }

        public String getFamily() {
            return family;
        }

        public void setFamily(String family) {
            this.family = family;
        }
    }
}
