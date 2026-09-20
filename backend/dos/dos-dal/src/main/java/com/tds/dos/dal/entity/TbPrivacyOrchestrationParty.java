package com.tds.dos.dal.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 编排参与方实体
 */
@TableName("tb_privacy_orchestration_party")
public class TbPrivacyOrchestrationParty {

    @TableId
    private String id;

    /** 所属编排工单ID */
    private String orchestrationId;

    /** 角色编码: alice/bob/carol/... */
    private String partyCode;

    private String partyName;

    /** TDS 机构ID */
    private String institutionId;

    /** 绑定的 Ray 节点ID */
    private String nodeId;

    /** 授权数据源ID列表 JSON */
    private String authorizedDatasources;

    /** DATA_OWNER / RESULT_RECEIVER / COORDINATOR */
    private String roleType;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime fCreateTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime fUpdateTime;

    @TableLogic
    private Integer fDeleteMark;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOrchestrationId() { return orchestrationId; }
    public void setOrchestrationId(String orchestrationId) { this.orchestrationId = orchestrationId; }
    public String getPartyCode() { return partyCode; }
    public void setPartyCode(String partyCode) { this.partyCode = partyCode; }
    public String getPartyName() { return partyName; }
    public void setPartyName(String partyName) { this.partyName = partyName; }
    public String getInstitutionId() { return institutionId; }
    public void setInstitutionId(String institutionId) { this.institutionId = institutionId; }
    public String getNodeId() { return nodeId; }
    public void setNodeId(String nodeId) { this.nodeId = nodeId; }
    public String getAuthorizedDatasources() { return authorizedDatasources; }
    public void setAuthorizedDatasources(String authorizedDatasources) { this.authorizedDatasources = authorizedDatasources; }
    public String getRoleType() { return roleType; }
    public void setRoleType(String roleType) { this.roleType = roleType; }
    public LocalDateTime getfCreateTime() { return fCreateTime; }
    public void setfCreateTime(LocalDateTime fCreateTime) { this.fCreateTime = fCreateTime; }
    public LocalDateTime getfUpdateTime() { return fUpdateTime; }
    public void setfUpdateTime(LocalDateTime fUpdateTime) { this.fUpdateTime = fUpdateTime; }
    public Integer getfDeleteMark() { return fDeleteMark; }
    public void setfDeleteMark(Integer fDeleteMark) { this.fDeleteMark = fDeleteMark; }
}
