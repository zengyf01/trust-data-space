<template>
  <div class="login-wrapper">
    <!-- 左侧品牌区域 -->
    <div class="login-brand">
      <div class="brand-content">
        <div class="brand-logo">
          <div class="logo-icon">
            <svg viewBox="0 0 48 48" fill="none" xmlns="http://www.w3.org/2000/svg">
              <rect width="48" height="48" rx="12" fill="white" fill-opacity="0.15"/>
              <path d="M24 8L38 16V32L24 40L10 32V16L24 8Z" stroke="white" stroke-width="2" stroke-linejoin="round"/>
              <path d="M24 24L38 16M24 24V40M24 24L10 16" stroke="white" stroke-width="2" stroke-linejoin="round"/>
              <circle cx="24" cy="24" r="4" fill="white"/>
            </svg>
          </div>
        </div>
        <h1 class="brand-title">Datar 连接器</h1>
        <p class="brand-subtitle">Data Connector Platform</p>
        <p class="brand-desc">高效、安全的数据连接与集成解决方案<br/>助力企业数据资产化管理</p>

        <div class="brand-features">
          <div class="feature-item">
            <div class="feature-dot"></div>
            <span>多源数据接入</span>
          </div>
          <div class="feature-item">
            <div class="feature-dot"></div>
            <span>实时数据同步</span>
          </div>
          <div class="feature-item">
            <div class="feature-dot"></div>
            <span>安全传输加密</span>
          </div>
        </div>
      </div>

      <!-- 装饰元素 -->
      <div class="decoration-circle circle-1"></div>
      <div class="decoration-circle circle-2"></div>
      <div class="decoration-circle circle-3"></div>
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
          <p>默认账号：admin / admin123</p>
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
import axios from 'axios'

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
    const res = await axios.post('/api/tds/organization/uc/login?username=' + formData.username
      + '&password=' + formData.password + '&appId=DATAR')
    if (res.data.code === 200) {
      localStorage.setItem('token', res.data.data.token)
      localStorage.setItem('userInfo', JSON.stringify({
        userId: res.data.data.userId,
        username: res.data.data.username,
        realName: res.data.data.realName
      }))
      message.success('登录成功')
      router.push('/')
    } else {
      message.error(res.data.msg || '登录失败')
    }
  } catch (error) {
    message.error('登录失败：' + (error.response?.data?.msg || error.message || '网络错误'))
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
  background: linear-gradient(135deg, #1a1f36 0%, #2d3561 50%, #3d4a7c 100%);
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
  max-width: 480px;
}

.brand-logo {
  margin-bottom: 32px;
}

.logo-icon {
  width: 72px;
  height: 72px;
  animation: float 6s ease-in-out infinite;
}

@keyframes float {
  0%, 100% { transform: translateY(0); }
  50% { transform: translateY(-12px); }
}

.brand-title {
  font-size: 36px;
  font-weight: 700;
  margin: 0 0 12px 0;
  letter-spacing: -0.5px;
  background: linear-gradient(to right, #ffffff, #e0e7ff);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  background-clip: text;
}

.brand-subtitle {
  font-size: 16px;
  color: rgba(255, 255, 255, 0.7);
  margin: 0 0 28px 0;
  font-weight: 400;
  letter-spacing: 1px;
  text-transform: uppercase;
}

.brand-desc {
  font-size: 15px;
  line-height: 1.8;
  color: rgba(255, 255, 255, 0.75);
  margin: 0 0 40px 0;
}

.brand-features {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.feature-item {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 14px;
  color: rgba(255, 255, 255, 0.85);
}

.feature-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: linear-gradient(135deg, #667eea, #764ba2);
  box-shadow: 0 0 12px rgba(102, 126, 234, 0.5);
}

/* 装饰圆圈 */
.decoration-circle {
  position: absolute;
  border-radius: 50%;
  border: 1px solid rgba(255, 255, 255, 0.08);
}

.circle-1 {
  width: 400px;
  height: 400px;
  top: -100px;
  right: -80px;
  background: radial-gradient(circle, rgba(102, 126, 234, 0.15) 0%, transparent 70%);
}

.circle-2 {
  width: 300px;
  height: 300px;
  bottom: -60px;
  left: -60px;
  background: radial-gradient(circle, rgba(118, 75, 162, 0.12) 0%, transparent 70%);
}

.circle-3 {
  width: 180px;
  height: 180px;
  top: 50%;
  right: 20%;
  background: radial-gradient(circle, rgba(255, 255, 255, 0.05) 0%, transparent 70%);
  animation: pulse 8s ease-in-out infinite;
}

@keyframes pulse {
  0%, 100% { transform: scale(1); opacity: 0.5; }
  50% { transform: scale(1.1); opacity: 0.8; }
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
  color: #1a1f36;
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
