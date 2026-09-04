<template>
  <div class="dashboard-wrapper">
    <!-- 欢迎区域 -->
    <div class="welcome-section">
      <div class="welcome-text">
        <h1>工作台</h1>
        <p>欢迎回来，{{ username }}！以下是系统运行概况</p>
      </div>
      <div class="welcome-time">
        <span class="date">{{ currentDate }}</span>
        <span class="time">{{ currentTime }}</span>
      </div>
    </div>

    <!-- 统计卡片 -->
    <a-row :gutter="[16, 16]" class="stats-row">
      <a-col :xs="12" :sm="6">
        <div class="stat-card stat-primary">
          <div class="stat-icon">
            <ThunderboltOutlined />
          </div>
          <div class="stat-content">
            <span class="stat-value">{{ stats.totalTasks }}</span>
            <span class="stat-label">总任务数</span>
          </div>
        </div>
      </a-col>
      <a-col :xs="12" :sm="6">
        <div class="stat-card stat-warning">
          <div class="stat-icon">
            <LoadingOutlined />
          </div>
          <div class="stat-content">
            <span class="stat-value">{{ stats.runningTasks }}</span>
            <span class="stat-label">运行中</span>
          </div>
        </div>
      </a-col>
      <a-col :xs="12" :sm="6">
        <div class="stat-card stat-success">
          <div class="stat-icon">
            <CloudServerOutlined />
          </div>
          <div class="stat-content">
            <span class="stat-value">{{ stats.onlineNodes }}</span>
            <span class="stat-label">在线节点</span>
          </div>
        </div>
      </a-col>
      <a-col :xs="12" :sm="6">
        <div class="stat-card stat-info">
          <div class="stat-icon">
            <CheckCircleOutlined />
          </div>
          <div class="stat-content">
            <span class="stat-value">{{ stats.completedTasks }}</span>
            <span class="stat-label">已完成</span>
          </div>
        </div>
      </a-col>
    </a-row>

    <!-- 主要内容区 -->
    <a-row :gutter="[16, 16]">
      <!-- 最近任务 -->
      <a-col :xs="24" :lg="14">
        <div class="content-card">
          <div class="card-header">
            <h3><UnorderedListOutlined /> 最近任务</h3>
            <a-button type="link" @click="$router.push('/tasks')">查看全部 <RightOutlined /></a-button>
          </div>
          <div class="task-list">
            <div v-for="(task, index) in recentTasks" :key="index" class="task-item">
              <div class="task-info">
                <span class="task-name">{{ task.fName || '未命名任务' }}</span>
                <span class="task-type">{{ getTypeText(task.fType) }}</span>
              </div>
              <div class="task-meta">
                <span class="status-badge" :class="'status-' + task.fStatus">
                  {{ getStatusText(task.fStatus) }}
                </span>
                <span class="task-time">{{ formatTime(task.fCreateTime) }}</span>
              </div>
            </div>
            <div v-if="recentTasks.length === 0" class="empty-state">
              <InboxOutlined style="font-size: 40px; color: #d9d9d9;" />
              <p>暂无任务数据</p>
            </div>
          </div>
        </div>
      </a-col>

      <!-- 快捷操作 -->
      <a-col :xs="24" :lg="10">
        <div class="content-card">
          <div class="card-header">
            <h3><AppstoreOutlined /> 快捷操作</h3>
          </div>
          <div class="quick-actions">
            <div class="action-item" @click="$router.push('/sandbox')">
              <div class="action-icon bg-green">
                <SafetyCertificateOutlined />
              </div>
              <span>安全沙盒</span>
            </div>
            <div class="action-item" @click="$router.push('/privacy')">
              <div class="action-icon bg-purple">
                <LockOutlined />
              </div>
              <span>隐私计算</span>
            </div>
            <div class="action-item" @click="$router.push('/datasources')">
              <div class="action-icon bg-orange">
                <DatabaseOutlined />
              </div>
              <span>数据服务</span>
            </div>
            <div class="action-item" @click="$router.push('/node')">
              <div class="action-icon bg-cyan">
                <ClusterOutlined />
              </div>
              <span>节点管理</span>
            </div>
            <div class="action-item" @click="$router.push('/strategy')">
              <div class="action-icon bg-pink">
                <SettingOutlined />
              </div>
              <span>策略配置</span>
            </div>
          </div>
        </div>

        <!-- 系统状态 -->
        <div class="content-card" style="margin-top: 16px;">
          <div class="card-header">
            <h3><InfoCircleOutlined /> 系统状态</h3>
          </div>
          <div class="system-status">
            <div class="status-row">
              <span class="status-label">API 服务</span>
              <span class="status-indicator online"><CheckCircleFilled /> 正常运行</span>
            </div>
            <div class="status-row">
              <span class="status-label">计算集群</span>
              <span class="status-indicator online"><CheckCircleFilled /> 运行中</span>
            </div>
            <div class="status-row">
              <span class="status-label">存储服务</span>
              <span class="status-indicator online"><CheckCircleFilled /> 正常</span>
            </div>
          </div>
        </div>
      </a-col>
    </a-row>
  </div>
</template>

<script setup>
import { ref, onMounted, onUnmounted } from 'vue'
import {
  ThunderboltOutlined,
  LoadingOutlined,
  CloudServerOutlined,
  CheckCircleOutlined,
  UnorderedListOutlined,
  RightOutlined,
  AppstoreOutlined,
  SafetyCertificateOutlined,
  LockOutlined,
  DatabaseOutlined,
  ClusterOutlined,
  SettingOutlined,
  InfoCircleOutlined,
  CheckCircleFilled,
  InboxOutlined
} from '@ant-design/icons-vue'
import { taskAPI, nodeAPI } from '../api'

const username = ref('用户')
const currentDate = ref('')
const currentTime = ref('')

const stats = ref({ totalTasks: 0, runningTasks: 0, onlineNodes: 0, completedTasks: 0 })
const recentTasks = ref([])

// 获取用户名
try {
  const user = JSON.parse(localStorage.getItem('dos_user') || '{}')
  username.value = user.username || user.realName || '用户'
} catch (e) {}

// 更新时间
let timer = null
const updateTime = () => {
  const now = new Date()
  currentDate.value = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
  currentTime.value = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}:${String(now.getSeconds()).padStart(2, '0')}`
}

const getStatusText = (status) => {
  const texts = { 1: '已创建', 2: '待执行', 3: '执行中', 4: '已完成', 5: '失败', 6: '已取消' }
  return texts[status] || '未知'
}

const getTypeText = (type) => {
  const texts = { 1: '隐私求交', 2: '多方安全计算', 3: '横向联邦', 4: '自定义', 5: '纵向联邦', 6: '复合任务' }
  return texts[type] || '未知'
}

const formatTime = (time) => {
  if (!time) return '-'
  return time.replace('T', ' ').substring(0, 19)
}

onMounted(async () => {
  updateTime()
  timer = setInterval(updateTime, 1000)

  try {
    const taskRes = await taskAPI.list({ page: 1, size: 100 })
    const tasks = taskRes.data.data?.list || []
    recentTasks.value = tasks.slice(0, 8)
    stats.value.totalTasks = taskRes.data.data?.pagination?.total || tasks.length
    stats.value.runningTasks = tasks.filter(t => t.fStatus === 3).length
    stats.value.completedTasks = tasks.filter(t => t.fStatus === 4).length
  } catch (e) {
    console.error('Failed to load tasks', e)
  }

  try {
    const nodeRes = await nodeAPI.list({ page: 1, size: 100 })
    const nodes = nodeRes.data.data?.list || []
    stats.value.onlineNodes = nodes.filter(n => n.fStatus === 1).length
  } catch (e) {
    console.error('Failed to load nodes', e)
  }
})

onUnmounted(() => {
  if (timer) clearInterval(timer)
})
</script>

<style scoped>
.dashboard-wrapper {
  padding: 0;
}

/* ---- 欢迎区域 ---- */
.welcome-section {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 24px;
  padding: 28px 32px;
  background: linear-gradient(135deg, #1677ff 0%, #0958d9 100%);
  border-radius: 16px;
  color: white;
}

.welcome-text h1 {
  font-size: 26px;
  font-weight: 700;
  margin: 0 0 8px 0;
}

.welcome-text p {
  font-size: 14px;
  opacity: 0.85;
  margin: 0;
}

.welcome-time {
  text-align: right;
}

.welcome-time .date {
  display: block;
  font-size: 15px;
  opacity: 0.9;
}

.welcome-time .time {
  display: block;
  font-size: 28px;
  font-weight: 700;
  letter-spacing: 2px;
}

/* ---- 统计卡片 ---- */
.stats-row {
  margin-bottom: 20px;
}

.stat-card {
  background: #fff;
  border-radius: 14px;
  padding: 22px 20px;
  display: flex;
  align-items: center;
  gap: 16px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.04);
  transition: all 0.3s ease;
  border-left: 4px solid transparent;
}

.stat-card:hover {
  transform: translateY(-4px);
  box-shadow: 0 6px 20px rgba(0, 0, 0, 0.08);
}

.stat-primary { border-left-color: #1677ff; }
.stat-warning { border-left-color: #faad14; }
.stat-success { border-left-color: #52c41a; }
.stat-info { border-left-color: #13c2c2; }

.stat-icon {
  width: 50px;
  height: 50px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 22px;
  flex-shrink: 0;
}

.stat-primary .stat-icon { background: #e6f4ff; color: #1677ff; }
.stat-warning .stat-icon { background: #fffbe6; color: #faad14; }
.stat-success .stat-icon { background: #f6ffed; color: #52c41a; }
.stat-info .stat-icon { background: #e6fffb; color: #13c2c2; }

.stat-content {
  display: flex;
  flex-direction: column;
}

.stat-value {
  font-size: 26px;
  font-weight: 700;
  color: #1a1a1a;
  line-height: 1.2;
}

.stat-label {
  font-size: 13px;
  color: #8c8c8c;
  margin-top: 2px;
}

/* ---- 内容卡片 ---- */
.content-card {
  background: #fff;
  border-radius: 14px;
  padding: 22px 24px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.04);
}

.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 18px;
  padding-bottom: 14px;
  border-bottom: 1px solid #f5f5f5;
}

.card-header h3 {
  font-size: 16px;
  font-weight: 600;
  color: #1a1a1a;
  margin: 0;
  display: flex;
  align-items: center;
  gap: 8px;
}

/* ---- 任务列表 ---- */
.task-list {
  min-height: 200px;
}

.task-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px 0;
  border-bottom: 1px solid #fafafa;
}

.task-item:last-child {
  border-bottom: none;
}

.task-info {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.task-name {
  font-size: 14px;
  font-weight: 500;
  color: #333;
}

.task-type {
  font-size: 12px;
  color: #999;
}

.task-meta {
  display: flex;
  align-items: center;
  gap: 12px;
}

.status-badge {
  padding: 3px 10px;
  border-radius: 10px;
  font-size: 11px;
  font-weight: 500;
}

.status-1 { background: #e6f7ff; color: #1677ff; }
.status-2 { background: #fffbe6; color: #d48806; }
.status-3 { background: #e6f7ff; color: #1677ff; animation: pulse 2s infinite; }
.status-4 { background: #f6ffed; color: #52c41a; }
.status-5 { background: #fff2f0; color: #ff4d4f; }
.status-6 { background: #f5f5f5; color: #8c8c8c; }

@keyframes pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.6; }
}

.task-time {
  font-size: 12px;
  color: #bfbfbf;
}

.empty-state {
  text-align: center;
  padding: 40px 0;
  color: #bfbfbf;
}

.empty-state p {
  margin: 12px 0 0 0;
  font-size: 14px;
}

/* ---- 快捷操作 ---- */
.quick-actions {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 14px;
}

.action-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 18px 12px;
  border-radius: 12px;
  cursor: pointer;
  transition: all 0.25s ease;
  border: 1px solid transparent;
}

.action-item:hover {
  background: #fafafa;
  border-color: #e8e8e8;
  transform: translateY(-2px);
}

.action-icon {
  width: 46px;
  height: 46px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 20px;
  color: white;
}

.bg-blue { background: linear-gradient(135deg, #1677ff, #0958d9); }
.bg-green { background: linear-gradient(135deg, #52c41a, #389e0d); }
.bg-purple { background: linear-gradient(135deg, #722ed1, #531dab); }
.bg-orange { background: linear-gradient(135deg, #fa8c16, #d46b08); }
.bg-cyan { background: linear-gradient(135deg, #13c2c2, #08979c); }
.bg-pink { background: linear-gradient(135deg, #eb2f96, #c41d7f); }

.action-item span {
  font-size: 13px;
  color: #666;
  font-weight: 500;
}

/* ---- 系统状态 ---- */
.system-status {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.status-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 10px 0;
  border-bottom: 1px solid #fafafa;
}

.status-row:last-child {
  border-bottom: none;
}

.status-label {
  font-size: 14px;
  color: #595959;
}

.status-indicator {
  font-size: 13px;
  display: flex;
  align-items: center;
  gap: 4px;
}

.status-indicator.online {
  color: #52c41a;
}
</style>
