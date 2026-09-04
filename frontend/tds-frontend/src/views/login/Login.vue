<template>
  <div class="login-wrapper">
    <!-- 左侧品牌区域 -->
    <div class="login-brand">
      <div class="brand-content">
        <div class="brand-logo">
          <div class="logo-icon">
            <svg viewBox="0 0 48 48" fill="none" xmlns="http://www.w3.org/2000/svg">
              <rect width="48" height="48" rx="12" fill="white" fill-opacity="0.15"/>
              <path d="M24 6L42 16V32L24 42L6 32V16L24 6Z" stroke="white" stroke-width="2" stroke-linejoin="round"/>
              <path d="M24 24L42 16M24 24V42M24 24L6 16" stroke="white" stroke-width="1.5" stroke-opacity="0.5" stroke-linejoin="round"/>
              <circle cx="24" cy="24" r="8" stroke="white" stroke-width="2"/>
              <path d="M20 24l3 3 5-6" stroke="white" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
          </div>
        </div>
        <h1 class="brand-title">可信数据空间</h1>
        <p class="brand-subtitle">Trust Data Space</p>
        <p class="brand-desc">构建安全、可控、可追溯的数据流通体系<br/>赋能数字经济高质量发展</p>

        <div class="brand-stats">
          <div class="stat-item">
            <span class="stat-value">99.9%</span>
            <span class="stat-label">系统可用性</span>
          </div>
          <div class="stat-divider"></div>
          <div class="stat-item">
            <span class="stat-value">AES-256</span>
            <span class="stat-label">加密标准</span>
          </div>
          <div class="stat-divider"></div>
          <div class="stat-item">
            <span class="stat-value">7×24</span>
            <span class="stat-label">全天候服务</span>
          </div>
        </div>
      </div>

      <!-- 装饰元素 -->
      <div class="decoration-shape shape-1"></div>
      <div class="decoration-shape shape-2"></div>
      <div class="decoration-ring"></div>
    </div>

    <!-- 右侧登录表单 -->
    <div class="login-form-area">
      <div class="form-container">
        <div class="form-header">
          <h2>欢迎回来</h2>
          <p>请登录您的账户以继续</p>
        </div>

        <a-form
          :model="formData"
          :rules="rules"
          ref="formRef"
          @finish="handleLogin"
          layout="vertical"
          class="login-form"
        >
          <a-form-item name="username" label="用户名">
            <a-input
              v-model:value="formData.username"
              placeholder="请输入用户名"
              size="large"
              :bordered="false"
              class="custom-input"
            >
              <template #prefix>
                <UserOutlined class="input-icon" />
              </template>
            </a-input>
          </a-form-item>

          <a-form-item name="password" label="密码">
            <a-input-password
              v-model:value="formData.password"
              placeholder="请输入密码"
              size="large"
              :bordered="false"
              class="custom-input"
            >
              <template #prefix>
                <LockOutlined class="input-icon" />
              </template>
            </a-input-password>
          </a-form-item>

          <a-form-item>
            <a-button
              type="primary"
              html-type="submit"
              size="large"
              block
              :loading="loading"
              class="submit-btn"
            >
              {{ loading ? '登录中...' : '登 录' }}
            </a-button>
          </a-form-item>
        </a-form>

        <div class="login-footer">
          <p>默认账号：admin / admin</p>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { UserOutlined, LockOutlined } from '@ant-design/icons-vue'
import organizationApi from '@/api/organization'

const router = useRouter()
const formRef = ref(null)
const loading = ref(false)

const formData = reactive({
  username: '',
  password: ''
})

const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

const handleLogin = async () => {
  loading.value = true
  try {
    const res = await organizationApi.login(formData.username, formData.password)
    if (res.code === 200) {
      localStorage.setItem('token', res.data.token)
      localStorage.setItem('refreshToken', res.data.refreshToken)
      localStorage.setItem('userInfo', JSON.stringify({
        userId: res.data.userId,
        username: res.data.username,
        realName: res.data.realName,
        orgId: res.data.orgId,
        userType: res.data.userType
      }))
      message.success('登录成功')
      router.push('/')
    } else {
      message.error(res.msg || '登录失败')
    }
  } catch (error) {
    message.error('登录失败：' + (error.message || '网络错误'))
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-wrapper {
  display: flex;
  min-height: 100vh;
  background: #f5f7fa;
}

/* ---- 左侧品牌区域 ---- */
.login-brand {
  flex: 1;
  background: linear-gradient(135deg, #0d2137 0%, #15507a 50%, #1a6b9c 100%);
  display: flex;
  align-items: center;
  justify-content: center;
  position: relative;
  overflow: hidden;
  padding: 60px;
}

.brand-content {
  position: relative;
  z-index: 2;
  color: white;
  max-width: 500px;
}

.brand-logo {
  margin-bottom: 36px;
}

.logo-icon {
  width: 76px;
  height: 76px;
  animation: float 6s ease-in-out infinite;
}

@keyframes float {
  0%, 100% { transform: translateY(0); }
  50% { transform: translateY(-12px); }
}

.brand-title {
  font-size: 38px;
  font-weight: 700;
  margin: 0 0 12px 0;
  letter-spacing: -0.5px;
  background: linear-gradient(to right, #ffffff, #c5e4f5);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  background-clip: text;
}

.brand-subtitle {
  font-size: 17px;
  color: rgba(255, 255, 255, 0.65);
  margin: 0 0 28px 0;
  font-weight: 400;
  letter-spacing: 1.5px;
  text-transform: uppercase;
}

.brand-desc {
  font-size: 15px;
  line-height: 1.85;
  color: rgba(255, 255, 255, 0.72);
  margin: 0 0 44px 0;
}

/* 统计数据展示 */
.brand-stats {
  display: flex;
  align-items: center;
  gap: 20px;
  background: rgba(255, 255, 255, 0.08);
  backdrop-filter: blur(10px);
  padding: 18px 24px;
  border-radius: 14px;
  border: 1px solid rgba(255, 255, 255, 0.10);
}

.stat-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  flex: 1;
}

.stat-value {
  font-size: 18px;
  font-weight: 700;
  color: #fff;
}

.stat-label {
  font-size: 11px;
  color: rgba(255, 255, 255, 0.6);
  white-space: nowrap;
}

.stat-divider {
  width: 1px;
  height: 32px;
  background: rgba(255, 255, 255, 0.15);
}

/* 装饰元素 */
.decoration-shape {
  position: absolute;
  opacity: 0.08;
}

.shape-1 {
  width: 500px;
  height: 500px;
  top: -150px;
  right: -120px;
  background: radial-gradient(circle, rgba(26, 107, 156, 0.4) 0%, transparent 70%);
  border-radius: 50%;
}

.shape-2 {
  width: 360px;
  height: 360px;
  bottom: -100px;
  left: -100px;
  background: radial-gradient(circle, rgba(21, 80, 122, 0.35) 0%, transparent 70%);
  border-radius: 50%;
}

.decoration-ring {
  position: absolute;
  top: 50%;
  right: 15%;
  transform: translateY(-50%);
  width: 280px;
  height: 280px;
  border: 1px solid rgba(255, 255, 255, 0.06);
  border-radius: 50%;
  animation: ring-pulse 10s ease-in-out infinite;
}

.decoration-ring::before {
  content: '';
  position: absolute;
  inset: 30px;
  border: 1px solid rgba(255, 255, 255, 0.04);
  border-radius: 50%;
}

@keyframes ring-pulse {
  0%, 100% { transform: translateY(-50%) scale(1); opacity: 0.4; }
  50% { transform: translateY(-50%) scale(1.05); opacity: 0.7; }
}

/* ---- 右侧登录区域 ---- */
.login-form-area {
  width: 520px;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40px;
  background: white;
}

.form-container {
  width: 100%;
  max-width: 380px;
}

.form-header {
  margin-bottom: 36px;
}

.form-header h2 {
  font-size: 26px;
  font-weight: 700;
  color: #0d2137;
  margin: 0 0 8px 0;
}

.form-header p {
  font-size: 14px;
  color: #8c8c8c;
  margin: 0;
}

.login-form :deep(.ant-form-item-label > label) {
  font-size: 13px;
  font-weight: 500;
  color: #595959;
  height: auto;
  padding-bottom: 6px;
}

.custom-input {
  background: #f7f8fa !important;
  border-radius: 10px !important;
  padding: 10px 14px !important;
  transition: all 0.25s ease !important;
}

.custom-input:hover,
.custom-input:focus-within {
  background: #fff !important;
  box-shadow: 0 0 0 2px rgba(22, 119, 255, 0.15) !important;
}

.input-icon {
  color: #bfbfbf !important;
  font-size: 16px;
}

.submit-btn {
  height: 48px !important;
  border-radius: 10px !important;
  font-size: 15px !important;
  font-weight: 600 !important;
  background: linear-gradient(135deg, #1677ff 0%, #0958d9 100%) !important;
  border: none !important;
  box-shadow: 0 4px 14px rgba(22, 119, 255, 0.35) !important;
  transition: all 0.3s ease !important;
  margin-top: 8px;
}

.submit-btn:hover:not(:disabled) {
  transform: translateY(-1px);
  box-shadow: 0 6px 20px rgba(22, 119, 255, 0.45) !important;
}

.login-footer {
  text-align: center;
  margin-top: 28px;
  padding-top: 20px;
  border-top: 1px solid #f0f0f0;
}

.login-footer p {
  font-size: 12px;
  color: #bfbfbf;
  margin: 0;
}

/* ---- 响应式适配 ---- */
@media (max-width: 960px) {
  .login-brand {
    display: none;
  }

  .login-form-area {
    width: 100%;
  }
}
</style>
