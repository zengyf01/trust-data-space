package com.tds.dos.api.privacy;

import com.tds.dos.common.core.ApiResponse;
import com.tds.dos.dal.entity.TbPrivacyOrchestration;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationEdge;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationParty;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationStep;
import com.tds.dos.dal.entity.TbPrivacyTemplate;
import com.tds.dos.service.orchestration.PrivacyOrchestrationService;
import com.tds.dos.service.orchestration.PrivacyTemplateService;
import com.tds.dos.service.orchestration.dto.DagDefinitionDto;
import com.tds.dos.service.orchestration.dto.EdgeDto;
import com.tds.dos.service.orchestration.dto.OrchestrationStatusDto;
import com.tds.dos.service.orchestration.dto.StepDto;
import com.tds.dos.service.orchestration.dto.ValidateResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 隐私编排 API
 */
@RestController
@RequestMapping("/privacy/orchestration")
public class PrivacyOrchestrationController {

    @Autowired private PrivacyOrchestrationService orchestrationService;
    @Autowired private PrivacyTemplateService templateService;
    @Autowired private com.tds.dos.service.privacycompute.IPrivacyComputeService privacyComputeService;


    // ==================== 模板 ====================

    @GetMapping("/templates")
    public ApiResponse<List<TbPrivacyTemplate>> listTemplates() {
        return ApiResponse.success(templateService.listAll());
    }

    // ==================== 工单查询 ====================

    @GetMapping("/contract/{contractId}")
    public ApiResponse<Map<String, Object>> getByContractId(@PathVariable String contractId) {
        TbPrivacyOrchestration wo = orchestrationService.getByContractId(contractId);
        if (wo == null) {
            return ApiResponse.error(404, "未找到该合约对应的编排工单");
        }
        Map<String, Object> data = buildDetail(wo);
        return ApiResponse.success(data);
    }

    @GetMapping("/{id}")
    public ApiResponse<Map<String, Object>> getDetail(@PathVariable String id) {
        TbPrivacyOrchestration wo = orchestrationService.getById(id);
        if (wo == null) return ApiResponse.error(404, "编排工单不存在");
        return ApiResponse.success(buildDetail(wo));
    }

    private Map<String, Object> buildDetail(TbPrivacyOrchestration wo) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", wo.getId());
        data.put("contractId", wo.getContractId());
        data.put("orchestrationCode", wo.getOrchestrationCode());
        data.put("title", wo.getTitle());
        data.put("status", wo.getStatus());
        data.put("templateId", wo.getTemplateId());
        data.put("errorMessage", wo.getErrorMessage());
        data.put("createTime", wo.getfCreateTime());
        data.put("updateTime", wo.getfUpdateTime());
        data.put("parties", orchestrationService.getParties(wo.getId()));
        data.put("steps", orchestrationService.getSteps(wo.getId()));
        data.put("edges", orchestrationService.getEdges(wo.getId()));
        return data;
    }

    // ==================== 步骤 CRUD ====================

    @PostMapping("/{id}/steps")
    public ApiResponse<String> addStep(@PathVariable String id, @RequestBody StepDto dto) {
        String stepId = orchestrationService.addStep(id, dto);
        return ApiResponse.success(stepId);
    }

    @PutMapping("/{id}/steps/{stepCode}")
    public ApiResponse<Void> updateStep(@PathVariable String id, @PathVariable String stepCode, @RequestBody StepDto dto) {
        orchestrationService.updateStep(id, stepCode, dto);
        return ApiResponse.success();
    }

    @DeleteMapping("/{id}/steps/{stepCode}")
    public ApiResponse<Void> removeStep(@PathVariable String id, @PathVariable String stepCode) {
        orchestrationService.removeStep(id, stepCode);
        return ApiResponse.success();
    }

    // ==================== 边 CRUD ====================

    @PostMapping("/{id}/edges")
    public ApiResponse<Void> addEdge(@PathVariable String id, @RequestBody EdgeDto dto) {
        orchestrationService.addEdge(id, dto);
        return ApiResponse.success();
    }

    @DeleteMapping("/{id}/edges/{from}/{to}")
    public ApiResponse<Void> removeEdge(@PathVariable String id, @PathVariable String from, @PathVariable String to) {
        orchestrationService.removeEdge(id, from, to);
        return ApiResponse.success();
    }

    // ==================== DAG 操作 ====================

    @PostMapping("/{id}/save")
    public ApiResponse<Void> saveDag(@PathVariable String id, @RequestBody DagDefinitionDto dag) {
        orchestrationService.saveDag(id, dag);
        return ApiResponse.success();
    }

    @PostMapping("/{id}/validate")
    public ApiResponse<ValidateResponse> validate(@PathVariable String id) {
        return ApiResponse.success(orchestrationService.validate(id));
    }

    @PostMapping("/{id}/submit")
    public ApiResponse<String> submit(@PathVariable String id) {
        String result = orchestrationService.submit(id);
        return ApiResponse.success(result);
    }

    @GetMapping("/{id}/status")
    public ApiResponse<OrchestrationStatusDto> status(@PathVariable String id) {
        return ApiResponse.success(orchestrationService.getStatus(id));
    }

    // ==================== 结果下载 ====================

    /**
     * 下载 PSI 步骤的交集结果 CSV
     * @param id 编排工单 ID
     * @param stepCode 步骤编码
     * @param party alice / bob
     */
    @GetMapping("/{id}/steps/{stepCode}/psi-result")
    public void downloadPsiResult(@PathVariable String id, @PathVariable String stepCode,
                                  @RequestParam String party, jakarta.servlet.http.HttpServletResponse response) {
        String taskId = orchestrationService.getStepTaskId(id, stepCode);
        if (taskId == null) throw new com.tds.dos.common.exception.BusinessException("步骤尚未生成任务");
        byte[] bytes = privacyComputeService.downloadPsiResultFile(taskId, party);
        writeDownload(response, "psi_result_" + stepCode + "_" + party + ".csv", bytes);
    }

    /**
     * 下载 FL/VFL 步骤的模型文件
     */
    @GetMapping("/{id}/steps/{stepCode}/model")
    public void downloadModel(@PathVariable String id, @PathVariable String stepCode,
                              @RequestParam String party, jakarta.servlet.http.HttpServletResponse response) {
        String taskId = orchestrationService.getStepTaskId(id, stepCode);
        if (taskId == null) throw new com.tds.dos.common.exception.BusinessException("步骤尚未生成任务");
        byte[] bytes = privacyComputeService.downloadModelFile(taskId, party);
        writeDownload(response, "model_" + stepCode + "_" + party + ".pkl", bytes);
    }

    private void writeDownload(jakarta.servlet.http.HttpServletResponse response, String filename, byte[] bytes) {
        try {
            response.setContentType("application/octet-stream");
            String encoded = java.net.URLEncoder.encode(filename, "UTF-8");
            response.setHeader("Content-Disposition",
                "attachment; filename=\"" + filename + "\"; filename*=UTF-8''" + encoded);
            response.getOutputStream().write(bytes);
            response.getOutputStream().flush();
        } catch (java.io.IOException e) {
            throw new com.tds.dos.common.exception.BusinessException("下载失败: " + e.getMessage());
        }
    }

    // ==================== 重试与取消 ====================

    /**
     * 重试失败的步骤（重新执行该步骤及其下游步骤）
     */
    @PostMapping("/{id}/steps/{stepCode}/retry")
    public ApiResponse<Void> retryStep(@PathVariable String id, @PathVariable String stepCode) {
        orchestrationService.retryStep(id, stepCode);
        return ApiResponse.success();
    }

    /**
     * 取消正在执行的编排
     */
    @PostMapping("/{id}/cancel")
    public ApiResponse<Void> cancel(@PathVariable String id) {
        orchestrationService.cancel(id);
        return ApiResponse.success();
    }
}
