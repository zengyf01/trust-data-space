package com.tds.dos.service.orchestration.dto;

import lombok.Data;
import java.util.List;

/**
 * 合约签署事件（HTTP webhook payload）
 */
@Data
public class ContractSignedEvent {
    /** TDS 合约ID */
    private String contractId;
    /** 合约标题（可选） */
    private String title;
    /** 参与方列表 */
    private List<PartyInfo> parties;
    /** 采用的模板编码（如 PSI_2P_DEFAULT），为空则默认 PSI_2P_DEFAULT */
    private String templateCode;
    /** 租户ID */
    private String tenantId;
    /** 数据空间ID */
    private String spaceId;
    /** 触发者 */
    private String creator;
    private String creatorId;
}
