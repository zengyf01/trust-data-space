<template>
  <div>
    <a-card title="隐私计算任务列表">
      <template #extra>
        <a-space>
          <a-select v-model:value="filterStatus" placeholder="状态筛选" allow-clear style="width: 120px" @change="handleFilterChange">
            <a-select-option :value="1">已创建</a-select-option>
            <a-select-option :value="2">待执行</a-select-option>
            <a-select-option :value="3">运行中</a-select-option>
            <a-select-option :value="4">已完成</a-select-option>
            <a-select-option :value="5">失败</a-select-option>
            <a-select-option :value="6">已取消</a-select-option>
          </a-select>
          <a-select v-model:value="filterType" placeholder="类型筛选" allow-clear style="width: 140px" @change="handleFilterChange">
            <a-select-option :value="1">隐私求交(PSI)</a-select-option>
            <a-select-option :value="3">横向联邦</a-select-option>
            <a-select-option :value="5">纵向联邦</a-select-option>
            <a-select-option :value="8">隐匿查询(PIR)</a-select-option>
          </a-select>
          <a-input-search v-model:value="searchKey" placeholder="搜索任务ID/名称" style="width: 200px" @search="handleSearchTask" />
          <a-button type="primary" @click="handleCreate">新增</a-button>
          <a-button @click="handleRefreshTasks">刷新</a-button>
          <a-button type="danger" :disabled="selectedRowKeys.length === 0" @click="handleBatchDelete">批量删除</a-button>
        </a-space>
      </template>
      <a-table :columns="taskColumns" :data-source="tasks" :loading="tasksLoading" :pagination="taskPagination" :row-selection="{ selectedRowKeys, onChange: onSelectChange }" row-key="taskId" @change="handleTableChange">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'status'">
            <a-tag :color="getTaskStatusColor(record.status)">
              {{ getTaskStatusText(record.status) }}
            </a-tag>
          </template>
          <template v-else-if="column.key === 'type'">
            <a-tag>{{ getTaskTypeText(record.type) }}</a-tag>
          </template>
          <template v-else-if="column.key === 'action'">
            <a-space>
              <a-button size="small" @click="handleTaskDetail(record)">详情</a-button>
              <a-button size="small" @click="handleEditTask(record)" v-if="record.status === 1 || record.status === 2">编辑</a-button>
              <a-button size="small" type="primary" @click="handleExecuteTask(record)" v-if="record.status === 1 || record.status === 2" :loading="executingTaskId === record.taskId">
                {{ executingTaskId === record.taskId ? '执行中...' : '执行' }}
              </a-button>
              <a-button size="small" @click="handleQueryTaskStatus(record)" v-if="[2, 3].includes(record.status)">查询状态</a-button>
              <a-button size="small" danger @click="handleCancelTask(record)" v-if="![4, 5, 6].includes(record.status)">取消</a-button>
              <a-button size="small" type="primary" @click="handleGetTaskResult(record)" v-if="record.status === 4">查看结果</a-button>
              <a-button size="small" danger @click="handleDeleteTask(record)" v-if="[5, 6].includes(record.status)">删除</a-button>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>

    <!-- 任务详情弹窗 -->
    <a-modal
      v-model:open="taskDetailVisible"
      :footer="null"
      width="800px"
      :destroy-on-close="true"
      class="task-detail-modal"
    >
      <template #title>
        <span class="detail-title-name">{{ currentTask?.name || '任务详情' }}</span>
      </template>

      <a-tabs v-if="currentTask" v-model:activeKey="detailActiveTab">
        <!-- 基本信息页签：卡片式布局 -->
        <a-tab-pane key="basic" tab="基本信息" force-render>
          <!-- 顶部状态条 -->
          <div class="detail-summary-bar">
            <div class="summary-tags">
              <a-tag :color="getTaskStatusColor(currentTask.status)" class="summary-tag-lg">
                {{ getTaskStatusText(currentTask.status) }}
              </a-tag>
              <a-tag color="blue" class="summary-tag-lg">{{ getTaskTypeText(currentTask.type) }}</a-tag>
              <a-tag v-if="taskParams.nodeMode" color="purple" class="summary-tag-lg">{{ taskParams.nodeMode }}</a-tag>
            </div>
            <div class="summary-meta">
              <span v-if="currentTask.createTime">{{ currentTask.createTime }}</span>
            </div>
          </div>

          <!-- ============ PSI / FL / VFL ============ -->
          <template v-if="[1, 3, 5].includes(currentTask.type)">
            <!-- 基础信息卡片 -->
            <div class="detail-section-card">
              <div class="detail-section-header">
                <span class="detail-section-title">基础信息</span>
              </div>
              <div class="detail-section-body">
                <div class="field-grid">
                  <div v-if="currentTask.type === 1" class="field-cell">
                    <div class="field-label">关联键列</div>
                    <div class="field-value">
                      <code class="code-pill">{{ taskParams.keyColumn || '-' }}</code>
                    </div>
                  </div>
                  <div v-if="currentTask.type === 3" class="field-cell">
                    <div class="field-label">标签列</div>
                    <div class="field-value">
                      <code class="code-pill">{{ taskParams.labelColumn || '-' }}</code>
                    </div>
                  </div>
                  <div v-if="currentTask.type === 5" class="field-cell">
                    <div class="field-label">标签列</div>
                    <div class="field-value">
                      <code class="code-pill">{{ taskParams.labelColumn || '-' }}</code>
                    </div>
                  </div>
                  <div v-if="currentTask.type === 3" class="field-cell">
                    <div class="field-label">模型类型</div>
                    <div class="field-value">
                      <span class="value-text">{{ taskParams.modelType ? formatFlModel(taskParams.modelType) : '-' }}</span>
                    </div>
                  </div>
                  <div v-if="currentTask.type === 3" class="field-cell field-cell-wide">
                    <div class="field-label">特征列</div>
                    <div class="field-value">
                      <a-tag v-for="col in splitFeatures(taskParams.featureColumns)" :key="col" color="blue" class="value-tag">
                        {{ col }}
                      </a-tag>
                      <span v-if="!taskParams.featureColumns || (Array.isArray(taskParams.featureColumns) ? taskParams.featureColumns.length === 0 : !taskParams.featureColumns)" class="value-text">-</span>
                    </div>
                  </div>
                </div>
              </div>
            </div>

            <!-- 参与方配置卡片 -->
            <div class="detail-section-card">
              <div class="detail-section-header">
                <span class="detail-section-title">参与方配置</span>
              </div>
              <div class="detail-section-body">
                <div class="party-grid">
                  <!-- 参与方1 -->
                  <div class="party-card-new party-card-a-new">
                    <div class="party-card-header">
                      <span class="party-card-icon">A</span>
                      <span class="party-card-name">参与方 1</span>
                      <span class="party-card-role">数据提供方</span>
                    </div>
                    <div class="party-card-body">
                      <div class="field-cell">
                        <div class="field-label">节点</div>
                        <div class="field-value">
                          <span class="value-text">{{ formatNodeName(taskParams.partyANodeId) }}</span>
                        </div>
                      </div>
                      <div class="field-cell">
                        <div class="field-label">数据路径</div>
                        <div class="field-value">
                          <code class="code-pill">{{ taskParams.partyADataPath || '-' }}</code>
                        </div>
                      </div>
                      <div v-if="currentTask.type === 5" class="field-cell">
                        <div class="field-label">特征列</div>
                        <div class="field-value">
                          <a-tag v-for="col in splitFeatures(taskParams.partyAFeatureColumns)" :key="col" color="blue" class="value-tag">
                            {{ col }}
                          </a-tag>
                          <span v-if="!taskParams.partyAFeatureColumns || (Array.isArray(taskParams.partyAFeatureColumns) ? taskParams.partyAFeatureColumns.length === 0 : !taskParams.partyAFeatureColumns)" class="value-text">-</span>
                        </div>
                      </div>
                    </div>
                  </div>
                  <!-- 参与方2 -->
                  <div class="party-card-new party-card-b-new">
                    <div class="party-card-header">
                      <span class="party-card-icon">B</span>
                      <span class="party-card-name">参与方 2</span>
                      <span class="party-card-role">数据提供方</span>
                    </div>
                    <div class="party-card-body">
                      <div class="field-cell">
                        <div class="field-label">节点</div>
                        <div class="field-value">
                          <span class="value-text">{{ formatNodeName(taskParams.partyBNodeId) }}</span>
                        </div>
                      </div>
                      <div class="field-cell">
                        <div class="field-label">数据路径</div>
                        <div class="field-value">
                          <code class="code-pill">{{ taskParams.partyBDataPath || '-' }}</code>
                        </div>
                      </div>
                      <div v-if="currentTask.type === 5" class="field-cell">
                        <div class="field-label">特征列</div>
                        <div class="field-value">
                          <a-tag v-for="col in splitFeatures(taskParams.partyBFeatureColumns)" :key="col" color="purple" class="value-tag">
                            {{ col }}
                          </a-tag>
                          <span v-if="!taskParams.partyBFeatureColumns || (Array.isArray(taskParams.partyBFeatureColumns) ? taskParams.partyBFeatureColumns.length === 0 : !taskParams.partyBFeatureColumns)" class="value-text">-</span>
                        </div>
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            </div>

            <!-- 计算配置卡片 -->
            <div class="detail-section-card">
              <div class="detail-section-header">
                <span class="detail-section-title">计算配置</span>
              </div>
              <div class="detail-section-body">
                <div class="field-grid">
                  <template v-if="currentTask.type === 1">
                    <div class="field-cell">
                      <div class="field-label">协议类型</div>
                      <div class="field-value">
                        <a-tag color="cyan" class="value-tag-lg">{{ taskParams.protocol || 'ECPSI' }}</a-tag>
                      </div>
                    </div>
                    <div class="field-cell">
                      <div class="field-label">结果类型</div>
                      <div class="field-value">
                        <a-tag color="blue" class="value-tag-lg">{{ taskParams.resultType === 'INTERSECTION' ? '交集' : taskParams.resultType === 'UNION' ? '并集' : (taskParams.resultType || '-') }}</a-tag>
                      </div>
                    </div>
                  </template>
                  <!-- HFL 计算配置（从执行结果读取，参数中未存储） -->
                  <template v-if="currentTask.type === 3">
                    <div class="field-cell">
                      <div class="field-label">训练轮次</div>
                      <div class="field-value"><span class="value-num">{{ computedResultMap?.party_alice?.epochs ?? '-' }}</span></div>
                    </div>
                    <div class="field-cell">
                      <div class="field-label">批量大小</div>
                      <div class="field-value"><span class="value-num">{{ taskParams.batchSize ?? '-' }}</span></div>
                    </div>
                    <div class="field-cell">
                      <div class="field-label">学习率</div>
                      <div class="field-value"><span class="value-num">{{ taskParams.learningRate ?? '-' }}</span></div>
                    </div>
                    <div class="field-cell">
                      <div class="field-label">交付模式</div>
                      <div class="field-value">
                        <span class="value-text">{{ computedResultMap?.deliveryMode === 'AGGREGATOR_ONLY' ? '聚合方保存模型' : computedResultMap?.deliveryMode === 'ALL_PARTIES' ? '各方保存本地模型' : (taskParams.deliveryMode || '-') }}</span>
                      </div>
                    </div>
                  </template>
                  <!-- VFL 计算配置 -->
                  <template v-if="currentTask.type === 5">
                    <div class="field-cell">
                      <div class="field-label">标签拥有方</div>
                      <div class="field-value">
                        <a-tag v-if="taskParams.labelOwner === 'alice'" color="blue" class="value-tag">参与方 1 (Alice)</a-tag>
                        <a-tag v-else-if="taskParams.labelOwner === 'bob'" color="purple" class="value-tag">参与方 2 (Bob)</a-tag>
                        <span v-else class="value-text">-</span>
                      </div>
                    </div>
                    <div class="field-cell">
                      <div class="field-label">样本 ID 列</div>
                      <div class="field-value">
                        <code class="code-pill">{{ taskParams.idColumn || '-' }}</code>
                      </div>
                    </div>
                    <div class="field-cell field-cell-wide">
                      <div class="field-label">Alice 特征列</div>
                      <div class="field-value">
                        <a-tag v-for="col in splitFeatures(taskParams.partyAFeatureColumns)" :key="col" color="blue" class="value-tag">{{ col }}</a-tag>
                        <span v-if="!taskParams.partyAFeatureColumns" class="value-text">-</span>
                      </div>
                    </div>
                    <div class="field-cell field-cell-wide">
                      <div class="field-label">Bob 特征列</div>
                      <div class="field-value">
                        <a-tag v-for="col in splitFeatures(taskParams.partyBFeatureColumns)" :key="col" color="purple" class="value-tag">{{ col }}</a-tag>
                        <span v-if="!taskParams.partyBFeatureColumns" class="value-text">-</span>
                      </div>
                    </div>
                  </template>
                  <template v-if="[1, 3, 5].includes(currentTask.type)">
                    <div class="field-cell">
                      <div class="field-label">节点模式</div>
                      <div class="field-value">
                        <a-tag color="purple" class="value-tag-lg">{{ taskParams.nodeMode || 'RAY' }}</a-tag>
                      </div>
                    </div>
                  </template>
                </div>
              </div>
            </div>
          </template>

          <!-- ============ PIR ============ -->
          <template v-if="currentTask.type === 8">
            <!-- 基础信息卡片 -->
            <div class="detail-section-card">
              <div class="detail-section-header">
                <span class="detail-section-title">基础信息</span>
              </div>
              <div class="detail-section-body">
                <div class="field-grid">
                  <div class="field-cell">
                    <div class="field-label">PIR 协议</div>
                    <div class="field-value">
                      <a-tag color="cyan" class="value-tag-lg">{{ formatPirType(taskParams.pirType) }}</a-tag>
                    </div>
                  </div>
                  <div class="field-cell">
                    <div class="field-label">节点模式</div>
                    <div class="field-value">
                      <a-tag color="purple" class="value-tag-lg">{{ taskParams.nodeMode || 'RAY' }}</a-tag>
                    </div>
                  </div>
                </div>
              </div>
            </div>

            <!-- 参与方配置卡片 -->
            <div class="detail-section-card">
              <div class="detail-section-header">
                <span class="detail-section-title">参与方配置</span>
              </div>
              <div class="detail-section-body">
                <div class="party-grid">
                  <!-- 服务端 -->
                  <div class="party-card-new party-card-server-new">
                    <div class="party-card-header">
                      <span class="party-card-icon">S</span>
                      <span class="party-card-name">服务端</span>
                      <span class="party-card-role">数据提供方</span>
                    </div>
                    <div class="party-card-body">
                      <div class="field-cell">
                        <div class="field-label">节点</div>
                        <div class="field-value">
                          <span class="value-text">{{ formatNodeName(taskParams.serverNodeId) }}</span>
                        </div>
                      </div>
                      <div class="field-cell">
                        <div class="field-label">数据路径</div>
                        <div class="field-value">
                          <code class="code-pill">{{ taskParams.inputPath || '-' }}</code>
                        </div>
                      </div>
                      <div class="field-cell">
                        <div class="field-label">键列</div>
                        <div class="field-value">
                          <code class="code-pill">{{ taskParams.keyColumn || '-' }}</code>
                        </div>
                      </div>
                      <div v-if="taskParams.labelColumns" class="field-cell">
                        <div class="field-label">返回列</div>
                        <div class="field-value">
                          <a-tag v-for="col in (taskParams.labelColumns || '').split(',').filter(s => s.trim())" :key="col" color="cyan" class="value-tag">
                            {{ col.trim() }}
                          </a-tag>
                        </div>
                      </div>
                    </div>
                  </div>
                  <!-- 客户端 -->
                  <div class="party-card-new party-card-client-new">
                    <div class="party-card-header">
                      <span class="party-card-icon">C</span>
                      <span class="party-card-name">客户端</span>
                      <span class="party-card-role">查询方</span>
                    </div>
                    <div class="party-card-body">
                      <div class="field-cell">
                        <div class="field-label">节点</div>
                        <div class="field-value">
                          <span class="value-text">{{ formatNodeName(taskParams.clientNodeId) }}</span>
                        </div>
                      </div>
                      <div class="field-cell">
                        <div class="field-label">查询值</div>
                        <div class="field-value">
                          <code class="code-pill code-pill-highlight">{{ taskParams.queryValue || '-' }}</code>
                        </div>
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </template>

          <!-- 底部系统字段 -->
          <div class="detail-system-meta">
            <span v-if="currentTask.taskCode"><span class="meta-label">编号</span><code>{{ currentTask.taskCode }}</code></span>
            <span v-if="currentTask.creator"><span class="meta-label">创建人</span>{{ currentTask.creator }}</span>
            <span v-if="currentTask.updateTime"><span class="meta-label">更新</span>{{ currentTask.updateTime }}</span>
          </div>
        </a-tab-pane>

        <!-- 执行脚本页签（按任务类型动态命名） -->
        <a-tab-pane key="code" :tab="getCodeTabName(currentTask.type)">
          <a-spin v-if="loadingCode" tip="加载代码中..." />
          <template v-else>
            <a-empty v-if="!taskCode" description="暂无生成的代码，任务执行后生成" />
            <div v-else>
              <a-space style="margin-bottom: 12px">
                <a-tag color="processing">{{ getCodeTabName(currentTask.type) }} · {{ taskCode.split('\n').length }} 行 · {{ taskCode.length }} 字符</a-tag>
                <a-button type="primary" @click="handleCopyCode">
                  <template #icon><CopyOutlined /></template>
                  复制代码
                </a-button>
                <a-button @click="handleDownloadCode">
                  <template #icon><DownloadOutlined /></template>
                  下载脚本
                </a-button>
              </a-space>
              <a-typography-text code style="display: block; max-height: 500px; overflow-y: auto; white-space: pre-wrap; word-break: break-all;">
                {{ taskCode }}
              </a-typography-text>
            </div>
          </template>
        </a-tab-pane>

        <!-- 执行日志页签：阶段时间线 -->
        <a-tab-pane key="logs" tab="执行日志" force-render>
          <!-- 摘要条 -->
          <div class="logs-summary-bar">
            <a-tag :color="getTaskStatusColor(currentTask.status)">
              {{ getTaskStatusText(currentTask.status) }}
            </a-tag>
            <span v-if="isRunning" class="logs-summary-text">
              <a-spin size="small" /> 任务执行中…
            </span>
            <span v-else-if="isDone" class="logs-summary-text">
              共 {{ executionStages.length }} 个阶段，已完成 {{ completedStageCount }} 个
            </span>
          </div>

          <!-- 阶段时间线 -->
          <a-timeline class="exec-stages-timeline">
            <a-timeline-item
              v-for="stage in executionStages"
              :key="stage.key"
              :color="stage.color"
            >
              <template #dot>
                <span class="stage-dot" :class="`stage-dot-${stage.state}`">
                  {{ stage.icon }}
                </span>
              </template>
              <div class="stage-row">
                <div class="stage-title">
                  <span class="stage-name">{{ stage.title }}</span>
                  <a-tag v-if="stage.tag" :color="stage.tagColor" class="stage-tag">{{ stage.tag }}</a-tag>
                </div>
                <div class="stage-detail">
                  <template v-if="stage.details && stage.details.length > 0">
                    <div v-for="d in stage.details" :key="d.label" class="stage-detail-item">
                      <span class="stage-detail-label">{{ d.label }}</span>
                      <span class="stage-detail-value">
                        <code v-if="d.code">{{ d.value }}</code>
                        <span v-else>{{ d.value }}</span>
                      </span>
                    </div>
                  </template>
                  <span v-else-if="!stage.completed" class="stage-empty">等待中</span>
                </div>
                <!-- 阶段日志条目 -->
                <div v-if="stage.logEntries && stage.logEntries.length > 0" class="stage-logs">
                  <div class="stage-logs-title">
                    <span class="logs-icon">▸</span>执行日志（{{ stage.logEntries.length }} 条）
                  </div>
                  <div class="stage-logs-list">
                    <div v-for="(entry, idx) in stage.logEntries" :key="idx" class="stage-log-entry" :class="`stage-log-${entry.level}`">
                      <span class="stage-log-ts">{{ entry.ts }}</span>
                      <span class="stage-log-msg">{{ entry.msg }}</span>
                    </div>
                  </div>
                </div>
              </div>
            </a-timeline-item>
          </a-timeline>

          <!-- 原始日志折叠区 -->
          <a-collapse v-if="taskLogs" :bordered="false" ghost style="margin-top: 12px">
            <a-collapse-panel key="raw" header="查看原始日志">
              <pre class="raw-log-pre">{{ taskLogs }}</pre>
            </a-collapse-panel>
          </a-collapse>
        </a-tab-pane>

      </a-tabs>
    </a-modal>

    <!-- 查看结果弹窗：只显示执行结果内容 -->
    <a-modal
      v-model:open="resultVisible"
      :footer="null"
      width="700px"
      :destroy-on-close="true"
      class="result-view-modal"
    >
      <template #title>
        <span class="detail-title-name">执行结果</span>
      </template>
      <template v-if="parsedResult">
        <!-- PIR 结果 -->
        <template v-if="parsedResult.protocol && /PIR|APSI/i.test(parsedResult.protocol)">
          <div class="result-only-section">
            <pre class="result-only-content" v-if="parsedResult.output_content">{{ parsedResult.output_content }}</pre>
            <a-empty v-else description="暂无结果内容" />
          </div>
          <div class="result-only-actions" v-if="parsedResult.output_content">
            <a-button type="primary" @click="handleDownloadPirResult('client')">
              <template #icon><DownloadOutlined /></template>
              下载 CSV
            </a-button>
          </div>
        </template>

        <!-- PSI 求交结果 -->
        <template v-else-if="isPsiResult">
          <div class="result-only-section">
            <div class="result-only-count">
              <span class="count-label">交集数量</span>
              <a-tag color="success" class="count-value">{{ parsedResult.intersection_count }}</a-tag>
            </div>
          </div>
          <div class="result-only-actions">
            <a-button type="primary" @click="handleDownloadResult('alice')">下载 Alice 端</a-button>
            <a-button @click="handleDownloadResult('bob')">下载 Bob 端</a-button>
          </div>
        </template>

        <!-- FL / VFL 模型结果 -->
        <template v-else-if="isFlResult">
          <div class="result-only-section">
            <div class="result-only-count" v-if="parsedResult.party_alice">
              <span class="count-label">Alice 训练准确率</span>
              <a-tag color="blue">{{ parsedResult.party_alice?.trainAccuracy ?? '-' }}</a-tag>
            </div>
            <div class="result-only-count" v-if="parsedResult.party_bob">
              <span class="count-label">Bob 训练准确率</span>
              <a-tag color="blue">{{ parsedResult.party_bob?.trainAccuracy ?? '-' }}</a-tag>
            </div>
          </div>
          <div class="result-only-actions">
            <a-button type="primary" @click="handleDownloadModel('alice')">下载 Alice 模型</a-button>
            <a-button @click="handleDownloadModel('bob')">下载 Bob 模型</a-button>
          </div>
        </template>

        <!-- 其它未知结构 -->
        <template v-else>
          <div class="result-only-section">
            <pre class="result-only-content">{{ JSON.stringify(parsedResult, null, 2) }}</pre>
          </div>
        </template>
      </template>
      <a-empty v-else description="暂无执行结果" />
    </a-modal>
  </div>
</template>

<script setup>
import { ref, onMounted, watch, computed } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { message } from 'ant-design-vue'
import { CopyOutlined, DownloadOutlined } from '@ant-design/icons-vue'
import axios from 'axios'

const router = useRouter()
const route = useRoute()

// 任务列表相关
const tasksLoading = ref(false)
const tasks = ref([])
const searchKey = ref('')
const filterStatus = ref(null)
const filterType = ref(null)
const taskDetailVisible = ref(false)
const currentTask = ref(null)
const currentTaskResult = ref('')
const executingTaskId = ref(null)
const detailActiveTab = ref('basic')
const resultVisible = ref(false)
const taskParams = ref({})
const taskCode = ref('')
const taskLogs = ref('')
const loadingCode = ref(false)
const loadingLogs = ref(false)
const selectedRowKeys = ref([])

const taskPagination = ref({
  current: 1,
  pageSize: 10,
  total: 0
})

// 解析执行结果
const parsedResult = computed(() => {
  if (!currentTaskResult.value) return null
  try {
    // currentTaskResult 可能是 API 返回的 {taskId, result} 或直接的 result 字符串
    let data = currentTaskResult.value
    if (typeof data === 'string') {
      data = JSON.parse(data)
    }
    // 如果是 {taskId, result} 结构，需要取 result 字段
    if (data.result) {
      if (typeof data.result === 'string') {
        return JSON.parse(data.result)
      }
      return data.result
    }
    return data
  } catch {
    return null
  }
})

// 判断是否为 PSI 结果
const isPsiResult = computed(() => {
  return parsedResult.value && parsedResult.value.intersection_count !== undefined
})

// 判断是否为 FL/VFL 结果
const isFlResult = computed(() => {
  return parsedResult.value && (parsedResult.value.party_alice || parsedResult.value.party_bob)
})

// 格式化参数key为中文（覆盖 PSI / FL / VFL / PIR 全部用户输入字段）
const formatParamKey = (key) => {
  const keyMap = {
    // 通用
    'partyANodeId': '参与方1节点ID',
    'partyBNodeId': '参与方2节点ID',
    'partyADataPath': '参与方1数据路径',
    'partyBDataPath': '参与方2数据路径',
    'nodeMode': '节点模式',
    'computeType': '计算类型',
    'algorithm': '算法',
    'selfParty': '本方角色',
    'partyACrossSiloAddress': '参与方1跨域通信地址',
    'partyBCrossSiloAddress': '参与方2跨域通信地址',
    'partyASpuAddress': '参与方1SPU地址',
    'partyBSpuAddress': '参与方2SPU地址',
    // PSI
    'keyColumn': '关联键',
    'protocol': '协议',
    'resultType': '结果类型',
    'receiver': '接收方',
    // 横向联邦 (HFL)
    'labelColumn': '标签列',
    'featureColumns': '特征列',
    'modelType': '模型类型',
    'deliveryMode': '交付模式',
    'epochs': '训练轮数',
    'batchSize': '批大小',
    'learningRate': '学习率',
    'modelPath': '模型保存路径',
    // 纵向联邦 (VFL)
    'idColumn': '样本ID列',
    'labelOwner': '标签拥有方',
    'partyAFeatureColumns': '参与方1特征列',
    'partyBFeatureColumns': '参与方2特征列',
    // PIR
    'queryColumn': '查询列',
    'databasePath': '数据库路径',
    'queryValue': '查询值'
  }
  return keyMap[key] || key
}

// 参数分组规则：key 前缀匹配对应分组
const PARAM_GROUP_RULES = [
  { group: 'partyA', prefix: 'partyA' },
  { group: 'partyB', prefix: 'partyB' },
  { group: 'server', prefix: 'server' },
  { group: 'client', prefix: 'client' }
]
// 明确归入"基础参数"的 key
const BASIC_PARAM_KEYS = new Set([
  'computeType', 'algorithm', 'selfParty', 'nodeMode',
  'keyColumn', 'protocol', 'resultType', 'receiver',
  'labelColumn', 'featureColumns', 'modelType', 'deliveryMode',
  'epochs', 'batchSize', 'learningRate', 'modelPath',
  'idColumn', 'labelOwner',
  'queryColumn', 'databasePath', 'queryValue'
])

// 按分组获取参数项
const getParamGroup = (group) => {
  if (!taskParams.value) return []
  const items = []
  for (const [key, value] of Object.entries(taskParams.value)) {
    let matchedGroup = null
    // 优先按前缀匹配
    for (const rule of PARAM_GROUP_RULES) {
      if (key === rule.prefix || key.startsWith(rule.prefix)) {
        matchedGroup = rule.group
        break
      }
    }
    // 未匹配前缀的，检查是否在基础参数白名单
    if (!matchedGroup) {
      if (BASIC_PARAM_KEYS.has(key)) {
        matchedGroup = 'basic'
      } else {
        continue // 跳过无法识别的字段
      }
    }
    if (matchedGroup === group) {
      items.push({ key, label: formatParamKey(key), value })
    }
  }
  return items
}

// 判断 value 是否像代码/路径（用 <code> 标签）
const isCodeLike = (value) => {
  if (!value || typeof value !== 'string') return false
  // 文件路径、节点 ID 等
  return /^[\/]?[a-zA-Z0-9_\-\/\.]+$/.test(value) && (value.includes('/') || value.includes('-'))
}

// 根据任务类型返回脚本 Tab 名
const getCodeTabName = (type) => {
  const names = {
    1: 'PSI脚本',
    2: 'MPC脚本',
    3: '横向联邦脚本',
    4: '自定义代码',
    5: '纵向联邦脚本',
    6: '复合任务脚本',
    7: '组件DAG脚本',
    8: 'PIR脚本'
  }
  return names[type] || '执行脚本'
}

// 复制代码
const handleCopyCode = async () => {
  try {
    await navigator.clipboard.writeText(taskCode.value)
    message.success('代码已复制到剪贴板')
  } catch {
    message.error('复制失败')
  }
}

// 下载脚本（按任务类型生成对应文件名）
const handleDownloadCode = () => {
  if (!taskCode.value || !currentTask.value) return
  const typeMap = {
    1: 'psi', 2: 'mpc', 3: 'hfl', 4: 'custom',
    5: 'vfl', 6: 'compound', 7: 'dag', 8: 'pir'
  }
  const prefix = typeMap[currentTask.value.type] || 'task'
  const filename = `${prefix}_${currentTask.value.taskId || 'script'}.py`
  const blob = new Blob([taskCode.value], { type: 'text/x-python;charset=utf-8' })
  const url = window.URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  window.URL.revokeObjectURL(url)
  message.success(`已下载: ${filename}`)
}

// 复制日志
const handleCopyLogs = async () => {
  try {
    await navigator.clipboard.writeText(taskLogs.value)
    message.success('日志已复制到剪贴板')
  } catch {
    message.error('复制失败')
  }
}

// 从创建页返回时刷新列表
watch(() => route.query.refresh, (val) => {
  if (val === '1') {
    loadTasks()
  }
})

// ===== 详情页辅助函数 =====
// 节点列表（用于在详情页把节点ID解析为"节点名 (模式)"，与新增页面保持一致）
const detailOnlineNodes = ref([])

// 加载节点列表（详情页专用；不影响新增/编辑页）
const loadDetailOnlineNodes = async () => {
  try {
    const res = await axios.get('/api/dos/privacy/node/list', {
      params: { page: 1, size: 100 }
    })
    if (res.data.code === 200) {
      detailOnlineNodes.value = res.data.data?.list || []
    }
  } catch (error) {
    console.error('详情页：加载节点列表失败:', error)
  }
}

// 把节点ID 解析为展示文本："Ray节点1 (RAY)"；找不到则原样返回
const formatNodeName = (nodeId) => {
  if (!nodeId) return '-'
  const node = detailOnlineNodes.value.find(n => n.nodeId === nodeId)
  if (node) {
    return `${node.nodeName || nodeId} (${node.nodeMode || '-'})`
  }
  return nodeId
}

// 特征列支持字符串/数组两种格式，统一拆为数组用于 a-tag 展示
const splitFeatures = (value) => {
  if (!value) return []
  if (Array.isArray(value)) {
    return value.filter(v => v != null && String(v).length > 0).map(v => String(v))
  }
  return String(value).split(',').map(s => s.trim()).filter(s => s.length > 0)
}

// 横向联邦模型类型 → 中文
const formatFlModel = (model) => {
  const map = { LR: '逻辑回归 (LR)', NN: '神经网络 (NN)', XGB: '梯度提升 (XGB)' }
  return map[model] || model
}

// PIR 协议 → 中文
const formatPirType = (pirType) => {
  const map = {
    KEYWORD_PIR_LABELED_PSI: 'Keyword PIR（SecretFlow Python API）',
    SealPIR: 'SealPIR（Label PIR C++）',
    APSI: 'APSI（Keyword PIR C++）'
  }
  return map[pirType] || pirType
}

// ===== 执行日志阶段化 =====
// 解析 executionLog 中的 PSI/HFL/VFL 运行态（JSON），取 clusterId 与 jobId
const runningState = computed(() => {
  if (!currentTask.value?.executionLog) return null
  const raw = currentTask.value.executionLog
  // PSI 格式：__PSI_RUNNING__={...}
  const idx = raw.indexOf('=')
  if (idx < 0) return null
  try {
    return JSON.parse(raw.substring(idx + 1))
  } catch {
    return null
  }
})

const computedResultMap = computed(() => {
  if (!currentTaskResult.value) return null
  try {
    let data = currentTaskResult.value
    if (typeof data === 'string') {
      data = JSON.parse(data)
    }
    if (data.result) {
      return typeof data.result === 'string' ? JSON.parse(data.result) : data.result
    }
    return data
  } catch {
    return null
  }
})

// 解析服务端存的阶段日志数组：[{"ts":"...","stage":"cluster","level":"info","msg":"..."}]
const stageLogEntries = computed(() => {
  const raw = currentTask.value?.stageLogs
  if (!raw) return []
  try {
    const data = typeof raw === 'string' ? JSON.parse(raw) : raw
    return Array.isArray(data) ? data : []
  } catch {
    return []
  }
})

// 按 stage 名分组：[stageKey -> [msg, msg, ...]]
const stageLogByStage = computed(() => {
  const map = {}
  for (const entry of stageLogEntries.value) {
    const stage = entry.stage || 'other'
    if (!map[stage]) map[stage] = []
    map[stage].push(entry)
  }
  return map
})

const completedStageCount = computed(() =>
  executionStages.value.filter(s => s.state === 'success').length
)

// 把阶段日志条目渲染为"日志条目"
const renderStageLogEntries = (stageKey) => {
  const entries = stageLogByStage.value[stageKey] || []
  if (entries.length === 0) return null
  return entries.map(e => ({
    ts: e.ts ? String(e.ts).substring(11, 19) : '',
    level: e.level || 'info',
    msg: e.msg || ''
  }))
}

const executionStages = computed(() => {
  const task = currentTask.value
  if (!task) return []

  const status = task.status
  const params = taskParams.value || {}
  const rs = runningState.value
  const result = computedResultMap.value
  const isDone = status === 4
  const isFailed = status === 5
  const isCanceled = status === 6
  const isRunning = status === 3
  const isPending = status === 2

  // 状态辅助
  const stateOf = (started, done = isDone, failed = isFailed) => {
    if (failed && !done) return 'error'
    if (done) return 'success'
    if (started || isRunning) return 'processing'
    return 'wait'
  }
  const stage = (key, title, icon, done, options = {}) => {
    const state = stateOf(options.started, done, options.failed)
    return {
      key,
      title,
      icon,
      state,
      completed: state === 'success',
      color: state === 'success' ? '#52c41a' : state === 'error' ? '#ff4d4f' : state === 'processing' ? '#1677ff' : '#d9d9d9',
      details: options.details || [],
      tag: options.tag,
      tagColor: options.tagColor,
      logEntries: renderStageLogEntries(key) || []
    }
  }

  const stages = []

  // 阶段1：任务创建
  stages.push(stage('create', '任务创建', '1', true, {
    details: [
      { label: '任务编号', value: task.taskCode || '-', code: true },
      { label: '创建时间', value: task.createTime || '-' }
    ]
  }))

  // 阶段2：参数准备
  const protocolLabel = params.protocol
    ? (params.protocol + ' / ' + (params.protocol === 'ECPSI' ? 'ECDH' : params.protocol))
    : (task.type === 8 ? formatPirType(params.pirType) : '-')
  stages.push(stage('params', '参数配置', '2', status >= 2, {
    started: status >= 1,
    details: [
      { label: '任务类型', value: getTaskTypeText(task.type) },
      { label: '协议', value: protocolLabel || '-', code: true }
    ]
  }))

  // 阶段3：节点就绪
  let nodeList = (task.participants || '').split(',').filter(s => s.trim())
  // PIR 任务的节点信息在 params 里
  if (nodeList.length === 0 && task.type === 8) {
    if (params.serverNodeId) nodeList.push(params.serverNodeId)
    if (params.clientNodeId) nodeList.push(params.clientNodeId)
  }
  stages.push(stage('nodes', '节点就绪', '3', status >= 3, {
    started: status >= 2,
    details: [
      { label: '参与节点', value: nodeList.length > 0 ? nodeList.join(' / ') : '-' },
      { label: '节点模式', value: params.nodeMode || task.nodeMode || 'RAY' }
    ]
  }))

  // PIR 任务使用 apsi 阶段映射
  if (task.type === 8) {
    const apsiEntries = stageLogByStage.value['apsi'] || []
    const apsiDone = isDone || isFailed

    // 阶段4：预处理
    stages.push(stage('cluster', '数据预处理', '4', apsiDone, {
      started: status >= 3,
      failed: isFailed,
      logEntries: apsiEntries.filter(e => e.msg?.includes('Step1') || e.msg?.includes('预处理')).map(e => ({
        ts: e.ts ? String(e.ts).substring(11, 19) : '',
        level: e.level || 'info',
        msg: e.msg || ''
      }))
    }))

    // 阶段5：Sender Setup
    stages.push(stage('code', '服务端构建', '5', apsiDone, {
      started: status >= 3,
      failed: isFailed,
      logEntries: apsiEntries.filter(e => e.msg?.includes('Step2') || e.msg?.includes('sender_setup')).map(e => ({
        ts: e.ts ? String(e.ts).substring(11, 19) : '',
        level: e.level || 'info',
        msg: e.msg || ''
      }))
    }))

    // 阶段6：查询提交
    stages.push(stage('submit', '查询提交', '6', apsiDone, {
      started: status >= 3,
      failed: isFailed,
      tag: 'sender_online',
      tagColor: 'blue',
      logEntries: apsiEntries.filter(e => e.msg?.includes('Step3') || e.msg?.includes('sender_online') || e.msg?.includes('receiver')).map(e => ({
        ts: e.ts ? String(e.ts).substring(11, 19) : '',
        level: e.level || 'info',
        msg: e.msg || ''
      }))
    }))

    // 阶段7：结果读取
    stages.push(stage('execute', '结果读取', '7', isDone, {
      started: status >= 3,
      failed: isFailed,
      tag: 'PIR',
      tagColor: 'green',
      logEntries: apsiEntries.filter(e => e.msg?.includes('Step4') || e.msg?.includes('读取') || e.msg?.includes('output')).map(e => ({
        ts: e.ts ? String(e.ts).substring(11, 19) : '',
        level: e.level || 'info',
        msg: e.msg || ''
      }))
    }))

    // 阶段8：结果下载（PIR 结果直接展示）
    stages.push(stage('download', '结果下载', '8', isDone, {
      started: status >= 3,
      details: result?.output_content ? [
        { label: '输出文件', value: result.output_file || '-', code: true }
      ] : []
    }))

    return stages
  }

  // 阶段4：Ray 集群创建（非 PIR 任务）
  const clusterId = rs?.clusterId
  stages.push(stage('cluster', 'Ray 集群创建', '4', isDone || isFailed, {
    started: status >= 3,
    failed: isFailed,
    tag: clusterId ? 'cluster' : undefined,
    tagColor: 'cyan',
    details: clusterId ? [
      { label: 'Cluster ID', value: clusterId, code: true }
    ] : (isRunning ? [{ label: '状态', value: '正在创建 Ray 集群…' }] : [])
  }))

  // 阶段5：脚本生成（FL/VFL 有此阶段日志，PSI 无此阶段）
  const codeStageEntries = renderStageLogEntries('code')
  const hasCodeLogs = codeStageEntries && codeStageEntries.length > 0
  stages.push(stage('code', '脚本生成', '5', isDone || isFailed || hasCodeLogs, {
    started: status >= 3,
    details: hasCodeLogs ? [] : (isRunning ? [{ label: '状态', value: '正在生成脚本…' }] : [])
  }))

  // 阶段6：任务提交（jobId 从 result.jobs 获取，兼容 PSI/FL/VFL）
  const aliceJob = rs?.alice?.jobId || result?.jobs?.alice?.job_id
  const bobJob = rs?.bob?.jobId || result?.jobs?.bob?.job_id
  const jobDetails = []
  if (aliceJob) jobDetails.push({ label: 'Alice Job', value: aliceJob, code: true })
  if (bobJob) jobDetails.push({ label: 'Bob Job', value: bobJob, code: true })
  if (!jobDetails.length && isRunning) jobDetails.push({ label: '状态', value: '正在向参与节点提交作业…' })
  stages.push(stage('submit', '任务提交', '6', isDone || isFailed, {
    started: status >= 3,
    failed: isFailed,
    tag: (aliceJob || bobJob) ? 'jobs' : undefined,
    tagColor: 'blue',
    details: jobDetails
  }))

  // 阶段7：执行完成
  let execDetail = []
  let execTag = undefined
  let execTagColor = undefined
  if (isDone) {
    if (result?.intersection_count !== undefined) {
      execDetail.push({ label: '交集数量', value: result.intersection_count })
      execTag = 'PSI'
      execTagColor = 'cyan'
    } else if (result?.party_alice || result?.party_bob) {
      const acc = result.party_alice?.trainAccuracy
      if (acc !== undefined) {
        execDetail.push({ label: '训练准确率', value: typeof acc === 'number' ? acc.toFixed(4) : acc })
      }
      execTag = 'FL'
      execTagColor = 'blue'
    } else {
      execTag = 'DONE'
      execTagColor = 'green'
    }
  } else if (isRunning) {
    execDetail.push({ label: '状态', value: '执行中…' })
  } else if (isFailed) {
    execDetail.push({ label: '状态', value: '执行失败' })
  } else if (isCanceled) {
    execDetail.push({ label: '状态', value: '已取消' })
  }
  stages.push(stage('execute', '执行完成', '6', isDone, {
    started: status >= 3,
    failed: isFailed,
    tag: execTag,
    tagColor: execTagColor,
    details: execDetail
  }))

  // 阶段8：结果下载
  let downloadDetail = []
  if (isDone) {
    if (result?.output_path) {
      const paths = Object.entries(result.output_path)
        .filter(([_, v]) => v && v !== 'null')
        .map(([k, _]) => k)
      if (paths.length > 0) {
        downloadDetail.push({ label: '结果文件', value: paths.join(' / ') })
        downloadDetail.push({ label: '状态', value: '已下载' })
      } else {
        downloadDetail.push({ label: '状态', value: '无可下载结果' })
      }
    } else if (params.modelPath) {
      downloadDetail.push({ label: '模型路径', value: params.modelPath, code: true })
    } else {
      downloadDetail.push({ label: '状态', value: '已归档' })
    }
  } else if (isRunning) {
    downloadDetail.push({ label: '状态', value: '等待执行完成后下载' })
  }
  stages.push(stage('download', '结果下载', '8', isDone, {
    started: status >= 3,
    failed: isFailed,
    details: downloadDetail
  }))

  return stages
})

const taskColumns = [
  { title: '任务名称', dataIndex: 'name', key: 'name', ellipsis: true },
  { title: '任务类型', key: 'type', width: 120 },
  { title: '状态', key: 'status', width: 90 },
  { title: '创建时间', dataIndex: 'createTime', key: 'createTime', width: 180 },
  { title: '更新时间', dataIndex: 'updateTime', key: 'updateTime', width: 180 },
  { title: '创建人', dataIndex: 'creator', key: 'creator', width: 100 },
  { title: '操作', key: 'action', width: 300, fixed: 'right' }
]

const getTaskStatusColor = (status) => {
  const colors = { 1: 'blue', 2: 'orange', 3: 'processing', 4: 'green', 5: 'red', 6: 'gray' }
  return colors[status] || 'default'
}

const getTaskStatusText = (status) => {
  const texts = { 1: '待执行', 2: '等待中', 3: '运行中', 4: '已完成', 5: '失败', 6: '已取消' }
  return texts[status] || '未知'
}

const getTaskTypeText = (type) => {
  const texts = { 1: '隐私求交', 2: '多方安全计算', 3: '横向联邦', 4: '自定义代码', 5: '纵向联邦', 6: '复合任务', 7: '组件DAG', 8: '隐匿查询' }
  return texts[type] || '未知'
}

const handleCreate = () => {
  router.push('/privacy/create')
}

const handleEditTask = (record) => {
  router.push(`/privacy/edit/${record.taskId}`)
}

const handleSearchTask = () => {
  taskPagination.value.current = 1
  loadTasks()
}

const handleFilterChange = () => {
  taskPagination.value.current = 1
  loadTasks()
}

const handleTableChange = (pagination) => {
  taskPagination.value.current = pagination.current
  taskPagination.value.pageSize = pagination.pageSize
  loadTasks()
}

const handleRefreshTasks = () => {
  loadTasks()
}

const loadTasks = async () => {
  tasksLoading.value = true
  try {
    const response = await axios.get('/api/dos/privacy/task/list', {
      params: {
        page: taskPagination.value.current,
        size: taskPagination.value.pageSize,
        status: filterStatus.value,
        type: filterType.value,
        keyword: searchKey.value || null
      }
    })
    if (response.data.code === 200) {
      tasks.value = response.data.data?.list || []
      taskPagination.value.total = response.data.data?.pagination?.total || 0
    } else {
      message.error('加载任务列表失败: ' + (response.data.msg || '未知错误'))
    }
  } catch (error) {
    message.error('加载任务列表失败: ' + (error.message || '未知错误'))
  } finally {
    tasksLoading.value = false
  }
}

const handleTaskDetail = async (record) => {
  currentTask.value = record
  currentTaskResult.value = ''
  taskParams.value = {}
  taskCode.value = ''
  taskLogs.value = ''
  detailActiveTab.value = 'basic'

  // 加载节点列表（用于在详情页解析节点 ID 为"节点名 (模式)"）
  loadDetailOnlineNodes()

  // 如果有parameters参数，解析显示
  if (record.parameters) {
    try {
      if (typeof record.parameters === 'string') {
        taskParams.value = JSON.parse(record.parameters)
      } else {
        taskParams.value = record.parameters
      }
    } catch {}
  }

  // 如果列表已返回code，直接显示
  if (record.code) {
    taskCode.value = record.code
  }

  taskDetailVisible.value = true
}

const handleExecuteTask = async (record) => {
  executingTaskId.value = record.taskId
  try {
    // 执行任务
    await axios.post(`/api/dos/privacy/task/${record.taskId}/execute`)
    message.loading({ content: '任务执行中...', key: 'execute' })

    // 轮询状态变化
    let status = 2 // PENDING
    let maxRetries = 60 // 最多等待60次（约60秒）
    while ([2, 3].includes(status) && maxRetries > 0) {
      await new Promise(resolve => setTimeout(resolve, 1000))
      const resp = await axios.get(`/api/dos/privacy/task/${record.taskId}/status`)
      status = resp.data.data.status
      maxRetries--

      // 更新消息显示当前状态
      if (status === 2) {
        message.loading({ content: '等待调度中...', key: 'execute' })
      } else if (status === 3) {
        message.loading({ content: '运行中...', key: 'execute' })
      }
    }

    // 重新加载任务列表
    await loadTasks()

    // 根据最终状态显示结果
    const updatedTask = tasks.value.find(t => t.taskId === record.taskId)
    if (updatedTask) {
      currentTask.value = updatedTask
      if (status === 4) {
        // 执行成功，获取结果
        const resultResp = await axios.get(`/api/dos/privacy/task/${record.taskId}/result`)
        currentTaskResult.value = resultResp.data.data
        detailActiveTab.value = 'result'
        taskDetailVisible.value = true
        message.success({ content: '任务执行成功', key: 'execute' })
      } else if (status === 5) {
        message.error({ content: '任务执行失败', key: 'execute' })
      } else if (status === 6) {
        message.warning({ content: '任务已取消', key: 'execute' })
      }
    }
  } catch (error) {
    message.error({ content: '执行失败: ' + (error.message || '未知错误'), key: 'execute' })
  } finally {
    executingTaskId.value = null
  }
}

const handleQueryTaskStatus = async (record) => {
  try {
    const response = await axios.get(`/api/dos/privacy/task/${record.taskId}/status`)
    const status = response.data.data.status
    message.info('当前状态: ' + getTaskStatusText(status))
    await loadTasks()
  } catch (error) {
    message.error('查询失败: ' + (error.message || '未知错误'))
  }
}

const handleCancelTask = async (record) => {
  try {
    await axios.post(`/api/dos/privacy/task/${record.taskId}/cancel`)
    message.success('任务已取消')
    loadTasks()
  } catch (error) {
    message.error('取消失败: ' + (error.message || '未知错误'))
  }
}

const handleGetTaskResult = async (record) => {
  try {
    // 先获取任务详情，确保 currentTask 是最新数据
    const detailResp = await axios.get(`/api/dos/privacy/task/${record.taskId}/detail`)
    if (detailResp.data.code === 200 && detailResp.data.data) {
      const detail = detailResp.data.data
      currentTask.value = detail
      // 解析 parameters
      if (detail.parameters) {
        try {
          taskParams.value = typeof detail.parameters === 'string'
            ? JSON.parse(detail.parameters)
            : detail.parameters
        } catch {}
      }
      // 解析 code
      if (detail.code) {
        taskCode.value = detail.code
      }
      // 解析 stageLogs（用于执行日志时间线）
      if (detail.stageLogs) {
        try {
          currentTask.value = { ...currentTask.value, stageLogs: typeof detail.stageLogs === 'string' ? JSON.parse(detail.stageLogs) : detail.stageLogs }
        } catch {}
      }
      // 解析 executionLog（用于原始日志）
      if (detail.executionLog) {
        taskLogs.value = detail.executionLog
      }
    }

    // 获取执行结果
    const response = await axios.get(`/api/dos/privacy/task/${record.taskId}/result`)
    currentTaskResult.value = response.data.data

    resultVisible.value = true
  } catch (error) {
    message.error('获取结果失败: ' + (error.message || '未知错误'))
  }
}

// 下载PSI结果文件
const handleDownloadResult = async (party) => {
  if (!currentTask.value) return
  try {
    const response = await axios.get(`/api/dos/privacy/psi/${currentTask.value.taskId}/result`, {
      params: { party },
      responseType: 'blob'
    })
    const blob = new Blob([response.data], { type: 'text/csv' })
    const url = window.URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `psi_result_${currentTask.value.taskId}_${party}.csv`
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
    window.URL.revokeObjectURL(url)
    message.success('下载成功')
  } catch (error) {
    message.error('下载失败: ' + (error.message || '未知错误'))
  }
}

// 下载PIR结果文件（client 端 receiver 输出 CSV）
const handleDownloadPirResult = async (party = 'client') => {
  if (!currentTask.value) return
  try {
    const response = await axios.get(`/api/dos/privacy/pir/${currentTask.value.taskId}/result`, {
      params: { party },
      responseType: 'blob'
    })
    const blob = new Blob([response.data], { type: 'text/csv' })
    const url = window.URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `pir_result_${currentTask.value.taskId}_${party}.csv`
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
    window.URL.revokeObjectURL(url)
    message.success('下载成功')
  } catch (error) {
    message.error('下载失败: ' + (error.message || '未知错误'))
  }
}

// 下载FL/VFL模型文件
const handleDownloadModel = async (party) => {
  if (!currentTask.value) return
  try {
    const response = await axios.get(`/api/dos/privacy/model/${currentTask.value.taskId}/download`, {
      params: { party },
      responseType: 'blob'
    })
    const blob = new Blob([response.data], { type: 'application/octet-stream' })
    const url = window.URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `model_${currentTask.value.taskId}_${party}.pkl`
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
    window.URL.revokeObjectURL(url)
    message.success('模型下载成功')
  } catch (error) {
    message.error('模型下载失败: ' + (error.message || '未知错误'))
  }
}

// 监听页签变化，加载对应数据
watch(detailActiveTab, async (newTab) => {
  if (!currentTask.value) return

  if (newTab === 'code' && !taskCode.value) {
    // 加载生成代码
    loadingCode.value = true
    try {
      const resp = await axios.get(`/api/dos/privacy/task/${currentTask.value.taskId}/code`)
      taskCode.value = resp.data.data || ''
    } catch (error) {
      console.error('加载代码失败:', error)
      taskCode.value = ''
    } finally {
      loadingCode.value = false
    }
  } else if (newTab === 'logs' && [4, 5].includes(currentTask.value.status)) {
    // 加载执行日志（stageLogs 用于时间线，executionLog 用于原始日志）
    if (!taskLogs.value) {
      loadingLogs.value = true
      try {
        const resp = await axios.get(`/api/dos/privacy/task/${currentTask.value.taskId}/detail`)
        if (resp.data.data) {
          const detail = resp.data.data
          taskLogs.value = detail.executionLog || ''
          // 解析 stageLogs 到 currentTask（供时间线使用）
          if (detail.stageLogs) {
            try {
              const parsed = typeof detail.stageLogs === 'string' ? JSON.parse(detail.stageLogs) : detail.stageLogs
              currentTask.value = { ...currentTask.value, stageLogs: parsed }
            } catch {}
          }
        }
      } catch (error) {
        console.error('加载日志失败:', error)
        taskLogs.value = ''
      } finally {
        loadingLogs.value = false
      }
    }
  }
})

const handleDeleteTask = async (record) => {
  const isFailed = record.status === 5
  const tip = isFailed
    ? `确定要删除失败任务「${record.name || record.taskId}」吗？删除后不可恢复。`
    : `确定要删除已取消任务「${record.name || record.taskId}」吗？`
  if (!window.confirm(tip)) return
  try {
    await axios.delete(`/api/dos/privacy/task/${record.taskId}`)
    message.success('任务已删除')
    loadTasks()
  } catch (error) {
    message.error('删除失败: ' + (error.message || '未知错误'))
  }
}

const onSelectChange = (keys) => {
  selectedRowKeys.value = keys
}

const handleBatchDelete = async () => {
  if (selectedRowKeys.value.length === 0) {
    message.warning('请先选择要删除的任务')
    return
  }
  const count = selectedRowKeys.value.length
  if (!window.confirm(`确定要删除选中的 ${count} 个任务吗？删除后不可恢复。`)) return
  try {
    await axios.delete('/api/dos/privacy/task/batch', { data: selectedRowKeys.value })
    message.success(`批量删除成功，已删除 ${count} 个任务`)
    selectedRowKeys.value = []
    loadTasks()
  } catch (error) {
    message.error('批量删除失败: ' + (error.message || '未知错误'))
  }
}

// 初始化加载任务列表
onMounted(() => {
  loadTasks()
})
</script>

<style scoped>
/* 区域标题 */
.section-subtitle {
  font-size: 14px;
  font-weight: 600;
  color: #262626;
  margin: 0 0 12px 0;
  padding: 6px 12px;
  background: #f5f7fa;
  border-left: 3px solid #1890ff;
  border-radius: 3px;
}

/* 参与方卡片 */
.party-section {
  margin-bottom: 16px;
}
.party-row {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(0, 1fr));
  gap: 16px;
}
.party-card {
  height: 100%;
  border-radius: 6px;
  overflow: hidden;
}
.party-card :deep(.ant-card-head) {
  min-height: 44px;
  padding: 0 14px;
  border-bottom: 2px solid transparent;
}
.party-card :deep(.ant-card-head-title) {
  padding: 10px 0;
  font-size: 14px;
  font-weight: 600;
  display: flex;
  align-items: center;
  gap: 6px;
}
.party-icon {
  font-size: 16px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border-radius: 4px;
  color: white;
}
/* 参与方1：蓝色 */
.party-card-a :deep(.ant-card-head) {
  background: #e6f4ff;
  border-bottom-color: #91caff;
}
.party-card-a .party-icon {
  background: #1677ff;
}
/* 参与方2：紫色 */
.party-card-b :deep(.ant-card-head) {
  background: #f9f0ff;
  border-bottom-color: #d3adf7;
}
.party-card-b .party-icon {
  background: #722ed1;
}
/* 服务端：青色 */
.party-card-server :deep(.ant-card-head) {
  background: #e6fffb;
  border-bottom-color: #87e8de;
}
.party-card-server .party-icon {
  background: #13c2c2;
}
/* 客户端：橙色 */
.party-card-client :deep(.ant-card-head) {
  background: #fff7e6;
  border-bottom-color: #ffd591;
}
.party-card-client .party-icon {
  background: #fa8c16;
}
.party-card :deep(.ant-descriptions-item-label) {
  width: 80px;
  color: #595959;
  font-size: 12px;
}
.party-card :deep(.ant-descriptions-item-content) {
  font-size: 13px;
}
.participants-tags {
  color: #595959;
}

/* DAG 样式 */
.component-item {
  padding: 8px 12px;
  margin: 4px 0;
  border-radius: 4px;
  cursor: pointer;
  transition: background 0.2s;
}
.component-item:hover {
  background: #f0f0f0;
}
.canvas-card :deep(.ant-card-body) {
  padding: 12px;
}
.dag-canvas {
  width: 100%;
  height: 400px;
  position: relative;
  background: #fafafa;
  background-image: radial-gradient(circle, #ddd 1px, transparent 1px);
  background-size: 20px 20px;
  overflow: auto;
}
.canvas-empty {
  position: absolute;
  top: 50%;
  left: 50%;
  transform: translate(-50%, -50%);
  text-align: center;
  color: #999;
}
.nodes-container {
  position: relative;
  width: 100%;
  height: 100%;
  min-width: 600px;
  min-height: 400px;
}
.edges-svg {
  position: absolute;
  top: 0;
  left: 0;
  width: 100%;
  height: 100%;
  pointer-events: none;
}
.dag-node {
  position: absolute;
  width: 100px;
  min-height: 60px;
  background: white;
  border: 2px solid #d9d9d9;
  border-radius: 4px;
  cursor: move;
  user-select: none;
}
.dag-node:hover {
  box-shadow: 0 2px 8px rgba(0,0,0,0.15);
}
.dag-node.selected {
  border-color: #1890ff;
  box-shadow: 0 0 0 2px rgba(24,144,255,0.2);
}
.dag-node.category-data { border-left: 3px solid #1890ff; }
.dag-node.category-alignment { border-left: 3px solid #722ed1; }
.dag-node.category-filter { border-left: 3px solid #fa8c16; }
.dag-node.category-preprocessing { border-left: 3px solid #52c41a; }
.dag-node.category-model { border-left: 3px solid #f5222d; }
.dag-node.category-output { border-left: 3px solid #13c2c2; }
.node-header {
  display: flex;
  align-items: center;
  padding: 4px 8px;
  background: #fafafa;
  border-bottom: 1px solid #f0f0f0;
}
.node-label {
  flex: 1;
  font-size: 11px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.node-delete {
  font-size: 10px;
  color: #999;
  cursor: pointer;
}
.node-delete:hover {
  color: #f5222d;
}
.node-ports {
  display: flex;
  justify-content: space-between;
  padding: 4px 8px;
}
.port {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 10px;
  color: #666;
  cursor: crosshair;
}
.port-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #d9d9d9;
  border: 1px solid #999;
}
.port:hover .port-dot {
  background: #1890ff;
  border-color: #1890ff;
}
.canvas-toolbar {
  display: flex;
  justify-content: center;
  gap: 8px;
  margin-top: 12px;
}

/* ===== 详情弹窗 - 卡片式重设计（紧凑版） ===== */
.detail-title-name {
  font-size: 15px;
  font-weight: 700;
  color: #1f1f1f;
}

/* 顶部状态条 */
.detail-summary-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8px 14px;
  margin-bottom: 12px;
  background: #fafbfc;
  border-radius: 6px;
  border: 1px solid #f0f0f0;
}
.summary-tags {
  display: flex;
  align-items: center;
  gap: 6px;
}
.summary-tag-lg {
  font-size: 12px !important;
  padding: 2px 10px !important;
  line-height: 20px !important;
  border-radius: 3px !important;
  font-weight: 500 !important;
}
.summary-meta {
  font-size: 12px;
  color: #8c8c8c;
}

/* ===== 分区卡片 ===== */
.detail-section-card {
  background: #ffffff;
  border: 1px solid #e8e8e8;
  border-radius: 6px;
  margin-bottom: 10px;
  overflow: hidden;
}
.detail-section-header {
  padding: 8px 14px;
  background: #fafbfc;
  border-bottom: 1px solid #f0f0f0;
}
.detail-section-title {
  font-size: 13px;
  font-weight: 700;
  color: #1f1f1f;
  letter-spacing: 0.2px;
}
.detail-section-body {
  padding: 12px 16px;
}

/* ===== 字段网格 ===== */
.field-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 20px;
}
.field-cell {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.field-cell-wide {
  grid-column: 1 / -1;
}
.field-label {
  font-size: 11px;
  font-weight: 500;
  color: #8c8c8c;
  letter-spacing: 0.2px;
}
.field-value {
  font-size: 13px;
  color: #1f1f1f;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
  min-height: 22px;
}
.value-text {
  color: #262626;
  font-size: 13px;
}
.value-num {
  font-size: 14px;
  font-weight: 600;
  color: #1677ff;
  font-feature-settings: 'tnum';
}
.value-tag {
  margin: 0 !important;
  font-size: 11px !important;
  padding: 1px 6px !important;
  line-height: 18px !important;
  border-radius: 3px !important;
}
.value-tag-lg {
  font-size: 12px !important;
  padding: 2px 10px !important;
  line-height: 20px !important;
  border-radius: 3px !important;
  font-weight: 500 !important;
  margin: 0 !important;
}
.code-pill {
  display: inline-block;
  font-family: ui-monospace, 'SF Mono', Consolas, monospace;
  font-size: 12px;
  font-weight: 500;
  color: #1677ff;
  background: #f0f7ff;
  padding: 2px 8px;
  border-radius: 3px;
  border: 1px solid #d6e8ff;
  max-width: 100%;
  word-break: break-all;
}
.code-pill-highlight {
  background: #fff7e6;
  color: #d46b08;
  border-color: #ffd591;
}

/* ===== 参与方卡片 ===== */
.party-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.party-card-new {
  border-radius: 6px;
  border: 1px solid #e8e8e8;
  overflow: hidden;
  background: #ffffff;
  display: flex;
  flex-direction: column;
}
.party-card-a-new { border-top: 2px solid #1677ff; }
.party-card-b-new { border-top: 2px solid #722ed1; }
.party-card-server-new { border-top: 2px solid #13c2c2; }
.party-card-client-new { border-top: 2px solid #fa8c16; }

.party-card-header {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 12px;
  background: #fafbfc;
  border-bottom: 1px solid #f0f0f0;
}
.party-card-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  color: #ffffff;
  font-weight: 700;
  font-size: 12px;
}
.party-card-a-new .party-card-icon { background: #1677ff; }
.party-card-b-new .party-card-icon { background: #722ed1; }
.party-card-server-new .party-card-icon { background: #13c2c2; }
.party-card-client-new .party-card-icon { background: #fa8c16; }

.party-card-name {
  font-size: 13px;
  font-weight: 700;
  color: #1f1f1f;
}
.party-card-role {
  font-size: 11px;
  color: #8c8c8c;
  padding-left: 8px;
  border-left: 1px solid #e8e8e8;
  margin-left: 2px;
}
.party-card-body {
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

/* ===== 系统元信息 ===== */
.detail-system-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  font-size: 11px;
  color: #8c8c8c;
  padding: 6px 4px 0 4px;
  margin-top: 4px;
  border-top: 1px dashed #e8e8e8;
}
.detail-system-meta code {
  color: #595959;
  font-size: 11px;
  background: transparent;
  padding: 0;
  font-family: ui-monospace, 'SF Mono', Consolas, monospace;
}
.detail-system-meta .meta-label {
  color: #bfbfbf;
  margin-right: 4px;
}

/* 详情弹窗内去除 ant-descriptions 默认样式（如有遗留） */
.task-detail-modal :deep(.ant-descriptions) {
  border: none;
}

/* ===== 执行日志 Tab - 阶段时间线 ===== */
.logs-summary-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  margin-bottom: 16px;
  background: #fafbfc;
  border-radius: 6px;
  border: 1px solid #f0f0f0;
}
.logs-summary-bar .ant-tag {
  margin: 0;
}
.logs-summary-text {
  font-size: 12px;
  color: #595959;
}

/* 时间线全局紧凑 */
.exec-stages-timeline {
  padding-left: 6px;
}
.exec-stages-timeline :deep(.ant-timeline-item) {
  padding-bottom: 14px;
}
.exec-stages-timeline :deep(.ant-timeline-item-tail) {
  border-inline-start: 1.5px solid #e8e8e8;
  top: 6px;
  height: calc(100% - 14px);
}

/* 阶段圆点 */
.stage-dot {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  font-size: 12px;
  font-weight: 700;
  color: #ffffff;
  box-shadow: 0 0 0 3px #ffffff;
  position: relative;
  z-index: 1;
}
.stage-dot-success { background: #52c41a; }
.stage-dot-processing {
  background: #ffffff;
  border: 2px solid #1677ff;
  color: #1677ff;
  animation: stage-dot-pulse 1.4s ease-in-out infinite;
}
.stage-dot-error { background: #ff4d4f; }
.stage-dot-wait { background: #ffffff; border: 1.5px solid #d9d9d9; color: #8c8c8c; }
@keyframes stage-dot-pulse {
  0%, 100% { box-shadow: 0 0 0 3px #ffffff, 0 0 0 0 rgba(22, 119, 255, 0.5); }
  50% { box-shadow: 0 0 0 3px #ffffff, 0 0 0 6px rgba(22, 119, 255, 0); }
}

/* 阶段内容行 */
.stage-row {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-left: -4px;
}
.stage-title {
  display: flex;
  align-items: center;
  gap: 8px;
}
.stage-name {
  font-size: 13px;
  font-weight: 600;
  color: #1f1f1f;
}
.stage-tag {
  margin: 0 !important;
  font-size: 11px !important;
  padding: 0 6px !important;
  line-height: 18px !important;
  border-radius: 3px !important;
}
.stage-detail {
  display: flex;
  flex-direction: column;
  gap: 3px;
  margin-left: 2px;
}
.stage-detail-item {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
}
.stage-detail-label {
  color: #8c8c8c;
  min-width: 70px;
}
.stage-detail-value {
  color: #262626;
  word-break: break-all;
}
.stage-detail-value code {
  background: #f5f7fa;
  border: 1px solid #e6e8eb;
  padding: 1px 6px;
  border-radius: 3px;
  font-size: 11px;
  color: #1677ff;
  font-family: ui-monospace, 'SF Mono', Consolas, monospace;
}
.stage-empty {
  color: #bfbfbf;
  font-size: 12px;
  font-style: italic;
}

/* 原始日志折叠区 */
.raw-log-pre {
  margin: 0;
  padding: 12px;
  max-height: 360px;
  overflow-y: auto;
  background: #1e1e1e;
  color: #d4d4d4;
  border-radius: 4px;
  white-space: pre-wrap;
  word-break: break-all;
  font-size: 12px;
  font-family: ui-monospace, 'SF Mono', Consolas, monospace;
}

/* ===== 执行结果页签 ===== */
.result-section {
  margin-bottom: 16px;
  background: #fafbfc;
  border: 1px solid #e5e7eb;
  border-radius: 6px;
  padding: 14px 16px;
}
.result-section-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
}
.result-section-title {
  font-size: 13px;
  font-weight: 600;
  color: #1f1f1f;
}
.result-meta-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 8px 16px;
}
.result-meta-item {
  display: flex;
  flex-direction: column;
  gap: 3px;
  font-size: 12px;
}
.meta-key {
  color: #8c8c8c;
  font-size: 11px;
}
.meta-val {
  color: #1f1f1f;
  font-family: ui-monospace, 'SF Mono', Consolas, monospace;
  font-size: 12px;
  background: #f0f1f3;
  padding: 2px 6px;
  border-radius: 3px;
  word-break: break-all;
}
.meta-val-tag {
  font-weight: 600 !important;
  font-size: 14px !important;
}
.result-content-pre {
  margin: 0;
  padding: 12px;
  max-height: 320px;
  overflow-y: auto;
  background: #1e1e1e;
  color: #d4d4d4;
  border-radius: 4px;
  white-space: pre;
  word-break: break-all;
  font-size: 12px;
  font-family: ui-monospace, 'SF Mono', Consolas, monospace;
}
.result-message-pre {
  margin: 0;
  padding: 8px 12px;
  background: #fffbe6;
  border: 1px solid #ffe58f;
  border-radius: 4px;
  color: #874d00;
  font-size: 12px;
  white-space: pre-wrap;
}

/* ===== 阶段日志条目 ===== */
.stage-logs {
  margin-top: 8px;
  padding: 6px 8px;
  background: #fafafa;
  border: 1px solid #f0f0f0;
  border-radius: 4px;
}
.stage-logs-title {
  font-size: 11px;
  font-weight: 500;
  color: #8c8c8c;
  margin-bottom: 4px;
  letter-spacing: 0.2px;
}
.logs-icon {
  color: #1677ff;
  margin-right: 2px;
}
.stage-logs-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.stage-log-entry {
  display: flex;
  gap: 6px;
  font-size: 11px;
  line-height: 18px;
  padding: 2px 6px;
  background: #ffffff;
  border-radius: 3px;
  font-family: ui-monospace, 'SF Mono', Consolas, monospace;
}
.stage-log-entry.stage-log-error {
  background: #fff1f0;
  border-left: 2px solid #ff4d4f;
}
.stage-log-entry.stage-log-warn {
  background: #fffbe6;
  border-left: 2px solid #faad14;
}
.stage-log-entry.stage-log-info {
  border-left: 2px solid transparent;
}
.stage-log-ts {
  color: #8c8c8c;
  flex-shrink: 0;
  font-variant-numeric: tabular-nums;
}
.stage-log-msg {
  color: #262626;
  word-break: break-all;
}

/* ===== 执行日志简洁标签样式 ===== */
.logs-summary-bar-simple {
  display: flex;
  align-items: center;
  gap: 0;
  margin-bottom: 16px;
}
.exec-log-badge {
  font-size: 13px;
  font-weight: 500;
  padding: 2px 10px;
}
.exec-log-running {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: #8c8c8c;
  margin-left: 8px;
}

/* ===== 查看结果弹窗 ===== */
.result-only-section {
  margin-bottom: 16px;
}
.result-only-content {
  margin: 0;
  padding: 12px;
  max-height: 400px;
  overflow-y: auto;
  background: #1e1e1e;
  color: #d4d4d4;
  border-radius: 4px;
  white-space: pre;
  word-break: break-all;
  font-size: 12px;
  font-family: ui-monospace, 'SF Mono', Consolas, monospace;
}
.result-only-actions {
  margin-top: 12px;
  display: flex;
  gap: 8px;
}
.result-only-count {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
  font-size: 13px;
}
.count-label {
  color: #8c8c8c;
}
.count-value {
  font-size: 14px;
  font-weight: 600;
}
</style>
