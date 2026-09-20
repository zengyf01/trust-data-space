package com.tds.dos.dal.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 编排步骤（DAG 节点）实体
 */
@TableName("tb_privacy_orchestration_step")
public class TbPrivacyOrchestrationStep {

    @TableId
    private String id;

    private String orchestrationId;

    /** 步骤编码（编排内唯一） */
    private String stepCode;

    private String stepName;

    /** PSI / HFL / VFL / PIR / SECURE_SUM / DATA_JOIN */
    private String stepType;

    /** 本步执行的 Ray 节点 */
    private String executorNodeId;

    /** 在哪个参与方节点上执行 */
    private String executorPartyCode;

    /** 步骤参数 JSON */
    private String params;

    /** 1待执行 2执行中 3完成 4失败 5跳过 */
    private Integer status;

    /** 步骤执行结果 JSON */
    private String result;

    private String executionLog;

    /** 调用 MSP tb_task 生成的任务ID */
    private String taskId;

    /** 拓扑序（同层内执行顺序） */
    private Integer sequence;

    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;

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
    public String getStepCode() { return stepCode; }
    public void setStepCode(String stepCode) { this.stepCode = stepCode; }
    public String getStepName() { return stepName; }
    public void setStepName(String stepName) { this.stepName = stepName; }
    public String getStepType() { return stepType; }
    public void setStepType(String stepType) { this.stepType = stepType; }
    public String getExecutorNodeId() { return executorNodeId; }
    public void setExecutorNodeId(String executorNodeId) { this.executorNodeId = executorNodeId; }
    public String getExecutorPartyCode() { return executorPartyCode; }
    public void setExecutorPartyCode(String executorPartyCode) { this.executorPartyCode = executorPartyCode; }
    public String getParams() { return params; }
    public void setParams(String params) { this.params = params; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    public String getExecutionLog() { return executionLog; }
    public void setExecutionLog(String executionLog) { this.executionLog = executionLog; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
    public Integer getSequence() { return sequence; }
    public void setSequence(Integer sequence) { this.sequence = sequence; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }
    public LocalDateTime getfCreateTime() { return fCreateTime; }
    public void setfCreateTime(LocalDateTime fCreateTime) { this.fCreateTime = fCreateTime; }
    public LocalDateTime getfUpdateTime() { return fUpdateTime; }
    public void setfUpdateTime(LocalDateTime fUpdateTime) { this.fUpdateTime = fUpdateTime; }
    public Integer getfDeleteMark() { return fDeleteMark; }
    public void setfDeleteMark(Integer fDeleteMark) { this.fDeleteMark = fDeleteMark; }
}
