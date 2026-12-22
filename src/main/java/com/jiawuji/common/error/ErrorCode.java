package com.jiawuji.common.error;

/**
 * 业务错误码。分段规则：10xxx 通用、11xxx 鉴权与成员、12xxx 物品与分类、
 * 13xxx 库存、14xxx 补货、15xxx 位置、16xxx 通知。
 */
public enum ErrorCode {

    SUCCESS(0, "ok"),

    PARAM_INVALID(10001, "参数校验失败"),
    MISSING_IDEMPOTENCY_KEY(10002, "缺少幂等键"),
    DUPLICATE_REQUEST(10003, "重复提交"),
    NOT_FOUND(10004, "资源不存在"),
    CONTENT_RISKY(10005, "内容包含敏感信息，请修改后重试"),

    CONTENT_REVIEW(10006, "内容需要复核，请修改后重新提交"),

    UNAUTHORIZED(11001, "未登录或登录已失效"),
    NOT_MEMBER(11002, "非家庭成员"),
    FORBIDDEN(11003, "权限不足"),
    INVITE_CODE_INVALID(11004, "邀请码无效或已过期"),
    FAMILY_FULL(11005, "家庭人数已达上限"),
    OWNER_MUST_TRANSFER(11006, "创建者需先转让或解散家庭"),
    FAMILY_ALREADY_JOINED(11007, "已加入其他家庭，请先退出"),

    CATEGORY_NOT_EMPTY(12010, "分类下仍有物品，请先迁移"),
    CATEGORY_NAME_DUPLICATE(12011, "分类名称已存在"),
    CATEGORY_PROTECTED(12012, "系统保护分类不可修改或删除"),
    UNIT_LOCKED(12020, "物品已有库存流水，不可修改单位"),

    STOCK_NOT_ENOUGH(13001, "库存不足"),
    USAGE_AMOUNT_INVALID(13002, "使用量必须大于 0"),
    UNDO_WINDOW_EXPIRED(13003, "已超出撤销时间窗口"),
    ADJUST_REASON_REQUIRED(13004, "调整库存必须填写原因"),

    UNDO_STOCK_CHANGED(13005, "盘点后库存已变更，请重新盘点"),

    RESTOCK_DUPLICATE(14001, "该物品已存在待购买项"),
    RESTOCK_STATUS_ILLEGAL(14002, "补货项当前状态不允许该操作"),
    RESTOCK_ITEM_INCOMPLETE(14003, "临时采购项入库前需补全分类与单位"),

    LOCATION_DEPTH_EXCEEDED(15001, "位置层级超过 5 层"),
    LOCATION_HAS_CHILDREN(15002, "存在子位置，无法删除"),
    LOCATION_HAS_ITEMS(15003, "位置内仍有物品，请先迁移"),
    LOCATION_CYCLE(15004, "位置层级不能形成循环"),

    SUBSCRIBE_QUOTA_INSUFFICIENT(16001, "订阅消息额度不足");

    private final int code;
    private final String message;

    ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }
}
