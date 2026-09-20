package com.tds.dos.dal.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 编排模板实体
 */
@TableName("tb_privacy_template")
public class TbPrivacyTemplate {

    @TableId
    private String id;

    private String templateCode;
    private String templateName;

    /** PSI / HFL / VFL / CUSTOM */
    private String templateType;

    private Integer minParties;
    private Integer maxParties;

    /** DAG 模板 JSON */
    private String dagDefinition;

    /** 参数 schema JSON */
    private String paramSchema;

    private String description;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime fCreateTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime fUpdateTime;

    @TableLogic
    private Integer fDeleteMark;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTemplateCode() { return templateCode; }
    public void setTemplateCode(String templateCode) { this.templateCode = templateCode; }
    public String getTemplateName() { return templateName; }
    public void setTemplateName(String templateName) { this.templateName = templateName; }
    public String getTemplateType() { return templateType; }
    public void setTemplateType(String templateType) { this.templateType = templateType; }
    public Integer getMinParties() { return minParties; }
    public void setMinParties(Integer minParties) { this.minParties = minParties; }
    public Integer getMaxParties() { return maxParties; }
    public void setMaxParties(Integer maxParties) { this.maxParties = maxParties; }
    public String getDagDefinition() { return dagDefinition; }
    public void setDagDefinition(String dagDefinition) { this.dagDefinition = dagDefinition; }
    public String getParamSchema() { return paramSchema; }
    public void setParamSchema(String paramSchema) { this.paramSchema = paramSchema; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public LocalDateTime getfCreateTime() { return fCreateTime; }
    public void setfCreateTime(LocalDateTime fCreateTime) { this.fCreateTime = fCreateTime; }
    public LocalDateTime getfUpdateTime() { return fUpdateTime; }
    public void setfUpdateTime(LocalDateTime fUpdateTime) { this.fUpdateTime = fUpdateTime; }
    public Integer getfDeleteMark() { return fDeleteMark; }
    public void setfDeleteMark(Integer fDeleteMark) { this.fDeleteMark = fDeleteMark; }
}
