<template>
  <a-config-provider :locale="zhCN">
    <!-- 登录页直接显示 -->
    <router-view v-if="route.path === '/login'" />

    <!-- 登录后布局 -->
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
              <rect width="32" height="32" rx="8" fill="#1677ff"/>
              <path d="M16 7L25 12.5V23.5L16 29L7 23.5V12.5L16 7Z" stroke="white" stroke-width="1.5" stroke-linejoin="round"/>
              <path d="M16 16L25 12.5M16 16V29M16 16L7 12.5" stroke="white" stroke-width="1.5" stroke-linejoin="round"/>
              <circle cx="16" cy="16" r="2.5" fill="white"/>
            </svg>
          </div>
          <div class="logo-icon-small" v-else>
            <svg viewBox="0 0 32 32" fill="none" xmlns="http://www.w3.org/2000/svg">
              <rect width="32" height="32" rx="8" fill="#1677ff"/>
              <circle cx="16" cy="16" r="6" stroke="white" stroke-width="2"/>
            </svg>
          </div>
          <span class="logo-text" v-if="!collapsed">Datar连接器</span>
        </div>

        <a-menu
          v-model:selectedKeys="selectedKeys"
          v-model:openKeys="openKeys"
          mode="inline"
          @click="handleMenuClick"
          class="sidebar-menu"
          v-if="!menuLoading"
        >
          <a-sub-menu v-for="group in menuGroups" :key="group.key">
            <template #icon>
              <component :is="getGroupIcon(group.icon)" />
            </template>
            <template #title>{{ group.label }}</template>
            <a-menu-item v-for="item in group.children" :key="item.key">
              {{ item.label }}
            </a-menu-item>
          </a-sub-menu>
        </a-menu>
        <div v-else class="menu-loading">
          <a-spin size="small" />
        </div>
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
                  {{ (userInfo.realName || userInfo.username || 'U').charAt(0).toUpperCase() }}
                </a-avatar>
                <span class="user-name">{{ userInfo.realName || userInfo.username }}</span>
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
import { ref, watch, onMounted, computed, reactive } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { message } from 'ant-design-vue'
import zhCN from 'ant-design-vue/es/locale/zh_CN'
import {
  FileTextOutlined,
  ShoppingCartOutlined,
  DatabaseOutlined,
  CloudServerOutlined,
  CloudOutlined,
  FolderOutlined,
  AppstoreOutlined,
  ApiOutlined,
  CloseOutlined,
  UserOutlined,
  MonitorOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  HomeOutlined,
  BellOutlined,
  DownOutlined,
  LogoutOutlined
} from '@ant-design/icons-vue'
import menuApi from '@/api/menu'
import organizationApi from '@/api/organization'

const router = useRouter()
const route = useRoute()

const collapsed = ref(false)
const userInfo = reactive({
  username: '',
  realName: ''
})

const selectedKeys = ref([])
const openKeys = ref([])
const activeTab = ref('')
const visitedTabs = ref([])
const menuLoading = ref(true)
const menuGroups = ref([])

const iconMap = {
  'FileTextOutlined': FileTextOutlined,
  'ShoppingCartOutlined': ShoppingCartOutlined,
  'DatabaseOutlined': DatabaseOutlined,
  'CloudServerOutlined': CloudServerOutlined,
  'CloudOutlined': CloudOutlined,
  'FolderOutlined': FolderOutlined,
  'AppstoreOutlined': AppstoreOutlined,
  'ApiOutlined': ApiOutlined,
  'CloseOutlined': CloseOutlined,
  'UserOutlined': UserOutlined,
  'MonitorOutlined': MonitorOutlined
}

const getIcon = (iconName) => iconMap[iconName] || FileTextOutlined
const getGroupIcon = (iconName) => iconMap[iconName] || CloudServerOutlined

// 当前菜单名称
const currentMenu = computed(() => {
  const found = findMenuItem(route.path)
  return found?.item?.label || ''
})

// 默认菜单（API失败时的兜底）
const defaultMenuGroups = [
  {
    key: 'g1',
    label: '数据资源',
    icon: 'CloudServerOutlined',
    children: [
      { key: '/datasource', label: '数据源', icon: 'CloudServerOutlined' },
      { key: '/catalog', label: '资源目录', icon: 'FolderOutlined' },
      { key: '/product', label: '数据产品', icon: 'AppstoreOutlined' }
    ]
  },
  {
    key: 'g2',
    label: '交易管理',
    icon: 'ShoppingCartOutlined',
    children: [
      { key: '/order', label: '交易订单', icon: 'ShoppingCartOutlined' }
    ]
  },
  {
    key: 'g3',
    label: '数据空间',
    icon: 'CloudOutlined',
    children: [
      { key: '/dataspace', label: '数据空间', icon: 'CloudOutlined' }
    ]
  },
  {
    key: 'g4',
    label: '系统管理',
    icon: 'UserOutlined',
    children: [
      { key: '/user', label: '用户管理', icon: 'UserOutlined' },
      { key: '/role', label: '角色管理', icon: 'ApiOutlined' }
    ]
  }
]

// Datar前端有效的路由路径
const validPaths = ['/datasource', '/catalog', '/product', '/order', '/user', '/role', '/dataspace']

// 折叠侧边栏
const toggleCollapse = () => {
  collapsed.value = !collapsed.value
}

const handleCollapse = (val) => {
  collapsed.value = val
}

// 加载菜单
const loadMenus = async () => {
  try {
    const res = await menuApi.getMenuTree()
    if (res.code === 200 && res.data && res.data.length > 0) {
      menuGroups.value = res.data
        .filter(group => group.fMenuType === 1)
        .map(group => ({
          key: group.fId,
          label: group.fMenuName,
          icon: group.fIcon,
          children: (group.children || [])
            .filter(menu => menu.fMenuType === 2 && validPaths.includes(menu.fPath))
            .map(menu => ({
              key: menu.fPath,
              label: menu.fMenuName,
              icon: menu.fIcon,
              fId: menu.fId
            }))
        }))
        .filter(group => group.children.length > 0)
    } else {
      menuGroups.value = defaultMenuGroups
    }
  } catch (error) {
    console.error('加载菜单失败:', error)
    menuGroups.value = defaultMenuGroups
  } finally {
    menuLoading.value = false
  }
}

// 加载用户信息
const loadUserInfo = () => {
  const stored = localStorage.getItem('userInfo')
  if (stored) {
    try {
      const info = JSON.parse(stored)
      userInfo.username = info.username || ''
      userInfo.realName = info.realName || ''
    } catch (e) {
      console.error('解析用户信息失败', e)
    }
  }
}

// 退出登录
const handleLogout = async () => {
  try {
    const stored = localStorage.getItem('userInfo')
    if (stored) {
      const info = JSON.parse(stored)
      if (info.userId) {
        await organizationApi.logout(info.userId)
      }
    }
  } catch (e) {
    console.error('登出失败', e)
  } finally {
    localStorage.removeItem('token')
    localStorage.removeItem('userInfo')
    message.success('已退出登录')
    router.push('/login')
  }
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

// 查找菜单项
const findMenuItem = (path) => {
  for (const group of menuGroups.value) {
    const item = group.children.find(child => child.key === path)
    if (item) {
      return { groupKey: group.key, item }
    }
  }
  return null
}

watch(
  () => route.path,
  (path) => {
    if (path === '/login') return

    selectedKeys.value = [path]

    const found = findMenuItem(path)
    if (found && !openKeys.value.includes(found.groupKey)) {
      openKeys.value.push(found.groupKey)
    }

    const existingTab = visitedTabs.value.find(tab => tab.key === path)
    if (!existingTab) {
      if (found) {
        visitedTabs.value.push({
          key: found.item.key,
          label: found.item.label,
          icon: found.item.icon
        })
      }
    }

    activeTab.value = path
  },
  { immediate: true }
)

onMounted(() => {
  loadUserInfo()
  loadMenus()
})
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
  margin: 2px 8px 2px 24px;
  border-radius: 8px;
  height: 40px;
  line-height: 40px;
}

.menu-loading {
  display: flex;
  justify-content: center;
  align-items: center;
  padding: 40px 0;
}

/* ---- 右侧内容区 ---- */
.content-layout {
  transition: margin-left 0.2s ease;
  margin-left: 250px;
  background: #f5f7fa;
  min-height: 100vh;
}

.content-layout.ant-layout-collapsed + .content-layout {
  margin-left: 80px;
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
  background: #e6f4ff;
  color: #1677ff;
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
  background: linear-gradient(135deg, #1677ff, #0958d9) !important;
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
  color: #1677ff;
}

.tab-item.active {
  background: #e6f4ff;
  color: #1677ff;
  font-weight: 500;
  border-color: #91caff;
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
  background: rgba(22, 119, 255, 0.15);
  color: #1677ff;
}

.tab-item.active .tab-close:hover {
  background: rgba(255, 255, 255, 0.5);
  color: #1677ff;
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
