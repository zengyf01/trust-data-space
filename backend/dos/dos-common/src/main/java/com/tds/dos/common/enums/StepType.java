package com.tds.dos.common.enums;

/**
 * 编排步骤类型
 */
public enum StepType {

    PSI("PSI", "PSI 求交"),
    HFL("HFL", "横向联邦"),
    VFL("VFL", "纵向联邦"),
    PIR("PIR", "隐匿查询"),
    SECURE_SUM("SECURE_SUM", "联合求和"),
    DATA_JOIN("DATA_JOIN", "数据连接");

    private final String code;
    private final String desc;

    StepType(String code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    public String getCode() {
        return code;
    }

    public String getDesc() {
        return desc;
    }

    public static StepType of(String code) {
        if (code == null) return null;
        for (StepType t : values()) {
            if (t.code.equalsIgnoreCase(code)) return t;
        }
        return null;
    }
}
