package com.tds.dos.api.privacy;

import com.tds.dos.common.core.ApiResponse;
import com.tds.dos.service.contract.ContractEventListener;
import com.tds.dos.service.orchestration.dto.ContractSignedEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * 合约事件 HTTP Webhook 入口
 *
 * TDS 平台合约签署完成后，调用本端点触发编排工单创建。
 *
 * POST /api/dos/privacy/contract/notify
 * Body:
 * {
 *   "contractId": "CT-xxx",
 *   "title": "...",
 *   "templateCode": "PSI_2P_DEFAULT",
 *   "parties": [
 *     {"partyCode":"alice","institutionId":"inst-1","nodeId":"ray-node-001","name":"Alice银行","authorizedDatasourceIds":["ds1"]},
 *     {"partyCode":"bob","institutionId":"inst-2","nodeId":"ray-node-002","name":"Bob保险"}
 *   ]
 * }
 */
@RestController
@RequestMapping("/privacy/contract")
public class ContractWebhookController {

    @Autowired
    private ContractEventListener listener;

    @PostMapping("/notify")
    public ApiResponse<Map<String, Object>> notifyContractSigned(@RequestBody ContractSignedEvent event) {
        try {
            String orchestrationId = listener.handleContractSigned(event);
            Map<String, Object> data = new HashMap<>();
            data.put("orchestrationId", orchestrationId);
            data.put("contractId", event.getContractId());
            return ApiResponse.success(data);
        } catch (IllegalArgumentException iae) {
            return ApiResponse.error(400, iae.getMessage());
        } catch (Exception e) {
            e.printStackTrace();
            return ApiResponse.error(500, "处理失败: " + e.getMessage());
        }
    }
}
