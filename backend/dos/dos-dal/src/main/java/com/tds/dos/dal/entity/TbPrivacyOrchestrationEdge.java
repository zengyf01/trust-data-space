package com.tds.dos.dal.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 编排边（DAG 边 / 步骤依赖）实体
 */
@TableName("tb_privacy_orchestration_edge")
public class TbPrivacyOrchestrationEdge {

    @TableId
    private String id;

    private String orchestrationId;
    private String fromStepCode;
    private String toStepCode;

    /** 字段映射 JSON */
    private String dataMapping;

    /** 边条件表达式 */
    private String conditionExpr;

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
    public String getFromStepCode() { return fromStepCode; }
    public void setFromStepCode(String fromStepCode) { this.fromStepCode = fromStepCode; }
    public String getToStepCode() { return toStepCode; }
    public void setToStepCode(String toStepCode) { this.toStepCode = toStepCode; }
    public String getDataMapping() { return dataMapping; }
    public void setDataMapping(String dataMapping) { this.dataMapping = dataMapping; }
    public String getConditionExpr() { return conditionExpr; }
    public void setConditionExpr(String conditionExpr) { this.conditionExpr = conditionExpr; }
    public LocalDateTime getfCreateTime() { return fCreateTime; }
    public void setfCreateTime(LocalDateTime fCreateTime) { this.fCreateTime = fCreateTime; }
    public LocalDateTime getfUpdateTime() { return fUpdateTime; }
    public void setfUpdateTime(LocalDateTime fUpdateTime) { this.fUpdateTime = fUpdateTime; }
    public Integer getfDeleteMark() { return fDeleteMark; }
    public void setfDeleteMark(Integer fDeleteMark) { this.fDeleteMark = fDeleteMark; }
}
