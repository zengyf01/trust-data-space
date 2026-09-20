-- ============================================================
-- 多方隐私计算编排 DDL
-- 数据库: dos
-- 与 tb_work_order / tb_task 并列，独立成系
-- ============================================================

USE dos;

-- ============================================================
-- 1. 编排工单（按 contractId 一份）
-- ============================================================
CREATE TABLE IF NOT EXISTS `tb_privacy_orchestration` (
  `id` VARCHAR(32) NOT NULL,
  `contract_id` VARCHAR(64) NOT NULL COMMENT '关联可信数据空间合同ID',
  `orchestration_code` VARCHAR(64) NOT NULL COMMENT '编排工单编号',
  `title` VARCHAR(256) DEFAULT NULL COMMENT '编排标题',
  `status` INT(2) DEFAULT 1 COMMENT '1草稿 2待执行 3执行中 4完成 5失败 6取消',
  `template_id` VARCHAR(32) DEFAULT NULL COMMENT '采用模板ID',
  `dag_definition` LONGTEXT DEFAULT NULL COMMENT '完整 DAG JSON（nodes+edges）',
  `error_message` VARCHAR(1024) DEFAULT NULL COMMENT '执行错误摘要',
  `creator` VARCHAR(64) DEFAULT NULL,
  `creator_id` VARCHAR(32) DEFAULT NULL,
  `f_tenant_id` VARCHAR(32) DEFAULT NULL,
  `f_space_id` VARCHAR(32) DEFAULT NULL,
  `start_time` DATETIME DEFAULT NULL,
  `end_time` DATETIME DEFAULT NULL,
  `f_create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
  `f_update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `f_delete_mark` INT(1) DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_contract_id` (`contract_id`),
  KEY `idx_status` (`status`),
  KEY `idx_orchestration_code` (`orchestration_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='多方隐私编排工单';

-- ============================================================
-- 2. 参与方（角色→节点→授权数据源）
-- ============================================================
CREATE TABLE IF NOT EXISTS `tb_privacy_orchestration_party` (
  `id` VARCHAR(32) NOT NULL,
  `orchestration_id` VARCHAR(32) NOT NULL,
  `party_code` VARCHAR(64) NOT NULL COMMENT '角色编码:alice/bob/carol/...',
  `party_name` VARCHAR(128) DEFAULT NULL,
  `institution_id` VARCHAR(64) DEFAULT NULL COMMENT 'TDS机构ID',
  `node_id` VARCHAR(64) DEFAULT NULL COMMENT '绑定的 Ray 节点',
  `authorized_datasources` TEXT DEFAULT NULL COMMENT '授权数据源ID列表 JSON',
  `role_type` VARCHAR(32) DEFAULT 'DATA_OWNER' COMMENT 'DATA_OWNER/RESULT_RECEIVER/COORDINATOR',
  `f_create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
  `f_update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `f_delete_mark` INT(1) DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_orch_party_code` (`orchestration_id`, `party_code`),
  KEY `idx_orchestration_id` (`orchestration_id`),
  KEY `idx_node_id` (`node_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='编排参与方';

-- ============================================================
-- 3. 编排步骤（DAG 节点）
-- ============================================================
CREATE TABLE IF NOT EXISTS `tb_privacy_orchestration_step` (
  `id` VARCHAR(32) NOT NULL,
  `orchestration_id` VARCHAR(32) NOT NULL,
  `step_code` VARCHAR(64) NOT NULL COMMENT '步骤编码(编排内唯一，如 psi_step_1)',
  `step_name` VARCHAR(128) DEFAULT NULL,
  `step_type` VARCHAR(32) NOT NULL COMMENT 'PSI / HFL / VFL / PIR / SECURE_SUM / DATA_JOIN',
  `executor_node_id` VARCHAR(64) DEFAULT NULL COMMENT '本步执行的 Ray 节点',
  `executor_party_code` VARCHAR(64) DEFAULT NULL COMMENT '在哪个参与方节点上执行',
  `params` LONGTEXT DEFAULT NULL COMMENT '步骤参数 JSON',
  `status` INT(2) DEFAULT 1 COMMENT '1待执行 2执行中 3完成 4失败 5跳过',
  `result` LONGTEXT DEFAULT NULL COMMENT '步骤执行结果 JSON',
  `execution_log` TEXT DEFAULT NULL,
  `task_id` VARCHAR(32) DEFAULT NULL COMMENT '调用 MSP tb_task 生成的任务ID',
  `sequence` INT(4) DEFAULT 0 COMMENT '拓扑序（同层内执行顺序）',
  `started_at` DATETIME DEFAULT NULL,
  `finished_at` DATETIME DEFAULT NULL,
  `f_create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
  `f_update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `f_delete_mark` INT(1) DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_orch_step_code` (`orchestration_id`, `step_code`),
  KEY `idx_orchestration_id` (`orchestration_id`),
  KEY `idx_executor_node` (`executor_node_id`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='编排步骤';

-- ============================================================
-- 4. 编排边（DAG 边 / 步骤依赖）
-- ============================================================
CREATE TABLE IF NOT EXISTS `tb_privacy_orchestration_edge` (
  `id` VARCHAR(32) NOT NULL,
  `orchestration_id` VARCHAR(32) NOT NULL,
  `from_step_code` VARCHAR(64) NOT NULL,
  `to_step_code` VARCHAR(64) NOT NULL,
  `data_mapping` LONGTEXT DEFAULT NULL COMMENT '字段映射 JSON',
  `condition_expr` VARCHAR(256) DEFAULT NULL COMMENT '边条件表达式',
  `f_create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
  `f_update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `f_delete_mark` INT(1) DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_orch_edge` (`orchestration_id`, `from_step_code`, `to_step_code`),
  KEY `idx_orchestration_id` (`orchestration_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='编排边';

-- ============================================================
-- 5. 编排模板
-- ============================================================
CREATE TABLE IF NOT EXISTS `tb_privacy_template` (
  `id` VARCHAR(32) NOT NULL,
  `template_code` VARCHAR(64) NOT NULL,
  `template_name` VARCHAR(128) NOT NULL,
  `template_type` VARCHAR(32) NOT NULL COMMENT 'PSI / HFL / VFL / CUSTOM',
  `min_parties` INT(2) DEFAULT 2,
  `max_parties` INT(2) DEFAULT 10,
  `dag_definition` LONGTEXT DEFAULT NULL COMMENT 'DAG 模板 JSON（含占位符 {{PARTY_1}} 等）',
  `param_schema` LONGTEXT DEFAULT NULL COMMENT '参数 schema JSON（前端动态表单）',
  `description` VARCHAR(512) DEFAULT NULL,
  `f_create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
  `f_update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `f_delete_mark` INT(1) DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_template_code` (`template_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='编排模板';

-- ============================================================
-- 6. 内置 PSI 模板种子数据
-- ============================================================
INSERT IGNORE INTO `tb_privacy_template`
  (`id`, `template_code`, `template_name`, `template_type`, `min_parties`, `max_parties`, `dag_definition`, `param_schema`, `description`)
VALUES (
  'tpl_psi_2party_default',
  'PSI_2P_DEFAULT',
  '两方 PSI 求交（默认）',
  'PSI',
  2, 2,
  '{"nodes":[{"stepCode":"psi_main","stepName":"PSI 求交","stepType":"PSI","executorPartyCode":"{{COORDINATOR_PARTY}}","params":{"protocol":"ECPSI","resultType":"INTERSECTION","keyColumn":"id","partyADataPath":"","partyBDataPath":""}}],"edges":[]}',
  '[{"key":"COORDINATOR_PARTY","label":"协调方","type":"party_select","required":true},{"key":"partyADataPath","label":"参与方A数据路径","type":"text","required":true},{"key":"partyBDataPath","label":"参与方B数据路径","type":"text","required":true},{"key":"keyColumn","label":"求交列名","type":"text","required":true,"default":"id"},{"key":"protocol","label":"PSI 协议","type":"select","options":["ECPSI","KKRTPSI","RR22PSI"],"default":"ECPSI"}]',
  '两方 PSI，使用 ECPSI（ECDH）协议，输出交集'
);

INSERT IGNORE INTO `tb_privacy_template`
  (`id`, `template_code`, `template_name`, `template_type`, `min_parties`, `max_parties`, `dag_definition`, `description`)
VALUES (
  'tpl_psi_3party_default',
  'PSI_3P_DEFAULT',
  '三方 PSI 求交',
  'PSI',
  3, 3,
  '{"nodes":[{"stepCode":"psi_ab","stepName":"A-B 求交","stepType":"PSI","executorPartyCode":"{{PARTY_1}}","params":{"protocol":"ECPSI"}},{"stepCode":"psi_abc","stepName":"(A∩B)∩C","stepType":"PSI","executorPartyCode":"{{PARTY_1}}","params":{"protocol":"ECPSI"},"dependsOn":["psi_ab"]}],"edges":[{"from":"psi_ab","to":"psi_abc"}]}',
  '三方 PSI：先 AB 求交，再与 C 求交'
);

INSERT IGNORE INTO `tb_privacy_template`
  (`id`, `template_code`, `template_name`, `template_type`, `min_parties`, `max_parties`, `dag_definition`, `description`)
VALUES (
  'tpl_psi_secure_sum',
  'PSI_SECURE_SUM',
  'PSI 求交 + 联合求和',
  'PSI',
  2, 5,
  '{"nodes":[{"stepCode":"psi_main","stepName":"PSI 求交","stepType":"PSI","executorPartyCode":"{{COORDINATOR_PARTY}}","params":{"protocol":"ECPSI","resultType":"INTERSECTION"}},{"stepCode":"secure_sum","stepName":"联合求和","stepType":"SECURE_SUM","executorPartyCode":"{{COORDINATOR_PARTY}}","params":{"aggColumn":"amount","method":"SECAGG"},"dependsOn":["psi_main"]}],"edges":[{"from":"psi_main","to":"secure_sum","dataMapping":{"intersection":"input_filter"}}]}',
  'PSI 求交后，对交集范围内的金额字段做联合求和'
);

-- ============================================================
-- 横向联邦 (HFL) 模板
-- ============================================================
INSERT IGNORE INTO `tb_privacy_template`
  (`id`, `template_code`, `template_name`, `template_type`, `min_parties`, `max_parties`, `dag_definition`, `description`)
VALUES (
  'tpl_hfl_2party_default',
  'HFL_2P_DEFAULT',
  '两方横向联邦（默认 LR）',
  'HFL',
  2, 5,
  '{"nodes":[{"stepCode":"hfl_train","stepName":"横向联邦训练","stepType":"HFL","executorPartyCode":"{{COORDINATOR_PARTY}}","params":{"modelType":"LR","epochs":3,"learningRate":0.1,"batchSize":64,"labelColumn":"fraud"}}],"edges":[]}',
  '多方持有相同特征不同样本，联合训练 LR 模型，预测 fraud'
);

-- ============================================================
-- 纵向联邦 (VFL) 模板
-- ============================================================
INSERT IGNORE INTO `tb_privacy_template`
  (`id`, `template_code`, `template_name`, `template_type`, `min_parties`, `max_parties`, `dag_definition`, `description`)
VALUES (
  'tpl_vfl_2party_default',
  'VFL_2P_DEFAULT',
  '两方纵向联邦（默认 SS-LR）',
  'VFL',
  2, 2,
  '{"nodes":[{"stepCode":"vfl_train","stepName":"纵向联邦训练","stepType":"VFL","executorPartyCode":"{{COORDINATOR_PARTY}}","params":{"modelType":"SS_LR","epochs":3,"learningRate":0.1,"labelColumn":"fraud","labelOwner":"alice","featureColumns":{"alice":["annual_income","num_late_payments"],"bob":["monthly_transactions","online_purchase_ratio"]}}}],"edges":[]}',
  'Alice 持标签 + 部分特征，Bob 持另一部分特征，联合训练 SS-LR'
);

-- ============================================================
-- 自定义 DAG 模板（PSI + HFL 联合）
-- ============================================================
INSERT IGNORE INTO `tb_privacy_template`
  (`id`, `template_code`, `template_name`, `template_type`, `min_parties`, `max_parties`, `dag_definition`, `description`)
VALUES (
  'tpl_compose_psi_hfl',
  'COMPOSE_PSI_HFL',
  'PSI 联合 + 横向联邦训练',
  'CUSTOM',
  2, 5,
  '{"nodes":[{"stepCode":"psi_align","stepName":"PSI 样本对齐","stepType":"PSI","executorPartyCode":"{{COORDINATOR_PARTY}}","params":{"protocol":"ECPSI","resultType":"INTERSECTION"}},{"stepCode":"hfl_train","stepName":"对齐后联合训练","stepType":"HFL","executorPartyCode":"{{COORDINATOR_PARTY}}","params":{"modelType":"LR","epochs":3,"learningRate":0.1,"labelColumn":"fraud"},"dependsOn":["psi_align"]}],"edges":[{"from":"psi_align","to":"hfl_train","dataMapping":{"intersection":"aligned_train_data"}}]}',
  '先 PSI 对齐样本，再在交集上做横向联邦训练'
);
