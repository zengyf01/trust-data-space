package com.tds.dos.service.orchestration.dto;

import lombok.Data;
import java.util.List;

/**
 * 校验结果
 */
@Data
public class ValidateResponse {
    private boolean valid;
    private List<String> errors;
}
