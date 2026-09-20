package com.tds.dos.service.orchestration.dto;

import lombok.Data;

/**
 * 合约参与方信息（合约事件传入）
 */
@Data
public class PartyInfo {
    /** 角色编码：alice / bob / carol ... */
    private String partyCode;
    private String name;
    /** TDS 机构ID */
    private String institutionId;
    /** 绑定的 Ray 节点 */
    private String nodeId;
    /** 授权数据源ID列表 */
    private java.util.List<String> authorizedDatasourceIds;
    /** DATA_OWNER / RESULT_RECEIVER / COORDINATOR */
    private String roleType;
}
