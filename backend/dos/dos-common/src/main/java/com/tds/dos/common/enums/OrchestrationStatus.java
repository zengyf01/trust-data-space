package com.tds.dos.common.enums;

/**
 * 隐私编排工单状态
 */
public enum OrchestrationStatus {

    DRAFT(1, "草稿"),
    PENDING(2, "待执行"),
    RUNNING(3, "执行中"),
    COMPLETED(4, "已完成"),
    FAILED(5, "失败"),
    CANCELLED(6, "已取消");

    private final int code;
    private final String desc;

    OrchestrationStatus(int code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    public int getCode() {
        return code;
    }

    public String getDesc() {
        return desc;
    }

    public static OrchestrationStatus of(int code) {
        for (OrchestrationStatus s : values()) {
            if (s.code == code) return s;
        }
        return DRAFT;
    }
}
