package com.tds.dos.service.orchestration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationParty;
import com.tds.dos.dal.entity.TbPrivacyOrchestrationStep;
import com.tds.dos.dal.entity.TbPrivacyTemplate;
import com.tds.dos.dal.mapper.TbPrivacyTemplateMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 编排模板服务（基于 Jackson 解析模板 DAG JSON）
 */
@Slf4j
@Service
public class PrivacyTemplateService {

    @Autowired
    private TbPrivacyTemplateMapper templateMapper;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public List<TbPrivacyTemplate> listAll() {
        return templateMapper.listAll();
    }

    public Optional<TbPrivacyTemplate> getByCode(String code) {
        if (code == null || code.isEmpty()) return Optional.empty();
        return Optional.ofNullable(templateMapper.selectByCode(code));
    }

    /**
     * 把模板 DAG 实例化为草稿步骤列表（占位符 {{PARTY_N}} 替换为实际参与方 code）
     */
    public List<TbPrivacyOrchestrationStep> instantiate(TbPrivacyTemplate tpl,
                                                        List<TbPrivacyOrchestrationParty> parties,
                                                        String orchestrationId) {
        if (tpl == null || tpl.getDagDefinition() == null || tpl.getDagDefinition().isEmpty()) {
            return new ArrayList<>();
        }
        try {
            // 1. 解析模板 JSON
            JsonNode root = MAPPER.readTree(tpl.getDagDefinition());

            // 2. 替换占位符：先把所有节点序列化为字符串再做占位符替换，再重新解析
            //    （占位符出现在 executorPartyCode 字段中）
            String dagStr = root.toString();
            for (int i = 0; i < parties.size(); i++) {
                String placeholder = "{{PARTY_" + (i + 1) + "}}";
                dagStr = dagStr.replace(placeholder, parties.get(i).getPartyCode());
            }
            // 协调方默认为第一个参与方
            if (!parties.isEmpty()) {
                dagStr = dagStr.replace("{{COORDINATOR_PARTY}}", parties.get(0).getPartyCode());
            }
            JsonNode resolved = MAPPER.readTree(dagStr);

            // 3. 遍历 nodes 数组生成步骤
            List<TbPrivacyOrchestrationStep> result = new ArrayList<>();
            JsonNode nodesNode = resolved.get("nodes");
            if (nodesNode == null || !nodesNode.isArray()) return result;

            int seq = 0;
            for (JsonNode node : nodesNode) {
                TbPrivacyOrchestrationStep step = new TbPrivacyOrchestrationStep();
                step.setId(UUID.randomUUID().toString().replace("-", ""));
                step.setOrchestrationId(orchestrationId);
                step.setStepCode(textOrNull(node, "stepCode"));
                step.setStepName(textOrNull(node, "stepName"));
                step.setStepType(textOrNull(node, "stepType"));

                String partyCode = textOrNull(node, "executorPartyCode");
                step.setExecutorPartyCode(partyCode);
                // 通过参与方反查节点ID
                for (TbPrivacyOrchestrationParty p : parties) {
                    if (p.getPartyCode().equals(partyCode)) {
                        step.setExecutorNodeId(p.getNodeId());
                        break;
                    }
                }

                // 保留 params 整段（如果不是对象则置空）
                JsonNode paramsNode = node.get("params");
                step.setParams(paramsNode != null && paramsNode.isObject()
                    ? MAPPER.writeValueAsString(paramsNode) : "{}");
                step.setStatus(1);
                step.setSequence(seq++);
                step.setfCreateTime(java.time.LocalDateTime.now());
                step.setfUpdateTime(java.time.LocalDateTime.now());
                step.setfDeleteMark(0);
                result.add(step);
            }
            return result;
        } catch (Exception e) {
            log.error("模板 {} 实例化失败: {}", tpl.getTemplateCode(), e.getMessage(), e);
            return new ArrayList<>();
        }
    }

    /**
     * 从模板 JSON 提取边列表
     */
    public List<Map<String, String>> extractEdges(TbPrivacyTemplate tpl) {
        List<Map<String, String>> edges = new ArrayList<>();
        if (tpl == null || tpl.getDagDefinition() == null || tpl.getDagDefinition().isEmpty()) {
            return edges;
        }
        try {
            JsonNode root = MAPPER.readTree(tpl.getDagDefinition());
            JsonNode edgesNode = root.get("edges");
            if (edgesNode == null || !edgesNode.isArray()) return edges;
            for (JsonNode e : edgesNode) {
                String from = textOrNull(e, "from");
                String to = textOrNull(e, "to");
                if (from != null && to != null) {
                    java.util.Map<String, String> edge = new java.util.HashMap<>();
                    edge.put("from", from);
                    edge.put("to", to);
                    edges.add(edge);
                }
            }
        } catch (Exception ex) {
            log.warn("模板边解析失败: {}", ex.getMessage());
        }
        return edges;
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field)) return null;
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }
}
