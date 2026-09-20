package com.tds.dos.service.contract;

import com.tds.dos.service.orchestration.PrivacyOrchestrationService;
import com.tds.dos.service.orchestration.dto.ContractSignedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 合约事件监听（HTTP webhook 入口）
 *
 * Phase 1：TDS 通过 HTTP webhook 推送合约签署事件；
 * 不引入 Kafka 依赖（项目无 Kafka 基础设施）。
 */
@Slf4j
@Service
public class ContractEventListener {

    @Autowired
    private PrivacyOrchestrationService orchestrationService;

    /**
     * 处理合约签署事件
     */
    public String handleContractSigned(ContractSignedEvent event) {
        if (event == null || event.getContractId() == null || event.getContractId().isEmpty()) {
            throw new IllegalArgumentException("contractId 不能为空");
        }
        if (event.getParties() == null || event.getParties().isEmpty()) {
            throw new IllegalArgumentException("parties 不能为空");
        }
        log.info("收到合约签署事件: contractId={}, parties={}, template={}",
            event.getContractId(), event.getParties().size(), event.getTemplateCode());
        return orchestrationService.createFromContract(event);
    }
}
