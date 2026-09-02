<template>
  <div class="task-create-form">
    <a-card title="编辑隐私计算任务">
      <template #extra>
        <a-tag color="warning">仅"待执行"状态的任务可编辑</a-tag>
      </template>
      <a-spin v-if="loading" tip="加载任务数据中..." />
      <a-result v-else-if="loadError" status="error" :title="loadError" />
      <a-tabs v-else v-model:activeKey="createType" tab-position="left" style="min-height: 500px">
        <!-- 隐私求交 -->
        <a-tab-pane key="psi" tab="隐私求交">
          <a-form :model="psiForm" layout="horizontal">
            <a-divider orientation="left" plain>基础信息</a-divider>
            <a-row :gutter="16">
              <a-col :span="12">
                <a-form-item label="任务名称" required>
                  <a-input v-model:value="psiForm.taskName" placeholder="请输入任务名称" />
                </a-form-item>
              </a-col>
              <a-col :span="12">
                <a-form-item label="关联键列" required>
                  <a-input v-model:value="psiForm.keyColumn" placeholder="如: id, user_id" />
                </a-form-item>
              </a-col>
            </a-row>
            <a-divider orientation="left" plain><span style="font-size: 14px; font-weight: 600">👥 参与方配置</span></a-divider>
            <a-row :gutter="16">
              <a-col :span="12">
                <a-card size="small" class="party-card party-card-a">
                  <template #title>
                    <span class="party-card-title">
                      <span>参与方 1（数据提供方）</span>
                    </span>
                  </template>
                  <a-form-item label="节点" required>
                    <a-select v-model:value="psiForm.partyANodeId" placeholder="选择节点" show-search :filter-option="filterNodeOption" @change="handleNodeChange">
                      <a-select-option v-for="node in onlineNodes" :key="node.nodeId" :value="node.nodeId" :disabled="node.nodeId === psiForm.partyBNodeId">
                        {{ node.nodeName }} ({{ node.nodeMode }})
                      </a-select-option>
                    </a-select>
                  </a-form-item>
                  <a-form-item label="数据路径" required>
                    <a-input v-model:value="psiForm.partyADataPath" placeholder="/data/party_a.csv" />
                  </a-form-item>
                </a-card>
              </a-col>
              <a-col :span="12">
                <a-card size="small" class="party-card party-card-b">
                  <template #title>
                    <span class="party-card-title">
                      <span>参与方 2（数据提供方）</span>
                    </span>
                  </template>
                  <a-form-item label="节点" required>
                    <a-select v-model:value="psiForm.partyBNodeId" placeholder="选择节点" show-search :filter-option="filterNodeOption" @change="handleNodeChange">
                      <a-select-option v-for="node in onlineNodes" :key="node.nodeId" :value="node.nodeId" :disabled="node.nodeId === psiForm.partyANodeId">
                        {{ node.nodeName }} ({{ node.nodeMode }})
                      </a-select-option>
                    </a-select>
                  </a-form-item>
                  <a-form-item label="数据路径" required>
                    <a-input v-model:value="psiForm.partyBDataPath" placeholder="/data/party_b.csv" />
                  </a-form-item>
                </a-card>
              </a-col>
            </a-row>
            <a-divider orientation="left" plain>计算配置</a-divider>
            <a-row :gutter="16">
              <a-col :span="8">
                <a-form-item label="协议类型">
                  <a-select v-model:value="psiForm.protocol">
                    <a-select-option value="ECPSI">ECPSI</a-select-option>
                    <a-select-option value="RR22PSI">RR22PSI</a-select-option>
                  </a-select>
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="结果类型">
                  <a-select v-model:value="psiForm.resultType">
                    <a-select-option value="INTERSECTION">交集</a-select-option>
                    <a-select-option value="UNION">并集</a-select-option>
                  </a-select>
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="节点模式">
                  <a-select v-model:value="psiForm.nodeMode">
                    <a-select-option value="RAY">RAY</a-select-option>
                    <a-select-option value="KUSCIA">KUSCIA</a-select-option>
                  </a-select>
                </a-form-item>
              </a-col>
            </a-row>
            <a-divider />
            <a-row>
              <a-col :span="24" style="text-align: right">
                <a-space>
                  <a-button @click="handleCancel">取消</a-button>
                  <a-button type="primary" :loading="saving" @click="handleUpdatePsi">保存修改</a-button>
                </a-space>
              </a-col>
            </a-row>
          </a-form>
        </a-tab-pane>

        <!-- 隐匿查询 -->
        <a-tab-pane key="pir" tab="隐匿查询">
          <a-form :model="pirForm" layout="horizontal">
            <a-row :gutter="16">
              <a-col :span="8">
                <a-form-item label="任务名称" required>
                  <a-input v-model:value="pirForm.taskName" placeholder="请输入任务名称" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="PIR协议" required>
                  <a-select v-model:value="pirForm.pirType" placeholder="选择PIR协议">
                    <a-select-option value="KEYWORD_PIR_LABELED_PSI">
                      <span style="font-weight: 500">Keyword PIR（推荐）</span>
                      <span style="color: #999; margin-left: 8px">SecretFlow Python API（容器化推荐）</span>
                    </a-select-option>
                    <a-select-option value="SealPIR">
                      <span style="font-weight: 500">SealPIR</span>
                      <span style="color: #999; margin-left: 8px">Label PIR（C++二进制，需Kuscia）</span>
                    </a-select-option>
                    <a-select-option value="APSI">
                      <span style="font-weight: 500">APSI</span>
                      <span style="color: #999; margin-left: 8px">Keyword PIR（C++二进制，需Kuscia）</span>
                    </a-select-option>
                  </a-select>
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="节点模式">
                  <a-select v-model:value="pirForm.nodeMode" placeholder="选择节点模式">
                    <a-select-option value="RAY">RAY</a-select-option>
                    <a-select-option value="KUSCIA">KUSCIA</a-select-option>
                  </a-select>
                </a-form-item>
              </a-col>
            </a-row>

            <a-divider orientation="left" plain><span style="font-size: 14px; font-weight: 600">👥 参与方配置</span></a-divider>

            <a-row :gutter="16">
              <a-col :span="12">
                <a-card size="small" class="party-card party-card-server">
                  <template #title>
                    <span class="party-card-title">
                      <span class="party-icon">🗄️</span>
                      <span>服务端（数据提供方）</span>
                    </span>
                  </template>
                  <a-form-item label="节点" required>
                    <a-select v-model:value="pirForm.serverNodeId" placeholder="选择节点">
                      <a-select-option v-for="node in onlineNodes" :key="node.nodeId" :value="node.nodeId">
                        {{ node.nodeName }} ({{ node.nodeId }})
                      </a-select-option>
                    </a-select>
                  </a-form-item>
                  <a-form-item label="数据路径" required>
                    <a-input v-model:value="pirForm.inputPath" placeholder="/data/data.csv" />
                  </a-form-item>
                  <a-form-item label="键列" required>
                    <a-input v-model:value="pirForm.keyColumn" placeholder="查询依据列，如: id, email" />
                  </a-form-item>
                  <a-form-item label="返回列">
                    <a-input v-model:value="pirForm.labelColumns" placeholder="如: name,phone,email（逗号分隔）" />
                  </a-form-item>
                </a-card>
              </a-col>
              <a-col :span="12">
                <a-card size="small" class="party-card party-card-client">
                  <template #title>
                    <span class="party-card-title">
                      <span class="party-icon">🔍</span>
                      <span>客户端（查询方）</span>
                    </span>
                  </template>
                  <a-form-item label="节点" required>
                    <a-select v-model:value="pirForm.clientNodeId" placeholder="选择节点">
                      <a-select-option v-for="node in onlineNodes" :key="node.nodeId" :value="node.nodeId">
                        {{ node.nodeName }} ({{ node.nodeId }})
                      </a-select-option>
                    </a-select>
                  </a-form-item>
                  <a-form-item label="查询值" required>
                    <a-input v-model:value="pirForm.queryValue" placeholder="如: test@example.com 或 1" />
                  </a-form-item>
                </a-card>
              </a-col>
            </a-row>

            <a-row>
              <a-col :span="24" style="text-align: right">
                <a-space>
                  <a-button @click="handleCancel">取消</a-button>
                  <a-button type="primary" :loading="saving" @click="handleUpdatePir">保存修改</a-button>
                </a-space>
              </a-col>
            </a-row>
          </a-form>
        </a-tab-pane>

        <!-- 联邦学习（横向/纵向合并，下拉切换） -->
        <a-tab-pane key="fl" tab="联邦学习">
          <a-form layout="horizontal">
            <a-card size="small" title="联邦类型">
              <a-form-item label="选择联邦类型" required style="max-width: 360px; margin-bottom: 0">
                <a-select v-model:value="flMode" placeholder="请选择联邦类型" size="large">
                  <a-select-option value="horizontal">
                    <span style="font-weight: 500">横向联邦</span>
                    <span style="color: #999; margin-left: 8px">相同特征 / 不同样本</span>
                  </a-select-option>
                  <a-select-option value="vertical">
                    <span style="font-weight: 500">纵向联邦</span>
                    <span style="color: #999; margin-left: 8px">相同样本 / 不同特征</span>
                  </a-select-option>
                </a-select>
              </a-form-item>
            </a-card>

            <a-alert
              v-if="flMode === 'horizontal'"
              message="横向联邦：各方拥有相同的特征列、不同的样本数据，适用于跨机构联合建模相同业务场景（如多家医院联合训练疾病预测模型）。"
              type="info"
              show-icon
              style="margin: 8px 0"
            />
            <a-alert
              v-else-if="flMode === 'vertical'"
              message="纵向联邦：各方拥有相同的样本ID、不同的特征列，适用于联合不同维度的数据训练模型（如银行+电商联合风控建模）。"
              type="info"
              show-icon
              style="margin: 8px 0"
            />

            <!-- 横向联邦表单 -->
            <template v-if="flMode === 'horizontal'">
              <a-form :model="flForm" layout="horizontal">
                <a-row :gutter="16">
                  <a-col :span="24">
                    <a-divider orientation="left" plain style="margin: 4px 0 12px">基础信息</a-divider>
                  </a-col>
                  <a-col :span="12">
                    <a-form-item label="任务名称" required>
                      <a-input v-model:value="flForm.taskName" placeholder="请输入任务名称" />
                    </a-form-item>
                  </a-col>
                  <a-col :span="12">
                    <a-form-item label="模型类型">
                      <a-select v-model:value="flForm.modelType" placeholder="选择模型">
                        <a-select-option value="LR">逻辑回归 (LR)</a-select-option>
                        <a-select-option value="NN">神经网络 (NN)</a-select-option>
                        <a-select-option value="XGB">梯度提升 (XGB)</a-select-option>
                      </a-select>
                    </a-form-item>
                  </a-col>
                </a-row>
                <a-row :gutter="16">
                  <a-col :span="24">
                    <a-divider orientation="left" plain style="margin: 4px 0 12px">数据配置（共享特征列）</a-divider>
                  </a-col>
                  <a-col :span="12">
                    <a-form-item label="标签列" required>
                      <a-input v-model:value="flForm.labelColumn" placeholder="如: label, target" />
                    </a-form-item>
                  </a-col>
                  <a-col :span="12">
                    <a-form-item label="特征列" required>
                      <a-select mode="tags" v-model:value="flForm.featureColumns" placeholder="输入特征列，按回车确认" />
                    </a-form-item>
                  </a-col>
                </a-row>
                <a-row :gutter="16">
                  <a-col :span="24">
                    <a-divider orientation="left" plain style="margin: 4px 0 12px">训练参数</a-divider>
                  </a-col>
                  <a-col :span="12">
                    <a-form-item label="训练轮次">
                      <a-input-number v-model:value="flForm.epochs" :min="1" :max="100" style="width: 100%" />
                    </a-form-item>
                  </a-col>
                  <a-col :span="12">
                    <a-form-item label="批量大小">
                      <a-input-number v-model:value="flForm.batchSize" :min="1" :max="1024" style="width: 100%" />
                    </a-form-item>
                  </a-col>
                  <a-col :span="12">
                    <a-form-item label="学习率">
                      <a-input-number v-model:value="flForm.learningRate" :min="0.001" :max="1" :step="0.01" style="width: 100%" />
                    </a-form-item>
                  </a-col>
                  <a-col :span="12">
                    <a-form-item label="交付模式">
                      <a-select v-model:value="flForm.deliveryMode" placeholder="选择交付模式">
                        <a-select-option value="AGGREGATOR_ONLY">聚合方保存模型</a-select-option>
                        <a-select-option value="ALL_PARTIES">各方保存本地模型</a-select-option>
                      </a-select>
                    </a-form-item>
                  </a-col>
                </a-row>
                <a-row :gutter="16">
                  <a-col :span="24">
                    <a-divider orientation="left" plain style="margin: 4px 0 12px"><span style="font-size: 14px; font-weight: 600">👥 参与方配置</span></a-divider>
                  </a-col>
                  <a-col :span="12">
                    <a-card size="small" class="party-card party-card-a">
                      <template #title>
                        <span class="party-card-title">
                          <span>参与方 1（数据提供方）</span>
                        </span>
                      </template>
                      <a-form-item label="节点" required>
                        <a-select v-model:value="flForm.partyANodeId" placeholder="选择节点" show-search :filter-option="filterNodeOption" @change="handleNodeChange">
                          <a-select-option v-for="node in onlineNodes" :key="node.nodeId" :value="node.nodeId" :disabled="node.nodeId === flForm.partyBNodeId">
                            {{ node.nodeName }} ({{ node.nodeMode }})
                          </a-select-option>
                        </a-select>
                      </a-form-item>
                      <a-form-item label="数据路径" required>
                        <a-input v-model:value="flForm.partyADataPath" placeholder="/data/party_a.csv" />
                      </a-form-item>
                    </a-card>
                  </a-col>
                  <a-col :span="12">
                    <a-card size="small" class="party-card party-card-b">
                      <template #title>
                        <span class="party-card-title">
                          <span>参与方 2（数据提供方）</span>
                        </span>
                      </template>
                      <a-form-item label="节点" required>
                        <a-select v-model:value="flForm.partyBNodeId" placeholder="选择节点" show-search :filter-option="filterNodeOption" @change="handleNodeChange">
                          <a-select-option v-for="node in onlineNodes" :key="node.nodeId" :value="node.nodeId" :disabled="node.nodeId === flForm.partyANodeId">
                            {{ node.nodeName }} ({{ node.nodeMode }})
                          </a-select-option>
                        </a-select>
                      </a-form-item>
                      <a-form-item label="数据路径" required>
                        <a-input v-model:value="flForm.partyBDataPath" placeholder="/data/party_b.csv" />
                      </a-form-item>
                    </a-card>
                  </a-col>
                </a-row>
              </a-form>
            </template>

            <!-- 纵向联邦表单 -->
            <template v-if="flMode === 'vertical'">
              <a-form :model="vflForm" layout="horizontal">
                <a-row :gutter="16">
                  <a-col :span="24">
                    <a-divider orientation="left" plain style="margin: 4px 0 12px">基础信息</a-divider>
                  </a-col>
                  <a-col :span="12">
                    <a-form-item label="任务名称" required>
                      <a-input v-model:value="vflForm.taskName" placeholder="请输入任务名称" />
                    </a-form-item>
                  </a-col>
                  <a-col :span="12">
                    <a-form-item label="样本ID列" required>
                      <a-input v-model:value="vflForm.idColumn" placeholder="如: user_id" />
                    </a-form-item>
                  </a-col>
                </a-row>
                <a-row :gutter="16">
                  <a-col :span="12">
                    <a-form-item label="标签列" required>
                      <a-input v-model:value="vflForm.labelColumn" placeholder="如: label, target" />
                    </a-form-item>
                  </a-col>
                  <a-col :span="12">
                    <a-form-item label="标签拥有方" required>
                      <a-radio-group v-model:value="vflForm.labelOwner">
                        <a-radio value="alice">参与方1</a-radio>
                        <a-radio value="bob">参与方2</a-radio>
                      </a-radio-group>
                    </a-form-item>
                  </a-col>
                </a-row>
                <a-row :gutter="16">
                  <a-col :span="12">
                    <a-form-item label="节点模式">
                      <a-select v-model:value="vflForm.nodeMode">
                        <a-select-option value="RAY">RAY</a-select-option>
                        <a-select-option value="KUSCIA">KUSCIA</a-select-option>
                      </a-select>
                    </a-form-item>
                  </a-col>
                </a-row>

                <a-row :gutter="16">
                  <a-col :span="24">
                    <a-divider orientation="left" plain style="margin: 4px 0 12px"><span style="font-size: 14px; font-weight: 600">👥 参与方配置</span></a-divider>
                  </a-col>
                  <a-col :span="12">
                    <a-card size="small" class="party-card party-card-a">
                      <template #title>
                        <span class="party-card-title">
                          <span>参与方 1（数据提供方）</span>
                        </span>
                      </template>
                      <a-form-item label="节点" required>
                        <a-select v-model:value="vflForm.partyANodeId" placeholder="选择节点" show-search :filter-option="filterNodeOption" @change="handleNodeChange">
                          <a-select-option v-for="node in onlineNodes" :key="node.nodeId" :value="node.nodeId" :disabled="node.nodeId === vflForm.partyBNodeId">
                            {{ node.nodeName }} ({{ node.nodeMode }})
                          </a-select-option>
                        </a-select>
                      </a-form-item>
                      <a-form-item label="数据路径" required>
                        <a-input v-model:value="vflForm.partyADataPath" placeholder="/data/party_a.csv" />
                      </a-form-item>
                      <a-form-item label="特征列" required>
                        <a-select mode="tags" v-model:value="vflForm.partyAFeatureColumns" placeholder="输入特征列，按回车确认" />
                      </a-form-item>
                    </a-card>
                  </a-col>
                  <a-col :span="12">
                    <a-card size="small" class="party-card party-card-b">
                      <template #title>
                        <span class="party-card-title">
                          <span>参与方 2（数据提供方）</span>
                        </span>
                      </template>
                      <a-form-item label="节点" required>
                        <a-select v-model:value="vflForm.partyBNodeId" placeholder="选择节点" show-search :filter-option="filterNodeOption" @change="handleNodeChange">
                          <a-select-option v-for="node in onlineNodes" :key="node.nodeId" :value="node.nodeId" :disabled="node.nodeId === vflForm.partyANodeId">
                            {{ node.nodeName }} ({{ node.nodeMode }})
                          </a-select-option>
                        </a-select>
                      </a-form-item>
                      <a-form-item label="数据路径" required>
                        <a-input v-model:value="vflForm.partyBDataPath" placeholder="/data/party_b.csv" />
                      </a-form-item>
                      <a-form-item label="特征列" required>
                        <a-select mode="tags" v-model:value="vflForm.partyBFeatureColumns" placeholder="输入特征列，按回车确认" />
                      </a-form-item>
                    </a-card>
                  </a-col>
                </a-row>
              </a-form>
            </template>

            <a-divider />
            <a-row>
              <a-col :span="24" style="text-align: right">
                <a-space>
                  <a-button @click="handleCancel">取消</a-button>
                  <a-button
                    type="primary"
                    :loading="saving"
                    @click="flMode === 'vertical' ? handleUpdateVfl() : handleUpdateFl()"
                  >
                    保存修改
                  </a-button>
                </a-space>
              </a-col>
            </a-row>
          </a-form>
        </a-tab-pane>
      </a-tabs>
    </a-card>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { message } from 'ant-design-vue'
import axios from 'axios'

const router = useRouter()
const route = useRoute()

const loading = ref(true)
const saving = ref(false)
const loadError = ref('')
const taskId = ref(route.params.taskId)
const taskType = ref(1) // 1=PSI, 3=横向FL, 5=纵向FL, 8=PIR
const createType = ref('psi')
const flMode = ref('horizontal')
const onlineNodes = ref([])

onMounted(async () => {
  await loadOnlineNodes()
  await loadTaskDetail()
})

// 加载节点列表
const loadOnlineNodes = async () => {
  try {
    const res = await axios.get('/api/dos/privacy/node/list', {
      params: { page: 1, size: 100 }
    })
    if (res.data.code === 200) {
      onlineNodes.value = res.data.data?.list || []
    }
  } catch (error) {
    console.error('加载节点列表失败:', error)
  }
}

const filterNodeOption = (input, option) => {
  return option.children.text.toLowerCase().indexOf(input.toLowerCase()) >= 0
}

const handleNodeChange = () => {
  onlineNodes.value = [...onlineNodes.value]
}

// 加载任务详情
const loadTaskDetail = async () => {
  loading.value = true
  loadError.value = ''
  try {
    const res = await axios.get(`/api/dos/privacy/task/${taskId.value}/detail`)
    if (res.data.code !== 200 || !res.data.data) {
      loadError.value = res.data.msg || '任务不存在'
      return
    }
    const task = res.data.data
    taskType.value = task.type

    // 根据任务类型切换Tab
    if (task.type === 8) {
      createType.value = 'pir'
    } else if (task.type === 3) {
      createType.value = 'fl'
      flMode.value = 'horizontal'
    } else if (task.type === 5) {
      createType.value = 'fl'
      flMode.value = 'vertical'
    } else {
      createType.value = 'psi'
    }

    // 解析parameters填充表单
    let params = {}
    if (task.parameters) {
      try {
        params = typeof task.parameters === 'string' ? JSON.parse(task.parameters) : task.parameters
      } catch {}
    }

    // 填充PSI表单
    psiForm.taskName = task.name || ''
    psiForm.keyColumn = params.keyColumn || ''
    psiForm.partyANodeId = params.partyANodeId || undefined
    psiForm.partyBNodeId = params.partyBNodeId || undefined
    psiForm.partyADataPath = params.partyADataPath || ''
    psiForm.partyBDataPath = params.partyBDataPath || ''
    psiForm.protocol = params.protocol || 'ECPSI'
    psiForm.resultType = params.resultType || 'INTERSECTION'
    psiForm.nodeMode = params.nodeMode || 'RAY'

    // 填充PIR表单
    pirForm.taskName = task.name || ''
    pirForm.pirType = params.pirType || 'KEYWORD_PIR_LABELED_PSI'
    pirForm.serverNodeId = params.serverNodeId || ''
    pirForm.clientNodeId = params.clientNodeId || ''
    pirForm.inputPath = params.inputPath || ''
    pirForm.keyColumn = params.keyColumn || ''
    pirForm.labelColumns = params.labelColumns || ''
    pirForm.queryValue = params.queryValue || ''
    pirForm.nodeMode = params.nodeMode || 'RAY'

    // 填充横向联邦表单
    flForm.taskName = task.name || ''
    flForm.modelType = params.modelType || 'LR'
    flForm.labelColumn = params.labelColumn || ''
    flForm.featureColumns = parseCsvToArray(params.featureColumns)
    flForm.partyANodeId = params.partyANodeId || undefined
    flForm.partyADataPath = params.partyADataPath || ''
    flForm.partyBNodeId = params.partyBNodeId || undefined
    flForm.partyBDataPath = params.partyBDataPath || ''
    flForm.epochs = params.epochs || 10
    flForm.batchSize = params.batchSize || 32
    flForm.learningRate = params.learningRate || 0.01
    flForm.deliveryMode = params.deliveryMode || 'AGGREGATOR_ONLY'

    // 填充纵向联邦表单
    vflForm.taskName = task.name || ''
    vflForm.idColumn = params.idColumn || ''
    vflForm.labelColumn = params.labelColumn || ''
    vflForm.labelOwner = params.labelOwner || 'alice'
    vflForm.nodeMode = params.nodeMode || 'RAY'
    vflForm.partyANodeId = params.partyANodeId || undefined
    vflForm.partyADataPath = params.partyADataPath || ''
    vflForm.partyAFeatureColumns = parseCsvToArray(params.partyAFeatureColumns)
    vflForm.partyBNodeId = params.partyBNodeId || undefined
    vflForm.partyBDataPath = params.partyBDataPath || ''
    vflForm.partyBFeatureColumns = parseCsvToArray(params.partyBFeatureColumns)

  } catch (error) {
    loadError.value = '加载任务详情失败: ' + (error.message || '未知错误')
  } finally {
    loading.value = false
  }
}

const handleCancel = () => {
  router.push('/privacy')
}

// PSI 保存
const handleUpdatePsi = async () => {
  if (!psiForm.taskName || !psiForm.partyADataPath || !psiForm.partyBDataPath || !psiForm.keyColumn) {
    message.warning('请填写完整信息')
    return
  }
  if (!psiForm.partyANodeId || !psiForm.partyBNodeId) {
    message.warning('请选择两个参与方节点')
    return
  }
  if (psiForm.partyANodeId === psiForm.partyBNodeId) {
    message.warning('两个参与方节点不能相同')
    return
  }
  saving.value = true
  try {
    await axios.put(`/api/dos/privacy/task/${taskId.value}`, {
      taskName: psiForm.taskName,
      partyANodeId: psiForm.partyANodeId,
      partyBNodeId: psiForm.partyBNodeId,
      partyADataPath: psiForm.partyADataPath,
      partyBDataPath: psiForm.partyBDataPath,
      keyColumn: psiForm.keyColumn,
      protocol: psiForm.protocol,
      resultType: psiForm.resultType,
      nodeMode: psiForm.nodeMode
    })
    message.success('任务已更新')
    router.push('/privacy?refresh=1')
  } catch (error) {
    message.error('更新失败: ' + (error.response?.data?.msg || error.message || '未知错误'))
  } finally {
    saving.value = false
  }
}

// PIR 保存
const handleUpdatePir = async () => {
  if (!pirForm.taskName || !pirForm.serverNodeId || !pirForm.clientNodeId || !pirForm.inputPath || !pirForm.keyColumn || !pirForm.queryValue) {
    message.warning('请填写完整信息')
    return
  }
  saving.value = true
  try {
    await axios.put(`/api/dos/privacy/task/${taskId.value}`, {
      taskName: pirForm.taskName,
      serverNodeId: pirForm.serverNodeId,
      clientNodeId: pirForm.clientNodeId,
      inputPath: pirForm.inputPath,
      keyColumn: pirForm.keyColumn,
      labelColumns: pirForm.labelColumns,
      queryValue: pirForm.queryValue,
      pirType: pirForm.pirType,
      nodeMode: pirForm.nodeMode
    })
    message.success('任务已更新')
    router.push('/privacy?refresh=1')
  } catch (error) {
    message.error('更新失败: ' + (error.response?.data?.msg || error.message || '未知错误'))
  } finally {
    saving.value = false
  }
}

// 横向联邦保存
const handleUpdateFl = async () => {
  if (!flForm.taskName || !flForm.labelColumn) {
    message.warning('请填写任务名称与标签列')
    return
  }
  if (!flForm.partyANodeId || !flForm.partyBNodeId) {
    message.warning('请选择两个参与方节点')
    return
  }
  if (flForm.partyANodeId === flForm.partyBNodeId) {
    message.warning('两个参与方节点不能相同')
    return
  }
  saving.value = true
  try {
    await axios.put(`/api/dos/privacy/task/${taskId.value}`, {
      taskName: flForm.taskName,
      labelColumn: flForm.labelColumn,
      featureColumns: flForm.featureColumns,
      partyANodeId: flForm.partyANodeId,
      partyBNodeId: flForm.partyBNodeId,
      partyADataPath: flForm.partyADataPath,
      partyBDataPath: flForm.partyBDataPath,
      modelType: flForm.modelType,
      epochs: flForm.epochs,
      batchSize: flForm.batchSize,
      deliveryMode: flForm.deliveryMode,
      learningRate: flForm.learningRate
    })
    message.success('任务已更新')
    router.push('/privacy?refresh=1')
  } catch (error) {
    message.error('更新失败: ' + (error.response?.data?.msg || error.message || '未知错误'))
  } finally {
    saving.value = false
  }
}

// 纵向联邦保存
const handleUpdateVfl = async () => {
  if (!vflForm.taskName || !vflForm.labelColumn || !vflForm.idColumn) {
    message.warning('请填写完整信息（任务名称/标签列/样本ID列）')
    return
  }
  if (!vflForm.partyANodeId || !vflForm.partyBNodeId) {
    message.warning('请选择两个参与方节点')
    return
  }
  if (vflForm.partyANodeId === vflForm.partyBNodeId) {
    message.warning('两个参与方节点不能相同')
    return
  }
  if (!vflForm.partyAFeatureColumns?.length || !vflForm.partyBFeatureColumns?.length) {
    message.warning('请填写两个参与方特征列')
    return
  }
  saving.value = true
  try {
    await axios.put(`/api/dos/privacy/task/${taskId.value}`, {
      taskName: vflForm.taskName,
      labelColumn: vflForm.labelColumn,
      idColumn: vflForm.idColumn,
      labelOwner: vflForm.labelOwner,
      nodeMode: vflForm.nodeMode,
      partyANodeId: vflForm.partyANodeId,
      partyBNodeId: vflForm.partyBNodeId,
      partyADataPath: vflForm.partyADataPath,
      partyBDataPath: vflForm.partyBDataPath,
      featureColumns: {
        alice: vflForm.partyAFeatureColumns,
        bob: vflForm.partyBFeatureColumns
      }
    })
    message.success('任务已更新')
    router.push('/privacy?refresh=1')
  } catch (error) {
    message.error('更新失败: ' + (error.response?.data?.msg || error.message || '未知错误'))
  } finally {
    saving.value = false
  }
}

// DB 中以逗号分隔字符串存储特征列；前端 a-select mode="tags" 需要数组。
// 已经为数组的（前端新格式）原样返回；为字符串的按逗号拆分；空/缺失返回空数组。
const parseCsvToArray = (value) => {
  if (Array.isArray(value)) {
    return value.filter(v => v != null && String(v).length > 0)
  }
  if (value == null || value === '') {
    return []
  }
  return String(value).split(',').map(s => s.trim()).filter(s => s.length > 0)
}

// 表单数据
const psiForm = reactive({
  taskName: '',
  partyANodeId: undefined,
  partyBNodeId: undefined,
  partyADataPath: '',
  partyBDataPath: '',
  keyColumn: '',
  protocol: 'ECPSI',
  resultType: 'INTERSECTION',
  nodeMode: 'RAY'
})

const flForm = reactive({
  taskName: '',
  modelType: 'LR',
  labelColumn: '',
  featureColumns: [],
  partyANodeId: undefined,
  partyADataPath: '',
  partyBNodeId: undefined,
  partyBDataPath: '',
  epochs: 10,
  batchSize: 32,
  deliveryMode: 'AGGREGATOR_ONLY',
  learningRate: 0.01
})

const vflForm = reactive({
  taskName: '',
  idColumn: '',
  labelColumn: '',
  labelOwner: 'alice',
  nodeMode: 'RAY',
  partyANodeId: undefined,
  partyADataPath: '',
  partyAFeatureColumns: [],
  partyBNodeId: undefined,
  partyBDataPath: '',
  partyBFeatureColumns: []
})

const pirForm = reactive({
  taskName: '',
  nodeMode: 'RAY',
  pirType: 'KEYWORD_PIR_LABELED_PSI',
  serverNodeId: '',
  clientNodeId: '',
  inputPath: '/data/data.csv',
  keyColumn: 'id',
  labelColumns: 'name,phone,email',
  queryValue: ''
})
</script>

<style scoped>
.task-create-form :deep(.ant-form-item-label) {
  flex: 0 0 110px;
  text-align: right;
  padding-right: 12px;
}
.task-create-form :deep(.party-card .ant-form-item-label) {
  flex: 0 0 80px;
}
.task-create-form :deep(.ant-form-item) {
  margin-bottom: 14px;
}
.task-create-form :deep(.ant-form-item .ant-form-item-label > label::after) {
  display: none;
}
.party-card {
  height: 100%;
  border-radius: 6px;
  overflow: hidden;
}
.party-card :deep(.ant-card-head) {
  min-height: 42px;
  padding: 0 14px;
  border-bottom: 2px solid transparent;
}
.party-card :deep(.ant-card-head-title) {
  padding: 8px 0;
  font-size: 14px;
  font-weight: 600;
}
.party-card :deep(.ant-card-body) {
  padding: 14px 16px;
}
.party-card-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.party-icon {
  font-size: 14px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 4px;
  color: white;
}
.party-card-a :deep(.ant-card-head) {
  background: #e6f4ff;
  border-bottom-color: #91caff;
}
.party-card-a .party-icon {
  background: #1677ff;
}
.party-card-b :deep(.ant-card-head) {
  background: #f9f0ff;
  border-bottom-color: #d3adf7;
}
.party-card-b .party-icon {
  background: #722ed1;
}
.party-card-server :deep(.ant-card-head) {
  background: #e6fffb;
  border-bottom-color: #87e8de;
}
.party-card-server .party-icon {
  background: #13c2c2;
}
.party-card-client :deep(.ant-card-head) {
  background: #fff7e6;
  border-bottom-color: #ffd591;
}
.party-card-client .party-icon {
  background: #fa8c16;
}
</style>
