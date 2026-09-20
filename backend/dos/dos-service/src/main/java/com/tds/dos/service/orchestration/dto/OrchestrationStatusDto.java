package com.tds.dos.service.orchestration.dto;

import lombok.Data;
import java.util.List;

/**
 * 编排状态响应 DTO
 */
@Data
public class OrchestrationStatusDto {
    private String orchestrationId;
    private String contractId;
    private Integer status;
    private String errorMessage;
    private List<StepStatusDto> steps;

    @Data
    public static class StepStatusDto {
        private String stepCode;
        private String stepName;
        private String stepType;
        private Integer status;
        private String taskId;
        private String result;
    }
}
