package com.tds.dos.service.orchestration.dto;

import lombok.Data;
import java.util.Map;

/**
 * 编排边 DTO
 */
@Data
public class EdgeDto {
    private String fromStepCode;
    private String toStepCode;
    private Map<String, Object> dataMapping;
    private String conditionExpr;
}
