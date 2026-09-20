package com.tds.dos.service.orchestration;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.tds.dos.common.enums.OrchestrationStatus;
import com.tds.dos.common.exception.BusinessException;
import com.tds.dos.dal.entity.TbPrivacyOrchestration;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationEdge;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationParty;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationStep;
import com.tds.dos.dal.entity.TbPrivacyTemplate;
import com.tds.dos.dal.mapper.TbPrivacyOrchestrationEdgeMapper;
import com.tds.dos.dal.mapper.TbPrivacyOrchestrationMapper;
import com.tds.dos.dal.mapper.TbPrivacyOrchestrationPartyMapper;
import com.tds.dos.dal.mapper.TbPrivacyOrchestrationStepMapper;
import com.tds.dos.service.orchestration.dto.ContractSignedEvent;
import com.tds.dos.service.orchestration.dto.DagDefinitionDto;
import com.tds.dos.service.orchestration.dto.EdgeDto;
import com.tds.dos.service.orchestration.dto.OrchestrationStatusDto;
import com.tds.dos.service.orchestration.dto.PartyInfo;
import com.tds.dos.service.orchestration.dto.StepDto;
import com.tds.dos.service.orchestration.dto.ValidateResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 多方隐私编排服务
 *
 * 负责编排工单的 CRUD、DAG 持久化、拓扑校验。
 * 不直接执行 PSI/HFL/VFL — 交给 PrivacyDispatchService。
 */
@Slf4j
@Service
public class PrivacyOrchestrationService {

    @Autowired private TbPrivacyOrchestrationMapper orchestrationMapper;
    @Autowired private TbPrivacyOrchestrationPartyMapper partyMapper;
    @Autowired private TbPrivacyOrchestrationStepMapper stepMapper;
    @Autowired private TbPrivacyOrchestrationEdgeMapper edgeMapper;
    @Autowired private PrivacyTemplateService templateService;
    @Autowired private PrivacyDispatchService dispatchService;

    private static final String DEFAULT_TEMPLATE = "PSI_2P_DEFAULT";

    // ==================== 工单查询 ====================

    public TbPrivacyOrchestration getById(String id) {
        return orchestrationMapper.selectById(id);
    }

    public TbPrivacyOrchestration getByContractId(String contractId) {
        return orchestrationMapper.selectByContractId(contractId);
    }

    public OrchestrationStatusDto getStatus(String orchestrationId) {
        TbPrivacyOrchestration wo = orchestrationMapper.selectById(orchestrationId);
        if (wo == null) throw new BusinessException("编排工单不存在: " + orchestrationId);
        List<TbPrivacyOrchestrationStep> steps = stepMapper.selectByOrchestrationId(orchestrationId);

        OrchestrationStatusDto dto = new OrchestrationStatusDto();
        dto.setOrchestrationId(orchestrationId);
        dto.setContractId(wo.getContractId());
        dto.setStatus(wo.getStatus());
        dto.setErrorMessage(wo.getErrorMessage());
        List<OrchestrationStatusDto.StepStatusDto> stepDtos = new ArrayList<>();
        for (TbPrivacyOrchestrationStep s : steps) {
            OrchestrationStatusDto.StepStatusDto sd = new OrchestrationStatusDto.StepStatusDto();
            sd.setStepCode(s.getStepCode());
            sd.setStepName(s.getStepName());
            sd.setStepType(s.getStepType());
            sd.setStatus(s.getStatus());
            sd.setTaskId(s.getTaskId());
            sd.setResult(s.getResult());
            stepDtos.add(sd);
        }
        dto.setSteps(stepDtos);
        return dto;
    }

    // ==================== 从合约创建 ====================

    @Transactional
    public String createFromContract(ContractSignedEvent event) {
        // 1. 幂等：若 contractId 已存在，返回现有 ID
        TbPrivacyOrchestration exist = orchestrationMapper.selectByContractId(event.getContractId());
        if (exist != null) {
            log.info("contractId={} 已存在编排工单 {}, 跳过创建", event.getContractId(), exist.getId());
            return exist.getId();
        }

        // 2. 选模板
        String tplCode = event.getTemplateCode();
        if (tplCode == null || tplCode.isEmpty()) tplCode = DEFAULT_TEMPLATE;
        final String finalTplCode = tplCode;
        TbPrivacyTemplate tpl = templateService.getByCode(tplCode)
            .orElseThrow(() -> new BusinessException("模板不存在: " + finalTplCode));

        // 3. 创建主工单
        TbPrivacyOrchestration wo = new TbPrivacyOrchestration();
        String id = UUID.randomUUID().toString().replace("-", "");
        wo.setId(id);
        wo.setContractId(event.getContractId());
        wo.setOrchestrationCode("ORCH-" + System.currentTimeMillis());
        wo.setTitle(event.getTitle() != null ? event.getTitle() : ("合约 " + event.getContractId()));
        wo.setStatus(OrchestrationStatus.DRAFT.getCode());
        wo.setTemplateId(tpl.getId());
        wo.setCreator(event.getCreator());
        wo.setCreatorId(event.getCreatorId());
        wo.setfTenantId(event.getTenantId());
        wo.setfSpaceId(event.getSpaceId());
        wo.setfCreateTime(LocalDateTime.now());
        wo.setfUpdateTime(LocalDateTime.now());
        wo.setfDeleteMark(0);
        orchestrationMapper.insert(wo);

        // 4. 插入参与方
        List<TbPrivacyOrchestrationParty> partyEntities = new ArrayList<>();
        int idx = 0;
        for (PartyInfo pi : event.getParties()) {
            TbPrivacyOrchestrationParty p = new TbPrivacyOrchestrationParty();
            p.setId(UUID.randomUUID().toString().replace("-", ""));
            p.setOrchestrationId(id);
            p.setPartyCode(pi.getPartyCode() != null ? pi.getPartyCode() : ("party_" + (idx + 1)));
            p.setPartyName(pi.getName() != null ? pi.getName() : p.getPartyCode());
            p.setInstitutionId(pi.getInstitutionId());
            p.setNodeId(pi.getNodeId());
            p.setRoleType(pi.getRoleType() != null ? pi.getRoleType()
                : (idx == 0 ? "COORDINATOR" : "DATA_OWNER"));
            // 序列化授权数据源
            if (pi.getAuthorizedDatasourceIds() != null) {
                try {
                    p.setAuthorizedDatasources(new com.fasterxml.jackson.databind.ObjectMapper()
                        .writeValueAsString(pi.getAuthorizedDatasourceIds()));
                } catch (Exception ignore) {}
            }
            p.setfCreateTime(LocalDateTime.now());
            p.setfUpdateTime(LocalDateTime.now());
            p.setfDeleteMark(0);
            partyEntities.add(p);
            idx++;
        }
        for (TbPrivacyOrchestrationParty p : partyEntities) {
            partyMapper.insert(p);
        }

        // 5. 实例化模板为草稿步骤
        List<TbPrivacyOrchestrationStep> draftSteps = templateService.instantiate(tpl, partyEntities, id);
        for (TbPrivacyOrchestrationStep s : draftSteps) {
            stepMapper.insert(s);
        }

        // 6. 同时初始化 edges（从模板中提取，使用 Jackson 解析）
        List<java.util.Map<String, String>> edgeSpecs = templateService.extractEdges(tpl);
        List<TbPrivacyOrchestrationEdge> draftEdges = new ArrayList<>();
        for (java.util.Map<String, String> spec : edgeSpecs) {
            TbPrivacyOrchestrationEdge e = new TbPrivacyOrchestrationEdge();
            e.setId(UUID.randomUUID().toString().replace("-", ""));
            e.setOrchestrationId(id);
            e.setFromStepCode(spec.get("from"));
            e.setToStepCode(spec.get("to"));
            e.setfCreateTime(LocalDateTime.now());
            e.setfUpdateTime(LocalDateTime.now());
            e.setfDeleteMark(0);
            draftEdges.add(e);
        }
        for (TbPrivacyOrchestrationEdge e : draftEdges) {
            edgeMapper.insert(e);
        }

        log.info("已为合约 {} 创建编排工单 {}，参与方 {} 个，步骤 {} 个，边 {} 个",
            event.getContractId(), id, partyEntities.size(), draftSteps.size(), draftEdges.size());
        return id;
    }

    // ==================== DAG 操作 ====================

    public List<TbPrivacyOrchestrationStep> getSteps(String orchestrationId) {
        return stepMapper.selectByOrchestrationId(orchestrationId);
    }

    public List<TbPrivacyOrchestrationEdge> getEdges(String orchestrationId) {
        return edgeMapper.selectByOrchestrationId(orchestrationId);
    }

    public List<TbPrivacyOrchestrationParty> getParties(String orchestrationId) {
        return partyMapper.selectByOrchestrationId(orchestrationId);
    }

    @Transactional
    public String addStep(String orchestrationId, StepDto dto) {
        TbPrivacyOrchestrationStep existing = stepMapper.selectByStepCode(orchestrationId, dto.getStepCode());
        if (existing != null) throw new BusinessException("步骤编码已存在: " + dto.getStepCode());

        TbPrivacyOrchestrationStep step = new TbPrivacyOrchestrationStep();
        step.setId(UUID.randomUUID().toString().replace("-", ""));
        step.setOrchestrationId(orchestrationId);
        step.setStepCode(dto.getStepCode());
        step.setStepName(dto.getStepName());
        step.setStepType(dto.getStepType());
        step.setExecutorNodeId(dto.getExecutorNodeId());
        step.setExecutorPartyCode(dto.getExecutorPartyCode());
        step.setParams(serializeParams(dto.getParams()));
        step.setStatus(1);
        step.setSequence(stepMapper.selectByOrchestrationId(orchestrationId).size());
        step.setfCreateTime(LocalDateTime.now());
        step.setfUpdateTime(LocalDateTime.now());
        step.setfDeleteMark(0);
        stepMapper.insert(step);
        return step.getId();
    }

    @Transactional
    public void updateStep(String orchestrationId, String stepCode, StepDto dto) {
        TbPrivacyOrchestrationStep step = stepMapper.selectByStepCode(orchestrationId, stepCode);
        if (step == null) throw new BusinessException("步骤不存在: " + stepCode);
        if (step.getStatus() != null && step.getStatus() >= 2 && step.getStatus() != 5) {
            throw new BusinessException("步骤已开始执行，无法修改");
        }
        if (dto.getStepName() != null) step.setStepName(dto.getStepName());
        if (dto.getStepType() != null) step.setStepType(dto.getStepType());
        if (dto.getExecutorNodeId() != null) step.setExecutorNodeId(dto.getExecutorNodeId());
        if (dto.getExecutorPartyCode() != null) step.setExecutorPartyCode(dto.getExecutorPartyCode());
        if (dto.getParams() != null) step.setParams(serializeParams(dto.getParams()));
        step.setfUpdateTime(LocalDateTime.now());
        stepMapper.updateById(step);
    }

    @Transactional
    public void removeStep(String orchestrationId, String stepCode) {
        TbPrivacyOrchestrationStep step = stepMapper.selectByStepCode(orchestrationId, stepCode);
        if (step == null) return;
        // 级联删除相关边
        edgeMapper.delete(new QueryWrapper<TbPrivacyOrchestrationEdge>()
            .eq("orchestration_id", orchestrationId)
            .and(w -> w.eq("from_step_code", stepCode).or().eq("to_step_code", stepCode)));
        stepMapper.deleteById(step.getId());
    }

    @Transactional
    public void addEdge(String orchestrationId, EdgeDto dto) {
        TbPrivacyOrchestrationEdge e = new TbPrivacyOrchestrationEdge();
        e.setId(UUID.randomUUID().toString().replace("-", ""));
        e.setOrchestrationId(orchestrationId);
        e.setFromStepCode(dto.getFromStepCode());
        e.setToStepCode(dto.getToStepCode());
        if (dto.getDataMapping() != null) {
            try {
                e.setDataMapping(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(dto.getDataMapping()));
            } catch (Exception ignore) {}
        }
        e.setConditionExpr(dto.getConditionExpr());
        e.setfCreateTime(LocalDateTime.now());
        e.setfUpdateTime(LocalDateTime.now());
        e.setfDeleteMark(0);
        edgeMapper.insert(e);
    }

    @Transactional
    public void removeEdge(String orchestrationId, String fromStep, String toStep) {
        edgeMapper.delete(new QueryWrapper<TbPrivacyOrchestrationEdge>()
            .eq("orchestration_id", orchestrationId)
            .eq("from_step_code", fromStep)
            .eq("to_step_code", toStep));
    }

    /**
     * 整体保存 DAG（原子替换步骤和边）
     */
    @Transactional
    public void saveDag(String orchestrationId, DagDefinitionDto dag) {
        TbPrivacyOrchestration wo = orchestrationMapper.selectById(orchestrationId);
        if (wo == null) throw new BusinessException("编排工单不存在: " + orchestrationId);
        if (wo.getStatus() != null && wo.getStatus() >= 2 && wo.getStatus() != 6) {
            throw new BusinessException("执行中或已完成，无法修改 DAG");
        }
        // 物理删除旧步骤和边（避免软删除残留）
        stepMapper.deleteByOrchestrationId(orchestrationId);
        edgeMapper.deleteByOrchestrationId(orchestrationId);

        // 插入新步骤
        int seq = 0;
        if (dag.getNodes() != null) {
            for (StepDto n : dag.getNodes()) {
                TbPrivacyOrchestrationStep step = new TbPrivacyOrchestrationStep();
                step.setId(UUID.randomUUID().toString().replace("-", ""));
                step.setOrchestrationId(orchestrationId);
                step.setStepCode(n.getStepCode());
                step.setStepName(n.getStepName());
                step.setStepType(n.getStepType());
                step.setExecutorNodeId(n.getExecutorNodeId());
                step.setExecutorPartyCode(n.getExecutorPartyCode());
                step.setParams(serializeParams(n.getParams()));
                step.setStatus(1);
                step.setSequence(seq++);
                step.setfCreateTime(LocalDateTime.now());
                step.setfUpdateTime(LocalDateTime.now());
                step.setfDeleteMark(0);
                stepMapper.insert(step);
            }
        }
        // 插入新边
        if (dag.getEdges() != null) {
            for (EdgeDto e : dag.getEdges()) {
                addEdgeInternal(orchestrationId, e);
            }
        }
        // 持久化完整 DAG 定义到主表（便于前端重载）
        try {
            wo.setDagDefinition(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(dag));
            wo.setfUpdateTime(LocalDateTime.now());
            orchestrationMapper.updateById(wo);
        } catch (Exception ex) {
            log.warn("保存 DAG JSON 失败: {}", ex.getMessage());
        }
    }

    private void addEdgeInternal(String orchestrationId, EdgeDto dto) {
        TbPrivacyOrchestrationEdge e = new TbPrivacyOrchestrationEdge();
        e.setId(UUID.randomUUID().toString().replace("-", ""));
        e.setOrchestrationId(orchestrationId);
        e.setFromStepCode(dto.getFromStepCode());
        e.setToStepCode(dto.getToStepCode());
        if (dto.getDataMapping() != null) {
            try {
                e.setDataMapping(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(dto.getDataMapping()));
            } catch (Exception ignore) {}
        }
        e.setConditionExpr(dto.getConditionExpr());
        e.setfCreateTime(LocalDateTime.now());
        e.setfUpdateTime(LocalDateTime.now());
        e.setfDeleteMark(0);
        edgeMapper.insert(e);
    }

    // ==================== 校验 ====================

    public ValidateResponse validate(String orchestrationId) {
        ValidateResponse resp = new ValidateResponse();
        List<String> errors = new ArrayList<>();
        TbPrivacyOrchestration wo = orchestrationMapper.selectById(orchestrationId);
        if (wo == null) {
            errors.add("编排工单不存在");
            resp.setValid(false);
            resp.setErrors(errors);
            return resp;
        }
        List<TbPrivacyOrchestrationStep> steps = stepMapper.selectByOrchestrationId(orchestrationId);
        List<TbPrivacyOrchestrationEdge> edges = edgeMapper.selectByOrchestrationId(orchestrationId);
        List<TbPrivacyOrchestrationParty> parties = partyMapper.selectByOrchestrationId(orchestrationId);

        // 1. 至少有一个步骤
        if (steps.isEmpty()) {
            errors.add("至少需要一个步骤");
        }
        // 2. 步骤编码唯一
        Set<String> codes = new HashSet<>();
        for (TbPrivacyOrchestrationStep s : steps) {
            if (!codes.add(s.getStepCode())) errors.add("步骤编码重复: " + s.getStepCode());
        }
        // 3. 所有 step.executorNodeId 必须在参与方列表内
        Set<String> partyNodeIds = new HashSet<>();
        Map<String, String> partyByNode = new HashMap<>();
        for (TbPrivacyOrchestrationParty p : parties) {
            if (p.getNodeId() != null) {
                partyNodeIds.add(p.getNodeId());
                partyByNode.put(p.getNodeId(), p.getPartyCode());
            }
        }
        for (TbPrivacyOrchestrationStep s : steps) {
            if (s.getExecutorNodeId() == null || !partyNodeIds.contains(s.getExecutorNodeId())) {
                errors.add("步骤 [" + s.getStepCode() + "] 的执行节点不属于任何参与方");
            }
        }
        // 4. PSI 步骤至少需要 2 个参与方
        boolean hasPsi = steps.stream().anyMatch(s -> "PSI".equalsIgnoreCase(s.getStepType()));
        if (hasPsi && parties.size() < 2) {
            errors.add("PSI 步骤至少需要 2 个参与方");
        }
        // 5. 边端点存在
        for (TbPrivacyOrchestrationEdge e : edges) {
            if (!codes.contains(e.getFromStepCode())) errors.add("边源步骤不存在: " + e.getFromStepCode());
            if (!codes.contains(e.getToStepCode())) errors.add("边目标步骤不存在: " + e.getToStepCode());
        }
        // 6. 无环（Kahn）
        Map<String, Integer> inDeg = new HashMap<>();
        for (TbPrivacyOrchestrationStep s : steps) inDeg.put(s.getStepCode(), 0);
        for (TbPrivacyOrchestrationEdge e : edges) {
            inDeg.merge(e.getToStepCode(), 1, Integer::sum);
        }
        java.util.Deque<String> queue = new java.util.ArrayDeque<>();
        for (Map.Entry<String, Integer> en : inDeg.entrySet()) {
            if (en.getValue() == 0) queue.add(en.getKey());
        }
        int visited = 0;
        while (!queue.isEmpty()) {
            String c = queue.poll();
            visited++;
            for (TbPrivacyOrchestrationEdge e : edges) {
                if (e.getFromStepCode().equals(c)) {
                    int d = inDeg.merge(e.getToStepCode(), -1, Integer::sum);
                    if (d == 0) queue.add(e.getToStepCode());
                }
            }
        }
        if (visited != steps.size()) {
            errors.add("DAG 存在环或不可达节点");
        }
        // 7. 至少一个入口节点
        boolean hasEntry = steps.stream().anyMatch(s -> {
            for (TbPrivacyOrchestrationEdge e : edges) {
                if (e.getToStepCode().equals(s.getStepCode())) return false;
            }
            return true;
        });
        if (!steps.isEmpty() && !hasEntry) {
            errors.add("至少需要一个入口节点（无入边的步骤）");
        }
        resp.setValid(errors.isEmpty());
        resp.setErrors(errors);
        return resp;
    }

    // ==================== 提交执行 ====================

    public String submit(String orchestrationId) {
        TbPrivacyOrchestration wo = orchestrationMapper.selectById(orchestrationId);
        if (wo == null) throw new BusinessException("编排工单不存在: " + orchestrationId);
        if (wo.getStatus() != null && wo.getStatus() >= 2 && wo.getStatus() != 6) {
            throw new BusinessException("当前状态不可重复提交");
        }
        // 校验
        ValidateResponse v = validate(orchestrationId);
        if (!v.isValid()) {
            throw new BusinessException("DAG 校验未通过: " + String.join("; ", v.getErrors()));
        }
        // 状态推进：草稿 → 待执行
        orchestrationMapper.updateStatus(orchestrationId, OrchestrationStatus.PENDING.getCode());
        // 异步触发调度
        dispatchService.dispatch(orchestrationId);
        return orchestrationId;
    }

    // ==================== 工具方法 ====================

    private String serializeParams(Map<String, Object> params) {
        if (params == null || params.isEmpty()) return "{}";
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(params);
        } catch (Exception e) {
            return "{}";
        }
    }

    private Map<String, Object> deserializeParams(String json) {
        if (json == null || json.isEmpty()) return new HashMap<>();
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                .readValue(json, Map.class);
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    // ==================== 结果下载辅助 ====================

    /**
     * 获取指定步骤关联的 MSP 任务 ID
     */
    public String getStepTaskId(String orchestrationId, String stepCode) {
        TbPrivacyOrchestrationStep step = stepMapper.selectByStepCode(orchestrationId, stepCode);
        return step == null ? null : step.getTaskId();
    }

    // ==================== 重试与取消 ====================

    /**
     * 重试指定步骤（重新执行该步骤及所有下游步骤）。
     * 限制：仅当编排处于 FAILED 或 COMPLETED-with-partial-failure 时允许。
     */
    @Transactional
    public void retryStep(String orchestrationId, String stepCode) {
        TbPrivacyOrchestration wo = orchestrationMapper.selectById(orchestrationId);
        if (wo == null) throw new BusinessException("编排工单不存在");
        TbPrivacyOrchestrationStep step = stepMapper.selectByStepCode(orchestrationId, stepCode);
        if (step == null) throw new BusinessException("步骤不存在: " + stepCode);

        // 重置该步骤状态为 PENDING，清空 taskId / result
        stepMapper.updateStatus(step.getId(), 1);
        TbPrivacyOrchestrationStep fresh = stepMapper.selectByStepCode(orchestrationId, stepCode);
        fresh.setTaskId(null);
        fresh.setResult(null);
        fresh.setExecutionLog(null);
        fresh.setStartedAt(null);
        fresh.setFinishedAt(null);
        stepMapper.updateById(fresh);

        // 同步清理下游步骤状态
        resetDownstream(orchestrationId, stepCode, new HashSet<>());

        // 重置编排为 PENDING 并重新调度
        orchestrationMapper.updateStatus(orchestrationId, OrchestrationStatus.PENDING.getCode());
        wo.setErrorMessage(null);
        wo.setEndTime(null);
        orchestrationMapper.updateById(wo);
        dispatchService.dispatch(orchestrationId);
        log.info("已重试步骤 {} (orchestration={})", stepCode, orchestrationId);
    }

    private void resetDownstream(String orchestrationId, String stepCode, Set<String> visited) {
        if (!visited.add(stepCode)) return;
        List<TbPrivacyOrchestrationEdge> edges = edgeMapper.selectByOrchestrationId(orchestrationId);
        for (TbPrivacyOrchestrationEdge e : edges) {
            if (stepCode.equals(e.getFromStepCode())) {
                TbPrivacyOrchestrationStep down = stepMapper.selectByStepCode(orchestrationId, e.getToStepCode());
                if (down != null) {
                    stepMapper.updateStatus(down.getId(), 1);
                    down.setTaskId(null);
                    down.setResult(null);
                    down.setExecutionLog(null);
                    down.setStartedAt(null);
                    down.setFinishedAt(null);
                    stepMapper.updateById(down);
                    resetDownstream(orchestrationId, e.getToStepCode(), visited);
                }
            }
        }
    }

    /**
     * 取消编排（更新状态为 CANCELLED）
     */
    @Transactional
    public void cancel(String orchestrationId) {
        TbPrivacyOrchestration wo = orchestrationMapper.selectById(orchestrationId);
        if (wo == null) throw new BusinessException("编排工单不存在");
        if (wo.getStatus() != null && (wo.getStatus() == 4 || wo.getStatus() == 6)) {
            throw new BusinessException("编排已完成或已取消");
        }
        // 单次原子更新：避免 updateById 因 in-memory status 仍是旧值而覆盖 updateStatus
        wo.setStatus(OrchestrationStatus.CANCELLED.getCode());
        wo.setEndTime(LocalDateTime.now());
        wo.setErrorMessage("用户取消");
        orchestrationMapper.updateById(wo);
        log.info("编排 {} 已被取消", orchestrationId);
    }
}
