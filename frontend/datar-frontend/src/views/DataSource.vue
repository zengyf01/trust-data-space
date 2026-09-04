<template>
  <div class="page-wrapper">
    <!-- 页面标题区 -->
    <div class="page-header">
      <div class="header-left">
        <h2>数据源管理</h2>
        <p>管理系统中的数据源连接配置</p>
      </div>
      <a-button type="primary" @click="showCreateModal" class="create-btn">
        <template #icon><PlusOutlined /></template>
        添加数据源
      </a-button>
    </div>

    <!-- 搜索区域 -->
    <div class="search-card">
      <a-form layout="inline" class="search-form">
        <a-form-item label="数据源名称">
          <a-input v-model:value="searchName" placeholder="请输入数据源名称" allow-clear />
        </a-form-item>
        <a-form-item label="类型">
          <a-select v-model:value="searchType" placeholder="选择类型" allow-clear style="width: 140px">
            <a-select-option value="MYSQL">MySQL</a-select-option>
            <a-select-option value="POSTGRESQL">PostgreSQL</a-select-option>
            <a-select-option value="SFTP">SFTP</a-select-option>
            <a-select-option value="HTTP">HTTP</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="状态">
          <a-select v-model:value="searchStatus" placeholder="选择状态" allow-clear style="width: 110px">
            <a-select-option :value="1">启用</a-select-option>
            <a-select-option :value="2">禁用</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="数据空间">
          <a-select v-model:value="searchSpaceId" placeholder="选择空间" allow-clear style="width: 180px">
            <a-select-option v-for="space in spaceList" :key="space.fId" :value="space.fId">
              {{ space.fSpaceName }}
            </a-select-option>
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
        :data-source="data"
        :loading="loading"
        :pagination="pagination"
        @change="handleTableChange"
        :scroll="{ x: 1000 }"
        row-key="fId"
        size="middle"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'fDataSourceType'">
            <span class="type-badge" :class="'type-' + record.fDataSourceType?.toLowerCase()">
              {{ record.fDataSourceType }}
            </span>
          </template>
          <template v-else-if="column.key === 'fStatus'">
            <span class="status-tag" :class="record.fStatus === 1 ? 'success' : 'error'">
              <span class="status-dot"></span>
              {{ record.fStatus === 1 ? '启用' : '禁用' }}
            </span>
          </template>
          <template v-else-if="column.key === 'action'">
            <div class="action-group">
              <a-button type="link" size="small" @click.stop="handleTest(record)">
                <ApiOutlined /> 测试
              </a-button>
              <a-button type="link" size="small" @click.stop="handleEdit(record)">
                <EditOutlined /> 编辑
              </a-button>
              <a-popconfirm title="确定删除该数据源？" ok-text="确定" cancel-text="取消" @confirm="handleDelete(record)">
                <a-button type="link" size="small" danger>
                  <DeleteOutlined /> 删除
                </a-button>
              </a-popconfirm>
            </div>
          </template>
        </template>
      </a-table>
    </div>

    <!-- 添加数据源模态框 -->
    <a-modal
      v-model:open="modalVisible"
      title="添加数据源"
      @ok="handleSubmit"
      @cancel="handleCancel"
      :confirmLoading="submitLoading"
      ok-text="提交"
      cancel-text="取消"
      width="560px"
    >
      <a-form ref="formRef" :model="formState" :rules="rules" :label-col="{ span: 6 }" :wrapper-col="{ span: 16 }">
        <a-form-item label="数据源编码" name="fDataSourceCode">
          <a-input v-model:value="formState.fDataSourceCode" placeholder="请输入数据源编码" />
        </a-form-item>
        <a-form-item label="数据源名称" name="fDataSourceName">
          <a-input v-model:value="formState.fDataSourceName" placeholder="请输入数据源名称" />
        </a-form-item>
        <a-form-item label="数据源类型" name="fDataSourceType">
          <a-select v-model:value="formState.fDataSourceType" placeholder="请选择数据源类型">
            <a-select-option value="MYSQL">MySQL</a-select-option>
            <a-select-option value="POSTGRESQL">PostgreSQL</a-select-option>
            <a-select-option value="SFTP">SFTP</a-select-option>
            <a-select-option value="HTTP">HTTP</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="主机地址" name="fHost">
          <a-input v-model:value="formState.fHost" placeholder="如：192.168.1.100:3306" />
        </a-form-item>
        <a-form-item label="用户名" name="fUsername">
          <a-input v-model:value="formState.fUsername" placeholder="请输入用户名" />
        </a-form-item>
        <a-form-item label="密码" name="fPassword">
          <a-input-password v-model:value="formState.fPassword" placeholder="请输入密码" />
        </a-form-item>
        <a-form-item label="数据空间" name="fSpaceId">
          <a-select v-model:value="formState.fSpaceId" placeholder="请选择数据空间" allow-clear>
            <a-select-option v-for="space in spaceList" :key="space.fId" :value="space.fId">
              {{ space.fSpaceName }}
            </a-select-option>
          </a-select>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 编辑数据源模态框 -->
    <a-modal
      v-model:open="editModalVisible"
      title="编辑数据源"
      @ok="handleEditSubmit"
      @cancel="handleEditCancel"
      :confirmLoading="submitLoading"
      ok-text="提交"
      cancel-text="取消"
      width="560px"
    >
      <a-form ref="editFormRef" :model="editFormState" :rules="rules" :label-col="{ span: 6 }" :wrapper-col="{ span: 16 }">
        <a-form-item label="数据源编码" name="fDataSourceCode">
          <a-input v-model:value="editFormState.fDataSourceCode" disabled />
        </a-form-item>
        <a-form-item label="数据源名称" name="fDataSourceName">
          <a-input v-model:value="editFormState.fDataSourceName" placeholder="请输入数据源名称" />
        </a-form-item>
        <a-form-item label="数据源类型" name="fDataSourceType">
          <a-select v-model:value="editFormState.fDataSourceType" disabled>
            <a-select-option value="MYSQL">MySQL</a-select-option>
            <a-select-option value="POSTGRESQL">PostgreSQL</a-select-option>
            <a-select-option value="SFTP">SFTP</a-select-option>
            <a-select-option value="HTTP">HTTP</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="主机地址" name="fHost">
          <a-input v-model:value="editFormState.fHost" placeholder="如：192.168.1.100:3306" />
        </a-form-item>
        <a-form-item label="用户名" name="fUsername">
          <a-input v-model:value="editFormState.fUsername" placeholder="请输入用户名" />
        </a-form-item>
        <a-form-item label="密码" name="fPassword">
          <a-input-password v-model:value="editFormState.fPassword" placeholder="请输入密码（不修改请留空）" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { message, Modal } from 'ant-design-vue'
import {
  PlusOutlined,
  SearchOutlined,
  ReloadOutlined,
  ApiOutlined,
  EditOutlined,
  DeleteOutlined
} from '@ant-design/icons-vue'
import datasourceApi from '@/api/datasource'
import dataspaceApi from '@/api/dataspace'

const loading = ref(false)
const submitLoading = ref(false)
const modalVisible = ref(false)
const editModalVisible = ref(false)
const formRef = ref(null)
const editFormRef = ref(null)

const data = ref([])
const pagination = reactive({ current: 1, pageSize: 20, total: 0, showSizeChanger: true, showQuickJumper: true })
const searchName = ref('')
const searchType = ref(null)
const searchStatus = ref(null)
const searchSpaceId = ref(null)
const spaceList = ref([])

const formState = reactive({
  fDataSourceCode: '',
  fDataSourceName: '',
  fDataSourceType: undefined,
  fHost: '',
  fUsername: '',
  fPassword: '',
  fSpaceId: ''
})

const editFormState = reactive({
  fId: '',
  fDataSourceCode: '',
  fDataSourceName: '',
  fDataSourceType: '',
  fHost: '',
  fUsername: '',
  fPassword: ''
})

const rules = {
  fDataSourceCode: [{ required: true, message: '请输入数据源编码', trigger: 'blur' }],
  fDataSourceName: [{ required: true, message: '请输入数据源名称', trigger: 'blur' }],
  fDataSourceType: [{ required: true, message: '请选择数据源类型', trigger: 'change' }],
  fHost: [{ required: true, message: '请输入主机地址', trigger: 'blur' }]
}

const columns = [
  { title: '编码', dataIndex: 'fDataSourceCode', key: 'fDataSourceCode', width: 150 },
  { title: '名称', dataIndex: 'fDataSourceName', key: 'fDataSourceName', width: 180 },
  { title: '类型', dataIndex: 'fDataSourceType', key: 'fDataSourceType', width: 120 },
  { title: '主机地址', dataIndex: 'fHost', key: 'fHost', ellipsis: true },
  { title: '状态', dataIndex: 'fStatus', key: 'fStatus', width: 90, align: 'center' },
  { title: '操作', key: 'action', width: 220, fixed: 'right' }
]

const loadData = async () => {
  loading.value = true
  try {
    const res = await datasourceApi.getPage({
      currentPage: pagination.current,
      pageSize: pagination.pageSize,
      dataSourceName: searchName.value || undefined,
      sourceType: searchType.value || undefined,
      status: searchStatus.value || undefined,
      spaceId: searchSpaceId.value || undefined
    })
    if (res.code === 200) {
      data.value = res.data.list || []
      pagination.total = res.data.pagination?.total || 0
    }
  } catch (error) {
    console.error('加载数据失败', error)
  } finally {
    loading.value = false
  }
}

const handleSearch = () => { pagination.current = 1; loadData() }
const handleReset = () => { searchName.value = ''; searchType.value = null; searchStatus.value = null; searchSpaceId.value = null; pagination.current = 1; loadData() }
const handleTableChange = (pag) => { pagination.current = pag.current; pagination.pageSize = pag.pageSize; loadData() }

const showCreateModal = () => {
  Object.assign(formState, { fDataSourceCode: '', fDataSourceName: '', fDataSourceType: undefined, fHost: '', fUsername: '', fPassword: '', fSpaceId: '' })
  modalVisible.value = true
}

const handleSubmit = async () => {
  try {
    await formRef.value.validate()
    submitLoading.value = true
    const res = await datasourceApi.create(formState)
    if (res.code === 200) {
      message.success('添加成功')
      modalVisible.value = false
      loadData()
    } else {
      message.error(res.msg || '添加失败')
    }
  } catch (error) {
    console.error('操作失败', error)
  } finally {
    submitLoading.value = false
  }
}

const handleCancel = () => {
  modalVisible.value = false
  formRef.value?.resetFields()
}

const handleTest = async (record) => {
  try {
    const res = await datasourceApi.test(record.fId)
    if (res.code === 200) {
      message.success('连接测试成功')
    } else {
      message.error(res.msg || '连接测试失败')
    }
  } catch (error) {
    message.error('连接测试失败')
  }
}

const handleEdit = (record) => {
  Object.assign(editFormState, {
    fId: record.fId,
    fDataSourceCode: record.fDataSourceCode,
    fDataSourceName: record.fDataSourceName,
    fDataSourceType: record.fDataSourceType,
    fHost: record.fHost,
    fUsername: record.fUsername || '',
    fPassword: ''
  })
  editModalVisible.value = true
}

const handleEditSubmit = async () => {
  try {
    await editFormRef.value.validate()
    submitLoading.value = true
    const updateData = {
      fDataSourceName: editFormState.fDataSourceName,
      fHost: editFormState.fHost,
      fUsername: editFormState.fUsername
    }
    if (editFormState.fPassword) {
      updateData.fPassword = editFormState.fPassword
    }
    const res = await datasourceApi.update(editFormState.fId, updateData)
    if (res.code === 200) {
      message.success('更新成功')
      editModalVisible.value = false
      loadData()
    } else {
      message.error(res.msg || '更新失败')
    }
  } catch (error) {
    console.error('操作失败', error)
  } finally {
    submitLoading.value = false
  }
}

const handleEditCancel = () => {
  editModalVisible.value = false
  editFormRef.value?.resetFields()
}

const handleDelete = async (record) => {
  try {
    const res = await datasourceApi.delete(record.fId)
    if (res.code === 200) {
      message.success('删除成功')
      loadData()
    } else {
      message.error(res.msg || '删除失败')
    }
  } catch (error) {
    message.error('删除失败')
  }
}

onMounted(() => { loadData(); fetchSpaceList() })

const fetchSpaceList = async () => {
  try {
    const res = await dataspaceApi.getDataSpacePage({ currentPage: 1, pageSize: 100 })
    if (res.code === 200) {
      spaceList.value = res.data.list || []
    }
  } catch (error) {
    console.error('获取数据空间列表失败', error)
  }
}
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

/* ---- 类型标签 ---- */
.type-badge {
  display: inline-block;
  padding: 2px 10px;
  border-radius: 10px;
  font-size: 12px;
  font-weight: 500;
}

.type-mysql {
  background: #e6f7ff;
  color: #1677ff;
  border: 1px solid #91caff;
}

.type-postgresql {
  background: #f6ffed;
  color: #52c41a;
  border: 1px solid #b7eb8f;
}

.type-sftp {
  background: #fffbe6;
  color: #d48806;
  border: 1px solid #ffe58f;
}

.type-http {
  background: #f9f0ff;
  color: #722ed1;
  border: 1px solid #d3adf7;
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

.status-tag.success {
  background: #f6ffed;
  color: #52c41a;
  border: 1px solid #b7eb8f;
}

.status-tag.success .status-dot {
  background: #52c41a;
}

.status-tag.error {
  background: #fff2f0;
  color: #ff4d4f;
  border: 1px solid #ffccc7;
}

.status-tag.error .status-dot {
  background: #ff4d4f;
}

/* ---- 操作按钮组 ---- */
.action-group {
  display: flex;
  gap: 4px;
}

.action-group :deep(.ant-btn-link) {
  padding: 0 4px;
  font-size: 12px;
}
</style>
