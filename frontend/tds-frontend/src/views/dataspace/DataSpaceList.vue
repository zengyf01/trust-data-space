<template>
  <div class="page-wrapper">
    <!-- 页面标题区 -->
    <div class="page-header">
      <div class="header-left">
        <h2>数据空间管理</h2>
        <p>管理可信数据空间，实现安全可控的数据流通</p>
      </div>
      <a-button type="primary" @click="handleCreate" class="create-btn">
        <template #icon><PlusOutlined /></template>
        新建空间
      </a-button>
    </div>

    <!-- 搜索区域 -->
    <div class="search-card">
      <a-form layout="inline" class="search-form">
        <a-form-item label="空间名称">
          <a-input v-model:value="searchForm.spaceName" placeholder="请输入空间名称" allow-clear />
        </a-form-item>
        <a-form-item label="状态">
          <a-select v-model:value="searchForm.status" placeholder="选择状态" allowClear style="width: 130px">
            <a-select-option :value="0">待审核</a-select-option>
            <a-select-option :value="1">正常</a-select-option>
            <a-select-option :value="2">冻结</a-select-option>
            <a-select-option :value="3">已注销</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item class="action-buttons">
          <a-button type="primary" @click="handleSearch">
            <template #icon><SearchOutlined /></template>
            查询
          </a-button>
          <a-button @click="handleReset">
            <template #icon><ReloadOutlined /></template>
            重置
          </a-button>
        </a-form-item>
      </a-form>
    </div>

    <!-- 表格区域 -->
    <div class="table-card">
      <a-table
        :columns="columns"
        :data-source="dataSpaceList"
        :loading="loading"
        :pagination="pagination"
        @change="handleTableChange"
        row-key="fId"
        size="middle"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'fSpaceName'">
            <div class="space-name-cell">
              <span class="space-name">{{ record.fSpaceName }}</span>
              <span v-if="record.fSpaceType === 'PUBLIC'" class="public-badge">公开</span>
            </div>
          </template>
          <template v-else-if="column.key === 'fStatus'">
            <span class="status-tag" :class="'status-' + record.fStatus">
              <span class="status-dot"></span>
              {{ getStatusText(record.fStatus) }}
            </span>
          </template>
          <template v-else-if="column.key === 'action'">
            <div class="action-group">
              <a-dropdown :trigger="['click']">
                <a-button type="link" size="small">
                  操作 <DownOutlined />
                </a-button>
                <template #overlay>
                  <a-menu>
                    <a-menu-item key="view" @click="handleView(record)">
                      <EyeOutlined /> 查看详情
                    </a-menu-item>
                    <a-menu-item key="edit" @click="handleEdit(record)">
                      <EditOutlined /> 编辑信息
                    </a-menu-item>
                    <a-menu-item key="member" @click="handleMemberManage(record)">
                      <TeamOutlined /> 成员管理
                    </a-menu-item>
                    <a-menu-divider />
                    <a-menu-item v-if="record.fStatus === 0" key="approve" @click="handleApprove(record)">
                      <CheckCircleOutlined /> 审核通过
                    </a-menu-item>
                    <a-menu-item v-if="record.fStatus === 1" key="freeze" @click="handleFreeze(record)" style="color: #faad14">
                      <StopOutlined /> 冻结空间
                    </a-menu-item>
                    <a-menu-item v-if="record.fStatus === 2" key="thaw" @click="handleThaw(record)">
                      <PlayCircleOutlined /> 解冻空间
                    </a-menu-item>
                    <a-menu-item v-if="record.fStatus === 1" key="join" @click="handleJoinApply(record)">
                      <UserAddOutlined /> 申请加入
                    </a-menu-item>
                    <a-menu-divider />
                    <a-menu-item key="delete" danger @click="handleDelete(record)">
                      <DeleteOutlined /> 删除空间
                    </a-menu-item>
                  </a-menu>
                </template>
              </a-dropdown>
            </div>
          </template>
        </template>
      </a-table>
    </div>

    <!-- 详情弹窗 -->
    <a-modal
      v-model:open="detailVisible"
      title="数据空间详情"
      width="720px"
      :footer="null"
      class="detail-modal"
    >
      <div v-if="currentDataSpace" class="detail-content">
        <div class="detail-header">
          <div class="detail-icon">
            <CloudServerOutlined />
          </div>
          <div class="detail-title">
            <h3>{{ currentDataSpace.fSpaceName }}</h3>
            <span class="status-tag" :class="'status-' + currentDataSpace.fStatus">
              {{ getStatusText(currentDataSpace.fStatus) }}
            </span>
          </div>
        </div>
        <a-descriptions :column="2" bordered size="middle" class="detail-desc">
          <a-descriptions-item label="空间编码">{{ currentDataSpace.fSpaceCode }}</a-descriptions-item>
          <a-descriptions-item label="负责人">{{ currentDataSpace.fOwnerName || '-' }}</a-descriptions-item>
          <a-descriptions-item label="所属机构">{{ currentDataSpace.fOrganizationName || '-' }}</a-descriptions-item>
          <a-descriptions-item label="创建时间">{{ currentDataSpace.fCreateTime || '-' }}</a-descriptions-item>
          <a-descriptions-item label="空间描述" :span="2">
            {{ currentDataSpace.fSpaceDesc || '暂无描述' }}
          </a-descriptions-item>
        </a-descriptions>
      </div>
    </a-modal>

    <!-- 创建/编辑弹窗 -->
    <a-modal
      v-model:open="formVisible"
      :title="isEdit ? '编辑数据空间' : '新建数据空间'"
      @ok="handleFormSubmit"
      :confirmLoading="formLoading"
      width="560px"
    >
      <a-form :model="formData" :label-col="{ span: 6 }" ref="formRef">
        <a-form-item label="空间名称" name="spaceName" :rules="[{ required: true, message: '请输入空间名称' }]">
          <a-input v-model:value="formData.spaceName" placeholder="请输入空间名称" />
        </a-form-item>
        <a-form-item label="空间类型" name="spaceType">
          <a-select v-model:value="formData.spaceType" placeholder="请选择空间类型">
            <a-select-option value="PRIVATE">私有</a-select-option>
            <a-select-option value="PUBLIC">公开</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="负责人" name="ownerName">
          <a-input v-model:value="formData.ownerName" placeholder="请输入负责人姓名" />
        </a-form-item>
        <a-form-item label="所属机构" name="organizationId" :rules="[{ required: true, message: '请选择机构' }]">
          <a-select v-model:value="formData.organizationId" placeholder="请选择机构" @change="onOrgChange">
            <a-select-option v-for="org in orgList" :key="org.fId" :value="org.fId">
              {{ org.fOrgName }}
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="描述" name="spaceDesc">
          <a-textarea v-model:value="formData.spaceDesc" :rows="3" placeholder="请输入描述" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 申请加入弹窗 -->
    <a-modal
      v-model:open="joinVisible"
      title="申请加入数据空间"
      @ok="handleJoinSubmit"
      :confirmLoading="joinLoading"
      width="520px"
    >
      <a-form :model="joinForm" :label-col="{ span: 6 }" ref="joinFormRef">
        <a-form-item label="空间名称">
          <a-input v-model:value="joinForm.spaceName" disabled />
        </a-form-item>
        <a-form-item label="所属机构" name="organizationId" :rules="[{ required: true, message: '请选择机构' }]">
          <a-select v-model:value="joinForm.organizationId" placeholder="请选择机构" @change="onJoinOrgChange">
            <a-select-option v-for="org in orgList" :key="org.fId" :value="org.fId">
              {{ org.fOrgName }}
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="申请理由" name="applyReason">
          <a-textarea v-model:value="joinForm.applyReason" :rows="3" placeholder="请输入申请理由" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import {
  PlusOutlined,
  SearchOutlined,
  ReloadOutlined,
  DownOutlined,
  EyeOutlined,
  EditOutlined,
  TeamOutlined,
  CheckCircleOutlined,
  StopOutlined,
  PlayCircleOutlined,
  UserAddOutlined,
  DeleteOutlined,
  CloudServerOutlined
} from '@ant-design/icons-vue'
import dataspaceApi from '@/api/dataspace'
import organizationApi from '@/api/organization'

const router = useRouter()

const columns = [
  { title: '空间编码', dataIndex: 'fSpaceCode', key: 'fSpaceCode', width: 140 },
  { title: '空间名称', dataIndex: 'fSpaceName', key: 'fSpaceName', ellipsis: true },
  { title: '负责人', dataIndex: 'fOwnerName', key: 'fOwnerName', width: 100 },
  { title: '机构', dataIndex: 'fOrganizationName', key: 'fOrganizationName', width: 120, ellipsis: true },
  { title: '状态', dataIndex: 'fStatus', key: 'fStatus', width: 95, align: 'center' },
  { title: '创建时间', dataIndex: 'fCreateTime', key: 'fCreateTime', width: 170 },
  { title: '操作', key: 'action', width: 80, fixed: 'right' }
]

const dataSpaceList = ref([])
const orgList = ref([])
const loading = ref(false)
const searchForm = reactive({
  spaceName: '',
  status: null
})
const pagination = reactive({
  current: 1,
  pageSize: 20,
  total: 0,
  showSizeChanger: true,
  showQuickJumper: true
})

const detailVisible = ref(false)
const currentDataSpace = ref(null)

const formVisible = ref(false)
const isEdit = ref(false)
const formLoading = ref(false)
const formData = reactive({
  spaceName: '',
  spaceCode: '',
  ownerId: '',
  ownerName: '',
  spaceDesc: '',
  organizationId: '',
  organizationName: '',
  spaceType: 'PRIVATE'
})
const formRef = ref(null)

// 申请加入相关变量
const joinVisible = ref(false)
const joinLoading = ref(false)
const joinForm = reactive({
  spaceId: '',
  spaceName: '',
  organizationId: '',
  organizationName: '',
  applyReason: ''
})
const joinFormRef = ref(null)

const statusMap = {
  0: { text: '待审核', color: 'warning' },
  1: { text: '正常', color: 'success' },
  2: { text: '冻结', color: 'error' },
  3: { text: '已注销', color: 'default' }
}

const getStatusText = (status) => statusMap[status]?.text || '未知'
const getStatusColor = (status) => statusMap[status]?.color || 'default'

const fetchDataSpaces = async () => {
  loading.value = true
  try {
    const params = {
      currentPage: pagination.current,
      pageSize: pagination.pageSize,
      spaceName: searchForm.spaceName || undefined,
      status: searchForm.status || undefined
    }
    const res = await dataspaceApi.getDataSpacePage(params)
    if (res.code === 200) {
      dataSpaceList.value = res.data.list
      pagination.total = res.data.pagination.total
    }
  } catch (error) {
    console.error('获取数据空间列表失败:', error)
  } finally {
    loading.value = false
  }
}

const fetchOrganizations = async () => {
  try {
    const res = await organizationApi.getOrgPage({ currentPage: 1, pageSize: 100 })
    if (res.code === 200) {
      orgList.value = res.data.list
    }
  } catch (error) {
    console.error('获取机构列表失败:', error)
  }
}

const handleSearch = () => {
  pagination.current = 1
  fetchDataSpaces()
}

const handleReset = () => {
  searchForm.spaceName = ''
  searchForm.status = null
  handleSearch()
}

const handleTableChange = (pag) => {
  pagination.current = pag.current
  pagination.pageSize = pag.pageSize
  fetchDataSpaces()
}

const handleView = (record) => {
  currentDataSpace.value = record
  detailVisible.value = true
}

const handleCreate = () => {
  isEdit.value = false
  Object.assign(formData, { spaceName: '', spaceCode: '', ownerId: '', ownerName: '', spaceDesc: '', organizationId: '', organizationName: '', spaceType: 'PRIVATE' })
  fetchOrganizations()
  formVisible.value = true
}

const onOrgChange = (orgId) => {
  const org = orgList.value.find(o => o.fId === orgId)
  if (org) {
    formData.organizationName = org.fOrgName
  }
}

const handleEdit = (record) => {
  isEdit.value = true
  Object.assign(formData, {
    id: record.fId,
    spaceName: record.fSpaceName,
    spaceCode: record.fSpaceCode,
    ownerId: record.fOwnerId,
    ownerName: record.fOwnerName,
    spaceDesc: record.fSpaceDesc,
    organizationId: record.fOrganizationId,
    organizationName: record.fOrganizationName,
    spaceType: record.fSpaceType
  })
  fetchOrganizations().then(() => {
    if (formData.organizationId && !orgList.value.find(o => o.fId === formData.organizationId)) {
      const matchedOrg = orgList.value.find(o => o.fOrgName === formData.organizationName)
      if (matchedOrg) {
        formData.organizationId = matchedOrg.fId
      }
    }
  })
  formVisible.value = true
}

const handleFormSubmit = async () => {
  formLoading.value = true
  try {
    const res = isEdit.value
      ? await dataspaceApi.updateDataSpace(formData.id, formData)
      : await dataspaceApi.createDataSpace(formData)
    if (res.code === 200) {
      message.success(isEdit.value ? '更新成功' : '创建成功')
      formVisible.value = false
      fetchDataSpaces()
    } else {
      message.error(res.msg || '操作失败')
    }
  } catch (error) {
    message.error('操作失败')
  } finally {
    formLoading.value = false
  }
}

const handleApprove = async (record) => {
  try {
    const res = await dataspaceApi.approveDataSpace(record.fId, 1)
    if (res.code === 200) {
      message.success('审核通过')
      fetchDataSpaces()
    } else {
      message.error(res.msg || '操作失败')
    }
  } catch (error) {
    message.error('操作失败')
  }
}

const handleFreeze = async (record) => {
  try {
    const res = await dataspaceApi.freezeDataSpace(record.fId, 2)
    if (res.code === 200) {
      message.success('已冻结')
      fetchDataSpaces()
    } else {
      message.error(res.msg || '操作失败')
    }
  } catch (error) {
    message.error('操作失败')
  }
}

const handleThaw = async (record) => {
  try {
    const res = await dataspaceApi.freezeDataSpace(record.fId, 1)
    if (res.code === 200) {
      message.success('已解冻')
      fetchDataSpaces()
    } else {
      message.error(res.msg || '操作失败')
    }
  } catch (error) {
    message.error('操作失败')
  }
}

const handleDelete = async (record) => {
  try {
    const res = await dataspaceApi.deleteDataSpace(record.fId)
    if (res.code === 200) {
      message.success('删除成功')
      fetchDataSpaces()
    } else {
      message.error(res.msg || '删除失败')
    }
  } catch (error) {
    message.error('删除失败')
  }
}

const handleMemberManage = (record) => {
  router.push({
    path: '/dataspace/member',
    query: { spaceId: record.fId, spaceName: record.fSpaceName }
  })
}

const handleJoinApply = (record) => {
  Object.assign(joinForm, {
    spaceId: record.fId,
    spaceName: record.fSpaceName,
    organizationId: '',
    organizationName: '',
    applyReason: ''
  })
  fetchOrganizations()
  joinVisible.value = true
}

const onJoinOrgChange = (orgId) => {
  const org = orgList.value.find(o => o.fId === orgId)
  if (org) {
    joinForm.organizationName = org.fOrgName
  }
}

const handleJoinSubmit = async () => {
  if (!joinForm.organizationId) {
    message.warning('请选择机构')
    return
  }
  joinLoading.value = true
  try {
    const res = await dataspaceApi.addMember({
      spaceId: joinForm.spaceId,
      organizationId: joinForm.organizationId,
      organizationName: joinForm.organizationName,
      role: 2,
      applyReason: joinForm.applyReason
    })
    if (res.code === 200) {
      message.success('申请已提交，请等待空间管理员审批')
      joinVisible.value = false
    } else {
      message.error(res.msg || '申请失败')
    }
  } catch (error) {
    message.error('申请失败')
  } finally {
    joinLoading.value = false
  }
}

onMounted(() => {
  fetchDataSpaces()
})
</script>

<style scoped>
.page-wrapper {
  padding: 0;
}

/* ---- 页面标题区 ---- */
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 20px;
}

.header-left h2 {
  font-size: 20px;
  font-weight: 600;
  color: #1a1a1a;
  margin: 0 0 4px 0;
}

.header-left p {
  font-size: 13px;
  color: #8c8c8c;
  margin: 0;
}

.create-btn {
  border-radius: 8px !important;
  height: 38px !important;
  padding: 0 18px !important;
  font-weight: 500 !important;
}

/* ---- 搜索区域 ---- */
.search-card {
  background: #fff;
  border-radius: 12px;
  padding: 20px 24px;
  margin-bottom: 16px;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.04);
}

.search-form {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}

.search-form :deep(.ant-form-item) {
  margin-bottom: 0;
  margin-right: 0;
}

.search-form :deep(.ant-form-item-label > label) {
  font-size: 13px;
  color: #595959;
  font-weight: 500;
}

.search-form :deep(.ant-input),
.search-form :deep(.ant-select-selector) {
  border-radius: 8px !important;
  min-height: 36px;
}

.action-buttons {
  display: flex;
  gap: 8px;
}

.action-buttons :deep(.ant-btn) {
  border-radius: 8px !important;
  min-height: 36px;
}

/* ---- 表格区域 ---- */
.table-card {
  background: #fff;
  border-radius: 12px;
  padding: 20px 24px;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.04);
}

.table-card :deep(.ant-table) {
  border-radius: 8px;
}

.table-card :deep(.ant-table-thead > tr > th) {
  background: #fafafa;
  font-weight: 600;
  color: #333;
  font-size: 13px;
  padding: 14px 12px;
}

.table-card :deep(.ant-table-tbody > tr > td) {
  padding: 12px;
  font-size: 13px;
}

.table-card :deep(.ant-table-tbody > tr:hover > td) {
  background: #fafafa;
}

/* ---- 空间名称单元格 ---- */
.space-name-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}

.space-name {
  font-weight: 500;
  color: #333;
}

.public-badge {
  display: inline-block;
  padding: 1px 7px;
  border-radius: 10px;
  font-size: 11px;
  background: #e6f7ff;
  color: #1677ff;
  border: 1px solid #91caff;
}

/* ---- 状态标签 ---- */
.status-tag {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 11px;
  border-radius: 12px;
  font-size: 12px;
  font-weight: 500;
}

.status-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
}

.status-0 {
  background: #fffbe6;
  color: #d48806;
  border: 1px solid #ffe58f;
}
.status-0 .status-dot { background: #d48806; }

.status-1 {
  background: #f6ffed;
  color: #52c41a;
  border: 1px solid #b7eb8f;
}
.status-1 .status-dot { background: #52c41a; }

.status-2 {
  background: #fff2f0;
  color: #ff4d4f;
  border: 1px solid #ffccc7;
}
.status-2 .status-dot { background: #ff4d4f; }

.status-3 {
  background: #fafafa;
  color: #8c8c8c;
  border: 1px solid #d9d9d9;
}
.status-3 .status-dot { background: #8c8c8c; }

/* ---- 操作按钮组 ---- */
.action-group {
  display: flex;
  justify-content: center;
}

.action-group :deep(.ant-btn-link) {
  padding: 0 4px;
  font-size: 12px;
}

/* ---- 详情弹窗 ---- */
.detail-content {
  padding: 8px 0;
}

.detail-header {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-bottom: 24px;
  padding-bottom: 20px;
  border-bottom: 1px solid #f5f5f5;
}

.detail-icon {
  width: 56px;
  height: 56px;
  border-radius: 14px;
  background: linear-gradient(135deg, #1677ff, #0958d9);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 26px;
  color: white;
  flex-shrink: 0;
}

.detail-title h3 {
  font-size: 18px;
  font-weight: 600;
  color: #1a1a1a;
  margin: 0 0 8px 0;
}

.detail-desc :deep(.ant-descriptions-item-label) {
  font-weight: 500;
  color: #666;
}
</style>
