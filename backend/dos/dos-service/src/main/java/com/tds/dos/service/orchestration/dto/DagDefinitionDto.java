package com.tds.dos.service.orchestration.dto;

import lombok.Data;
import java.util.List;

/**
 * 完整 DAG 定义 DTO
 */
@Data
public class DagDefinitionDto {
    private List<StepDto> nodes;
    private List<EdgeDto> edges;
}
