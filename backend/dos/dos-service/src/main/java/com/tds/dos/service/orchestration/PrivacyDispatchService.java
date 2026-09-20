package com.tds.dos.service.orchestration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tds.dos.common.enums.OrchestrationStatus;
import com.tds.dos.dal.entity.TbPrivacyOrchestration;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationEdge;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationParty;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationStep;
import com.tds.dos.dal.mapper.TbPrivacyOrchestrationEdgeMapper;
import com.tds.dos.dal.mapper.TbPrivacyOrchestrationMapper;
import com.tds.dos.dal.mapper.TbPrivacyOrchestrationPartyMapper;
import com.tds.dos.dal.mapper.TbPrivacyOrchestrationStepMapper;
import com.tds.dos.service.privacycompute.IPrivacyComputeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 编排调度服务（DOS 中心调度）
 *
 * 按 DAG 拓扑顺序逐层执行步骤。
 * PSI 步骤调用现有 IPrivacyComputeService.executePsiTask() 复用全部执行链路。
 */
@Slf4j
@Service
public class PrivacyDispatchService {

    @Autowired private TbPrivacyOrchestrationMapper orchestrationMapper;
    @Autowired private TbPrivacyOrchestrationStepMapper stepMapper;
    @Autowired private TbPrivacyOrchestrationEdgeMapper edgeMapper;
    @Autowired private IPrivacyComputeService privacyComputeService;
    @Autowired private TbPrivacyOrchestrationPartyMapper partyMapper;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 异步调度入口：拓扑排序后按层执行。
     */
    @Async("orchestrationExecutor")
    public void dispatch(String orchestrationId) {
        log.info("开始调度编排工单: {}", orchestrationId);
        try {
            orchestrationMapper.updateStatus(orchestrationId, OrchestrationStatus.RUNNING.getCode());

            List<TbPrivacyOrchestrationStep> steps = stepMapper.selectByOrchestrationId(orchestrationId);
            List<TbPrivacyOrchestrationEdge> edges = edgeMapper.selectByOrchestrationId(orchestrationId);
            if (steps.isEmpty()) {
                orchestrationMapper.updateStatus(orchestrationId, OrchestrationStatus.COMPLETED.getCode());
                return;
            }

            // 拓扑排序（Kahn 算法）
            List<TbPrivacyOrchestrationStep> ordered = topologicalSort(steps, edges);
            log.info("编排 {} DAG 拓扑顺序: {}", orchestrationId,
                ordered.stream().map(TbPrivacyOrchestrationStep::getStepCode).reduce("", (a, b) -> a + " -> " + b));

            // 按层执行：每层等待上层全部完成
            Map<String, TbPrivacyOrchestrationStep> stepByCode = new LinkedHashMap<>();
            for (TbPrivacyOrchestrationStep s : ordered) stepByCode.put(s.getStepCode(), s);

            Map<String, Set<String>> incoming = new HashMap<>();
            Map<String, Set<String>> outgoing = new HashMap<>();
            for (TbPrivacyOrchestrationStep s : steps) {
                incoming.put(s.getStepCode(), new HashSet<>());
                outgoing.put(s.getStepCode(), new HashSet<>());
            }
            for (TbPrivacyOrchestrationEdge e : edges) {
                incoming.get(e.getToStepCode()).add(e.getFromStepCode());
                outgoing.get(e.getFromStepCode()).add(e.getToStepCode());
            }

            // 已完成集合
            Set<String> done = new HashSet<>();
            while (done.size() < ordered.size()) {
                // 找当前层：所有入边都已完成的步骤
                List<TbPrivacyOrchestrationStep> layer = new ArrayList<>();
                for (TbPrivacyOrchestrationStep s : ordered) {
                    if (done.contains(s.getStepCode())) continue;
                    if (incoming.get(s.getStepCode()).stream().allMatch(done::contains)) {
                        layer.add(s);
                    }
                }
                if (layer.isEmpty()) break; // 防死循环
                // 顺序执行当前层
                for (TbPrivacyOrchestrationStep step : layer) {
                    try {
                        executeStep(step, orchestrationId);
                        done.add(step.getStepCode());
                    } catch (Exception e) {
                        log.error("步骤 {} 执行失败: {}", step.getStepCode(), e.getMessage(), e);
                        stepMapper.markFailed(step.getId(), e.getMessage());
                        orchestrationMapper.updateStatus(orchestrationId, OrchestrationStatus.FAILED.getCode());
                        TbPrivacyOrchestration wo = orchestrationMapper.selectById(orchestrationId);
                        if (wo != null) {
                            wo.setErrorMessage("步骤 " + step.getStepCode() + " 执行失败: " + e.getMessage());
                            wo.setEndTime(LocalDateTime.now());
                            orchestrationMapper.updateById(wo);
                        }
                        return;
                    }
                }
            }
            // 全部完成
            TbPrivacyOrchestration wo = orchestrationMapper.selectById(orchestrationId);
            if (wo != null) {
                wo.setEndTime(LocalDateTime.now());
                wo.setErrorMessage(null);
                orchestrationMapper.updateById(wo);
            }
            orchestrationMapper.updateStatus(orchestrationId, OrchestrationStatus.COMPLETED.getCode());
            log.info("编排 {} 调度完成", orchestrationId);
        } catch (Exception e) {
            log.error("编排 {} 调度异常: {}", orchestrationId, e.getMessage(), e);
            orchestrationMapper.updateStatus(orchestrationId, OrchestrationStatus.FAILED.getCode());
            TbPrivacyOrchestration wo = orchestrationMapper.selectById(orchestrationId);
            if (wo != null) {
                wo.setErrorMessage("调度异常: " + e.getMessage());
                wo.setEndTime(LocalDateTime.now());
                orchestrationMapper.updateById(wo);
            }
        }
    }

    /**
     * 执行单个步骤（根据 stepType 分发）
     */
    private void executeStep(TbPrivacyOrchestrationStep step, String orchestrationId) {
        log.info("执行步骤: {} (type={}, executor={})", step.getStepCode(), step.getStepType(), step.getExecutorNodeId());
        Map<String, Object> params = parseParams(step.getParams());

        switch (step.getStepType().toUpperCase()) {
            case "PSI":
                executePsiStep(step, params);
                break;
            case "HFL":
                executeHflStep(step, params);
                break;
            case "VFL":
                executeVflStep(step, params);
                break;
            case "SECURE_SUM":
                log.warn("SECURE_SUM 暂以占位实现: 复用 PSI 步骤结果做联合统计");
                break;
            case "DATA_JOIN":
                log.warn("DATA_JOIN 暂以占位实现");
                break;
            case "PIR":
            default:
                throw new UnsupportedOperationException("暂不支持步骤类型: " + step.getStepType());
        }
    }

    /**
     * PSI 步骤执行：复用现有 IPrivacyComputeService.executePsiTask
     */
    private void executePsiStep(TbPrivacyOrchestrationStep step, Map<String, Object> params) {
        String taskName = "orch-psi-" + step.getStepCode() + "-" + System.currentTimeMillis();
        String partyADataPath = stringParam(params, "partyADataPath");
        String partyBDataPath = stringParam(params, "partyBDataPath");
        String keyColumn = stringParam(params, "keyColumn");
        String protocol = stringParam(params, "protocol");
        if (protocol == null) protocol = "ECPSI";

        if (partyADataPath == null || partyBDataPath == null || keyColumn == null) {
            throw new IllegalArgumentException("PSI 步骤参数缺失: partyADataPath/partyBDataPath/keyColumn");
        }
        stepMapper.markRunning(step.getId(), null);

        // 构造 PSI 参数（包含 partyANodeId/partyBNodeId 以避免按在线节点顺序回退）
        Map<String, Object> psiParams = new HashMap<>(params);
        psiParams.putIfAbsent("protocol", protocol);
        psiParams.putIfAbsent("resultType", "INTERSECTION");

        // 调用现有 PSI 执行入口（5 参数签名）
        String taskId = privacyComputeService.executePsiTask(
            taskName, partyADataPath, partyBDataPath, keyColumn, psiParams);
        // executePsiTask 仅创建任务，需触发执行（PsiTaskExecutor 调度）
        privacyComputeService.executeTask(taskId);

        stepMapper.markRunning(step.getId(), taskId);
        // 轮询直到完成
        Integer finalStatus = pollTaskStatus(taskId);
        // 写回结果
        String resultJson = privacyComputeService.getTaskResult(taskId);
        stepMapper.markSuccess(step.getId(), resultJson);
        log.info("PSI 步骤 {} 完成, taskId={}, status={}", step.getStepCode(), taskId, finalStatus);
    }

    /**
     * HFL 步骤执行（复用 createFederatedLearningTask 5 参数签名，按参与方映射节点）
     */
    private void executeHflStep(TbPrivacyOrchestrationStep step, Map<String, Object> params) {
        log.info("HFL 步骤通过编排调度执行, 复用 IPrivacyComputeService.createFederatedLearningTask");
        String taskName = "orch-hfl-" + step.getStepCode();
        // 按编排参与方顺序构造 participant 列表（节点 ID）
        List<TbPrivacyOrchestrationParty> parties = partyMapper.selectByOrchestrationId(step.getOrchestrationId());
        List<String> participants = new java.util.ArrayList<>();
        for (TbPrivacyOrchestrationParty p : parties) {
            if (p.getNodeId() != null) participants.add(p.getNodeId());
        }
        if (participants.size() < 2) {
            throw new IllegalArgumentException("HFL 至少需要 2 个参与方节点，当前 " + participants.size());
        }
        String labelColumn = stringParam(params, "labelColumn");
        // featureColumns 可能是 List<String> 或以逗号分隔的字符串
        java.util.List<String> features = new java.util.ArrayList<>();
        Object fcObj = params.get("featureColumns");
        if (fcObj instanceof java.util.List) {
            features.addAll((java.util.List<String>) fcObj);
        } else if (fcObj instanceof String) {
            String fc = (String) fcObj;
            if (!fc.isEmpty()) features.addAll(java.util.Arrays.asList(fc.split(",")));
        } else if (fcObj == null) {
            // 默认使用 HFL 数据的所有特征列（除主键和 label）
            features.addAll(java.util.Arrays.asList(
                "age", "annual_income", "credit_score",
                "num_credit_cards", "num_late_payments",
                "monthly_transactions", "online_purchase_ratio", "account_active_days"));
        }
        stepMapper.markRunning(step.getId(), null);
        String taskId = privacyComputeService.createFederatedLearningTask(
            taskName, participants, labelColumn, features, params);
        privacyComputeService.executeTask(taskId);
        stepMapper.markRunning(step.getId(), taskId);
        pollTaskStatus(taskId);
        stepMapper.markSuccess(step.getId(), privacyComputeService.getTaskResult(taskId));
    }

    /**
     * VFL 步骤执行（复用 createVerticalFlTask 5 参数签名，按参与方映射节点）
     */
    private void executeVflStep(TbPrivacyOrchestrationStep step, Map<String, Object> params) {
        log.info("VFL 步骤通过编排调度执行, 复用 IPrivacyComputeService.createVerticalFlTask");
        String taskName = "orch-vfl-" + step.getStepCode();
        List<TbPrivacyOrchestrationParty> parties = partyMapper.selectByOrchestrationId(step.getOrchestrationId());
        List<String> participants = new java.util.ArrayList<>();
        for (TbPrivacyOrchestrationParty p : parties) {
            if (p.getNodeId() != null) participants.add(p.getNodeId());
        }
        if (participants.size() < 2) {
            throw new IllegalArgumentException("VFL 至少需要 2 个参与方节点，当前 " + participants.size());
        }
        String labelColumn = stringParam(params, "labelColumn");
        @SuppressWarnings("unchecked")
        java.util.Map<String, java.util.List<String>> featureMap =
            params.get("featureColumns") instanceof java.util.Map
                ? (java.util.Map<String, java.util.List<String>>) params.get("featureColumns")
                : new HashMap<>();
        stepMapper.markRunning(step.getId(), null);
        String taskId = privacyComputeService.createVerticalFlTask(
            taskName, participants, labelColumn, featureMap, params);
        privacyComputeService.executeTask(taskId);
        stepMapper.markRunning(step.getId(), taskId);
        pollTaskStatus(taskId);
        stepMapper.markSuccess(step.getId(), privacyComputeService.getTaskResult(taskId));
    }

    /**
     * 轮询任务状态，超时 540s
     */
    private Integer pollTaskStatus(String taskId) {
        long deadline = System.currentTimeMillis() + 540_000L;
        Integer status = null;
        while (System.currentTimeMillis() < deadline) {
            try {
                status = privacyComputeService.queryTaskStatus(taskId);
                if (status == null) {
                    Thread.sleep(3000);
                    continue;
                }
                // 4完成 5失败 6取消
                if (status == 4 || status == 5 || status == 6) return status;
                Thread.sleep(3000);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("轮询被中断", ie);
            }
        }
        throw new RuntimeException("任务执行超时: " + taskId);
    }

    private static List<TbPrivacyOrchestrationStep> topologicalSort(
            List<TbPrivacyOrchestrationStep> steps, List<TbPrivacyOrchestrationEdge> edges) {
        Map<String, Integer> inDeg = new HashMap<>();
        for (TbPrivacyOrchestrationStep s : steps) inDeg.put(s.getStepCode(), 0);
        for (TbPrivacyOrchestrationEdge e : edges) inDeg.merge(e.getToStepCode(), 1, Integer::sum);
        Deque<String> queue = new ArrayDeque<>();
        for (java.util.Map.Entry<String, Integer> en : inDeg.entrySet()) {
            if (en.getValue() == 0) queue.add(en.getKey());
        }
        List<TbPrivacyOrchestrationStep> ordered = new ArrayList<>();
        Map<String, TbPrivacyOrchestrationStep> map = new LinkedHashMap<>();
        for (TbPrivacyOrchestrationStep s : steps) map.put(s.getStepCode(), s);
        while (!queue.isEmpty()) {
            String c = queue.poll();
            ordered.add(map.get(c));
            for (TbPrivacyOrchestrationEdge e : edges) {
                if (e.getFromStepCode().equals(c)) {
                    int d = inDeg.merge(e.getToStepCode(), -1, Integer::sum);
                    if (d == 0) queue.add(e.getToStepCode());
                }
            }
        }
        return ordered;
    }

    private static Map<String, Object> parseParams(String json) {
        if (json == null || json.isEmpty()) return new HashMap<>();
        try { return MAPPER.readValue(json, Map.class); }
        catch (Exception e) { return new HashMap<>(); }
    }

    private static String stringParam(Map<String, Object> params, String key) {
        Object v = params.get(key);
        return v == null ? null : v.toString();
    }
}
