<template>
  <a-config-provider :locale="zhCN">
    <!-- 登录页面不需要主布局 -->
    <router-view v-if="route.path === '/login'" />

    <!-- 业务页面使用主布局 -->
    <a-layout v-else class="main-layout">
      <!-- 侧边栏 -->
      <a-layout-sider
        :collapsed="collapsed"
        collapsible
        theme="light"
        width="250"
        :trigger="null"
        class="sidebar"
        @collapse="handleCollapse"
      >
        <div class="sidebar-logo">
          <div class="logo-icon" v-if="!collapsed">
            <svg viewBox="0 0 32 32" fill="none" xmlns="http://www.w3.org/2000/svg">
              <rect width="32" height="32" rx="8" fill="#00acc1"/>
              <path d="M6 14h20M6 18h20" stroke="white" stroke-width="2" stroke-linecap="round"/>
              <circle cx="16" cy="11" r="3" fill="white" fill-opacity="0.4"/>
              <circle cx="16" cy="16" r="4" fill="white"/>
              <circle cx="16" cy="21" r="3" fill="white" fill-opacity="0.4"/>
              <path d="M12 11l4-4 4 4M12 21l4 4 4-4" stroke="white" stroke-width="1.2" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
          </div>
          <div class="logo-icon-small" v-else>
            <svg viewBox="0 0 32 32" fill="none" xmlns="http://www.w3.org/2000/svg">
              <rect width="32" height="32" rx="8" fill="#00acc1"/>
              <circle cx="16" cy="16" r="5" stroke="white" stroke-width="2"/>
            </svg>
          </div>
          <span class="logo-text" v-if="!collapsed">DOS交付平台</span>
        </div>

        <a-menu
          v-model:selectedKeys="selectedKeys"
          v-model:openKeys="openKeys"
          mode="inline"
          @click="handleMenuClick"
          class="sidebar-menu"
        >
          <a-menu-item key="/sandbox">
            <template #icon><BankOutlined /></template>
            安全沙盒
          </a-menu-item>
          <a-menu-item key="/privacy">
            <template #icon><LockOutlined /></template>
            隐私计算
          </a-menu-item>
          <a-menu-item key="/datasources">
            <template #icon><DatabaseOutlined /></template>
            数据服务
          </a-menu-item>
          <a-sub-menu key="system">
            <template #icon><SettingOutlined /></template>
            <template #title>系统管理</template>
            <a-menu-item key="/user">
              <template #icon><UserOutlined /></template>
              用户管理
            </a-menu-item>
            <a-menu-item key="/node">
              <template #icon><ClusterOutlined /></template>
              节点管理
            </a-menu-item>
            <a-menu-item key="/ray-cluster">
              <template #icon><CloudServerOutlined /></template>
              集群管理
            </a-menu-item>
            <a-menu-item key="/strategy">
              <template #icon><SettingOutlined /></template>
              策略配置
            </a-menu-item>
          </a-sub-menu>
        </a-menu>
      </a-layout-sider>

      <!-- 右侧内容区 -->
      <a-layout class="content-layout">
        <!-- 顶栏 -->
        <a-layout-header class="top-header">
          <div class="header-left">
            <button class="collapse-btn" @click="toggleCollapse">
              <MenuUnfoldOutlined v-if="collapsed" />
              <MenuFoldOutlined v-else />
            </button>
            <a-breadcrumb class="breadcrumb">
              <a-breadcrumb-item>
                <HomeOutlined /> 首页
              </a-breadcrumb-item>
              <a-breadcrumb-item v-if="currentMenu">{{ currentMenu }}</a-breadcrumb-item>
            </a-breadcrumb>
          </div>

          <div class="header-right">
            <div class="header-action">
              <a-badge :count="3" dot>
                <BellOutlined class="action-icon" />
              </a-badge>
            </div>
            <a-dropdown>
              <div class="user-info">
                <a-avatar :size="32" class="user-avatar">
                  {{ (userInfo.username || 'U').charAt(0).toUpperCase() }}
                </a-avatar>
                <span class="user-name">{{ userInfo.username || '用户' }}</span>
                <DownOutlined class="dropdown-arrow" />
              </div>
              <template #overlay>
                <a-menu>
                  <a-menu-item key="profile">
                    <UserOutlined /> 个人中心
                  </a-menu-item>
                  <a-menu-divider />
                  <a-menu-item key="logout" @click="handleLogout">
                    <LogoutOutlined /> 退出登录
                  </a-menu-item>
                </a-menu>
              </template>
            </a-dropdown>
          </div>
        </a-layout-header>

        <!-- 标签页导航 -->
        <div v-if="visitedTabs.length > 0" class="tab-bar">
          <div class="tab-container">
            <div
              v-for="tab in visitedTabs"
              :key="tab.key"
              :class="['tab-item', { active: activeTab === tab.key }]"
              @click="handleTabChange(tab.key)"
            >
              <span class="tab-label">{{ tab.label }}</span>
              <span class="tab-close" @click.stop="removeTab(tab.key)">
                <CloseOutlined />
              </span>
            </div>
          </div>
        </div>

        <!-- 主内容区 -->
        <a-layout-content class="main-content">
          <router-view v-slot="{ Component }">
            <transition name="page-fade" mode="out-in">
              <component :is="Component" />
            </transition>
          </router-view>
        </a-layout-content>
      </a-layout>
    </a-layout>
  </a-config-provider>
</template>

<script setup>
import { ref, watch, computed } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import zhCN from 'ant-design-vue/es/locale/zh_CN'
import {
  DatabaseOutlined,
  BankOutlined,
  CloudServerOutlined,
  SettingOutlined,
  CloseOutlined,
  ClusterOutlined,
  UserOutlined,
  LockOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  HomeOutlined,
  BellOutlined,
  DownOutlined,
  LogoutOutlined
} from '@ant-design/icons-vue'

const router = useRouter()
const route = useRoute()

const collapsed = ref(false)
const selectedKeys = ref([])
const openKeys = ref(['system'])
const activeTab = ref('')
const visitedTabs = ref([])
const userInfo = ref(JSON.parse(localStorage.getItem('dos_user') || '{}'))

// 当前菜单名称
const currentMenu = computed(() => {
  const found = findMenuItem(route.path)
  return found?.label || ''
})

const menuItems = [
  { key: '/sandbox', label: '安全沙盒', icon: 'BankOutlined', group: 'main' },
  { key: '/privacy', label: '隐私计算', icon: 'LockOutlined', group: 'main' },
  { key: '/datasources', label: '数据服务', icon: 'DatabaseOutlined', group: 'main' },
  { key: '/user', label: '用户管理', icon: 'UserOutlined', group: 'system' },
  { key: '/node', label: '节点管理', icon: 'ClusterOutlined', group: 'system' },
  { key: '/ray-cluster', label: '集群管理', icon: 'CloudServerOutlined', group: 'system' },
  { key: '/strategy', label: '策略配置', icon: 'SettingOutlined', group: 'system' }
]

// 折叠侧边栏
const toggleCollapse = () => {
  collapsed.value = !collapsed.value
}

const handleCollapse = (val) => {
  collapsed.value = val
}

const handleLogout = () => {
  localStorage.removeItem('dos_token')
  localStorage.removeItem('dos_user')
  router.push('/login')
}

const handleMenuClick = ({ key }) => {
  router.push(key)
}

const handleTabChange = (key) => {
  selectedKeys.value = [key]
  router.push(key)
}

const removeTab = (targetKey) => {
  const index = visitedTabs.value.findIndex(tab => tab.key === targetKey)
  if (index === -1) return

  visitedTabs.value.splice(index, 1)

  if (activeTab.value === targetKey) {
    if (visitedTabs.value.length > 0) {
      const newIndex = Math.min(index, visitedTabs.value.length - 1)
      const newTab = visitedTabs.value[newIndex]
      activeTab.value = newTab.key
      selectedKeys.value = [newTab.key]
      router.push(newTab.key)
    } else {
      activeTab.value = ''
      selectedKeys.value = []
    }
  }
}

const findMenuItem = (path) => {
  return menuItems.find(item => item.key === path)
}

watch(
  () => route.path,
  (path) => {
    if (path === '/login') return

    selectedKeys.value = [path]

    const found = findMenuItem(path)
    if (found) {
      if (!openKeys.value.includes(found.group)) {
        openKeys.value.push(found.group)
      }

      const existingTab = visitedTabs.value.find(tab => tab.key === path)
      if (!existingTab) {
        visitedTabs.value.push({
          key: found.key,
          label: found.label,
          icon: found.icon
        })
      }
    }

    activeTab.value = path
  },
  { immediate: true }
)
</script>

<style scoped>
.main-layout {
  min-height: 100vh;
}

/* ---- 侧边栏 ---- */
.sidebar {
  background: #fff !important;
  border-right: 1px solid #f0f0f0;
  box-shadow: 2px 0 8px rgba(0, 0, 0, 0.04);
  position: fixed;
  left: 0;
  top: 0;
  bottom: 0;
  z-index: 100;
  overflow: auto;
}

.sidebar-logo {
  height: 64px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 0 20px;
  border-bottom: 1px solid #f5f5f5;
  overflow: hidden;
}

.logo-icon svg,
.logo-icon-small svg {
  width: 32px;
  height: 32px;
  flex-shrink: 0;
}

.logo-text {
  font-size: 15px;
  font-weight: 600;
  color: #1a1a1a;
  white-space: nowrap;
}

.sidebar-menu {
  border-right: none !important;
  padding: 8px 0;
}

.sidebar-menu :deep(.ant-menu-submenu-title) {
  margin: 4px 8px;
  border-radius: 8px;
  height: 44px;
  line-height: 44px;
  font-weight: 500;
}

.sidebar-menu :deep(.ant-menu-item) {
  margin: 2px 8px;
  border-radius: 8px;
  height: 42px;
  line-height: 42px;
}

/* ---- 右侧内容区 ---- */
.content-layout {
  transition: margin-left 0.2s ease;
  margin-left: 250px;
  background: #f5f7fa;
  min-height: 100vh;
}

/* ---- 顶栏 ---- */
.top-header {
  background: #fff !important;
  padding: 0 24px !important;
  height: 60px !important;
  line-height: 60px !important;
  display: flex !important;
  align-items: center !important;
  justify-content: space-between !important;
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.06);
  position: sticky;
  top: 0;
  z-index: 99;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 16px;
}

.collapse-btn {
  width: 36px;
  height: 36px;
  border: none;
  background: #f5f5f5;
  border-radius: 8px;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #666;
  font-size: 16px;
  transition: all 0.2s;
}

.collapse-btn:hover {
  background: #e0f7fa;
  color: #00acc1;
}

.breadcrumb {
  font-size: 14px;
}

.header-right {
  display: flex;
  align-items: center;
  gap: 20px;
}

.header-action {
  cursor: pointer;
  padding: 8px;
  border-radius: 8px;
  transition: all 0.2s;
}

.header-action:hover {
  background: #f5f5f5;
}

.action-icon {
  font-size: 18px;
  color: #666;
}

.user-info {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  padding: 6px 12px;
  border-radius: 8px;
  transition: all 0.2s;
}

.user-info:hover {
  background: #f5f5f5;
}

.user-avatar {
  background: linear-gradient(135deg, #00acc1, #00838f) !important;
  font-weight: 600;
  font-size: 13px;
}

.user-name {
  font-size: 14px;
  color: #333;
  max-width: 100px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dropdown-arrow {
  font-size: 11px;
  color: #999;
}

/* ---- 标签页导航 ---- */
.tab-bar {
  background: #fff;
  border-bottom: 1px solid #f0f0f0;
  padding: 0 16px;
  height: 42px;
  display: flex;
  align-items: center;
}

.tab-container {
  display: flex;
  gap: 4px;
  overflow-x: auto;
  scrollbar-width: none;
}

.tab-container::-webkit-scrollbar {
  display: none;
}

.tab-item {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 14px;
  background: transparent;
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.2s ease;
  font-size: 13px;
  color: #666;
  white-space: nowrap;
  border: 1px solid transparent;
}

.tab-item:hover {
  background: #f5f5f5;
  color: #00acc1;
}

.tab-item.active {
  background: #e0f7fa;
  color: #00acc1;
  font-weight: 500;
  border-color: #80deea;
}

.tab-label {
  user-select: none;
}

.tab-close {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  border-radius: 4px;
  font-size: 10px;
  opacity: 0.5;
  transition: all 0.2s;
}

.tab-close:hover {
  opacity: 1;
  background: rgba(0, 172, 193, 0.15);
  color: #00acc1;
}

.tab-item.active .tab-close:hover {
  background: rgba(255, 255, 255, 0.5);
  color: #00acc1;
}

/* ---- 主内容区 ---- */
.main-content {
  padding: 20px;
  min-height: calc(100vh - 102px);
  background: #f5f7fa;
}

/* ---- 页面切换动画 ---- */
.page-fade-enter-active,
.page-fade-leave-active {
  transition: opacity 0.2s ease, transform 0.2s ease;
}

.page-fade-enter-from {
  opacity: 0;
  transform: translateY(8px);
}

.page-fade-leave-to {
  opacity: 0;
  transform: translateY(-8px);
}
</style>
