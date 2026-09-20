package com.tds.dos.service.orchestration.dto;

import lombok.Data;
import java.util.Map;

/**
 * 编排步骤 DTO（前端传入）
 */
@Data
public class StepDto {
    private String stepCode;
    private String stepName;
    /** PSI / HFL / VFL / PIR / SECURE_SUM / DATA_JOIN */
    private String stepType;
    private String executorNodeId;
    private String executorPartyCode;
    private Map<String, Object> params;
}
