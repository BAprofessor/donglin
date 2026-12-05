<template>
  <div class="auth-page">
    <div class="auth-backdrop">
      <div class="orb orb-one"></div>
      <div class="orb orb-two"></div>
    </div>

    <div class="auth-shell">
      <!-- 左侧品牌展示 -->
      <section class="brand-panel">
        <div class="brand-top">
          <div class="brand-logo">
            <span class="ping-ball"></span>
            <span>动邻乒乓</span>
          </div>
          <span class="city-pill">{{ venue ? `${venue.city} · 实时在线订场` : '城市精品乒乓球俱乐部' }}</span>
        </div>

        <div class="brand-copy">
          <h1>约上球友，<br />挥拍开局每一场热爱。</h1>
          <p class="brand-desc">
            {{ venue ? `${venue.name}（${venue.address}）` : '专业级比赛球台与共享发球机，支持连场预约、同水平约球及满场候补。' }}
          </p>
        </div>

        <div class="feature-list">
          <div class="feature-item">
            <div class="feature-icon"><el-icon><Calendar /></el-icon></div>
            <div>
              <strong>灵活连场选台</strong>
              <span>半小时颗粒度自由连订，支持同步加购共享发球机</span>
            </div>
          </div>
          <div class="feature-item">
            <div class="feature-icon"><el-icon><Trophy /></el-icon></div>
            <div>
              <strong>同水平积分约球</strong>
              <span>按乒协业余积分匹配对手，单双打拼台不成局自动退费</span>
            </div>
          </div>
          <div class="feature-item">
            <div class="feature-icon"><el-icon><Clock /></el-icon></div>
            <div>
              <strong>满场智能候补</strong>
              <span>黄金时段满台一键排队，有人退订自动按序递补成单</span>
            </div>
          </div>
        </div>
      </section>

      <!-- 右侧登录/注册表单 -->
      <section class="form-panel">
        <div class="mode-switch">
          <button
            type="button"
            class="mode-btn"
            :class="{ active: mode === 'login' }"
            @click="switchMode('login')"
          >
            账号登录
          </button>
          <button
            type="button"
            class="mode-btn"
            :class="{ active: mode === 'register' }"
            @click="switchMode('register')"
          >
            新用户注册
          </button>
        </div>

        <div v-if="mode === 'login'" class="form-wrap">
          <div class="form-head">
            <h2>欢迎回来</h2>
            <p>输入用户名和密码进入球馆</p>
          </div>

          <el-form
            ref="loginFormRef"
            :model="loginForm"
            :rules="loginRules"
            label-position="top"
            size="large"
            @submit.prevent="handleLogin"
          >
            <el-form-item label="用户名" prop="username">
              <el-input
                v-model="loginForm.username"
                placeholder="请输入用户名"
                prefix-icon="User"
                clearable
              />
            </el-form-item>

            <el-form-item label="密码" prop="password">
              <el-input
                v-model="loginForm.password"
                type="password"
                placeholder="请输入登录密码"
                prefix-icon="Lock"
                show-password
                @keyup.enter="handleLogin"
              />
            </el-form-item>

            <el-button
              type="primary"
              class="submit-btn"
              :loading="authState.loading"
              @click="handleLogin"
            >
              立即登录
            </el-button>
          </el-form>

          <div class="switch-tip">
            还没有账号？
            <a href="javascript:;" @click="switchMode('register')">去注册一个</a>
          </div>
        </div>

        <div v-else class="form-wrap">
          <div class="form-head">
            <h2>创建球友账号</h2>
            <p>填写入馆基本信息，注册即可开始订场约球</p>
          </div>

          <el-form
            ref="registerFormRef"
            :model="registerForm"
            :rules="registerRules"
            label-position="top"
            size="large"
            @submit.prevent="handleRegister"
          >
            <el-form-item label="手机号" prop="phone">
              <el-input
                v-model="registerForm.phone"
                placeholder="请输入 11 位手机号"
                prefix-icon="Phone"
                maxlength="11"
                clearable
              />
            </el-form-item>

            <el-form-item label="用户名" prop="username">
              <el-input
                v-model="registerForm.username"
                placeholder="3~32 位字母、数字或下划线"
                prefix-icon="User"
                clearable
              />
            </el-form-item>

            <el-form-item label="球友昵称（选填）" prop="nickname">
              <el-input
                v-model="registerForm.nickname"
                placeholder="展示给其他球友的昵称，默认同用户名"
                prefix-icon="Star"
                clearable
              />
            </el-form-item>

            <el-form-item label="登录密码" prop="password">
              <el-input
                v-model="registerForm.password"
                type="password"
                placeholder="请设置 6~32 位密码"
                prefix-icon="Lock"
                show-password
              />
            </el-form-item>

            <el-form-item label="确认密码" prop="confirmPassword">
              <el-input
                v-model="registerForm.confirmPassword"
                type="password"
                placeholder="请再次输入密码"
                prefix-icon="Key"
                show-password
                @keyup.enter="handleRegister"
              />
            </el-form-item>

            <el-button
              type="primary"
              class="submit-btn"
              :loading="authState.loading"
              @click="handleRegister"
            >
              注册并进入球馆
            </el-button>
          </el-form>

          <div class="switch-tip">
            已有账号？
            <a href="javascript:;" @click="switchMode('login')">返回登录</a>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { authState, loginWithCredentials, registerAccount } from '../stores/auth'

defineProps({
  venue: {
    type: Object,
    default: null
  }
})

const emit = defineEmits(['authenticated'])

const mode = ref('login')
const loginFormRef = ref(null)
const registerFormRef = ref(null)

const loginForm = reactive({
  username: '',
  password: ''
})

const registerForm = reactive({
  phone: '',
  username: '',
  nickname: '',
  password: '',
  confirmPassword: ''
})

const loginRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

const validateConfirmPwd = (_rule, value, callback) => {
  if (!value) {
    callback(new Error('请再次输入密码'))
  } else if (value !== registerForm.password) {
    callback(new Error('两次输入的密码不一致'))
  } else {
    callback()
  }
}

const registerRules = {
  phone: [
    { required: true, message: '请输入手机号', trigger: 'blur' },
    { pattern: /^1[3-9]\d{9}$/, message: '请输入有效的 11 位中国大陆手机号', trigger: 'blur' }
  ],
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { pattern: /^[a-zA-Z0-9_]{3,32}$/, message: '用户名需为 3~32 位字母、数字或下划线', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请设置登录密码', trigger: 'blur' },
    { min: 6, max: 32, message: '密码长度需在 6~32 位之间', trigger: 'blur' }
  ],
  confirmPassword: [{ validator: validateConfirmPwd, trigger: 'blur' }]
}

function switchMode(nextMode) {
  mode.value = nextMode
}

async function handleLogin() {
  if (!loginFormRef.value) return
  const valid = await loginFormRef.value.validate().catch(() => false)
  if (!valid) return

  await loginWithCredentials(loginForm.username.trim(), loginForm.password)
  ElMessage.success(`欢迎回来，${authState.user?.nickname || loginForm.username}`)
  emit('authenticated')
}

async function handleRegister() {
  if (!registerFormRef.value) return
  const valid = await registerFormRef.value.validate().catch(() => false)
  if (!valid) return

  await registerAccount({
    phone: registerForm.phone.trim(),
    username: registerForm.username.trim(),
    nickname: registerForm.nickname.trim(),
    password: registerForm.password
  })
  ElMessage.success('注册成功，已自动为您登录')
  emit('authenticated')
}
</script>

<style scoped>
.auth-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 28px 20px;
  position: relative;
  overflow: hidden;
  background: #0b1220;
}

.auth-backdrop {
  position: absolute;
  inset: 0;
  pointer-events: none;
}

.orb {
  position: absolute;
  border-radius: 999px;
  filter: blur(80px);
  opacity: 0.45;
}

.orb-one {
  width: 520px;
  height: 520px;
  top: -160px;
  left: -120px;
  background: radial-gradient(circle, #2563eb 0%, transparent 70%);
}

.orb-two {
  width: 480px;
  height: 480px;
  bottom: -140px;
  right: -100px;
  background: radial-gradient(circle, #f97316 0%, transparent 70%);
}

.auth-shell {
  position: relative;
  z-index: 1;
  width: 100%;
  max-width: 1040px;
  display: grid;
  grid-template-columns: 1.08fr 0.92fr;
  background: rgba(255, 255, 255, 0.98);
  border-radius: 24px;
  overflow: hidden;
  box-shadow: 0 28px 70px rgba(0, 0, 0, 0.35);
}

.brand-panel {
  background: linear-gradient(145deg, #0f172a 0%, #172554 58%, #1e293b 100%);
  color: #f8fafc;
  padding: 44px 40px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 32px;
}

.brand-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.brand-logo {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  font-size: 20px;
  font-weight: 800;
  letter-spacing: 0.02em;
}

.ping-ball {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  background: linear-gradient(135deg, #fb923c, #f97316);
  box-shadow: 0 0 16px rgba(249, 115, 22, 0.75);
}

.city-pill {
  font-size: 12px;
  padding: 5px 12px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.1);
  border: 1px solid rgba(255, 255, 255, 0.16);
  color: #cbd5e1;
}

.brand-copy h1 {
  margin: 0 0 14px;
  font-size: 32px;
  line-height: 1.28;
  font-weight: 800;
  letter-spacing: -0.02em;
}

.brand-desc {
  margin: 0;
  font-size: 14px;
  line-height: 1.65;
  color: #94a3b8;
}

.feature-list {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.feature-item {
  display: flex;
  align-items: flex-start;
  gap: 14px;
  padding: 13px 15px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.08);
}

.feature-icon {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  background: rgba(249, 115, 22, 0.18);
  color: #fb923c;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 18px;
  flex-shrink: 0;
}

.feature-item strong {
  display: block;
  font-size: 14px;
  color: #f8fafc;
  margin-bottom: 3px;
}

.feature-item span {
  font-size: 12px;
  color: #94a3b8;
  line-height: 1.45;
}

.form-panel {
  padding: 40px 42px;
  display: flex;
  flex-direction: column;
  justify-content: center;
  background: #ffffff;
}

.mode-switch {
  display: inline-grid;
  grid-template-columns: 1fr 1fr;
  background: #f1f5f9;
  padding: 4px;
  border-radius: 12px;
  margin-bottom: 26px;
}

.mode-btn {
  border: none;
  background: transparent;
  padding: 10px 16px;
  border-radius: 9px;
  font-size: 14px;
  font-weight: 600;
  color: #64748b;
  cursor: pointer;
  transition: all 0.2s ease;
}

.mode-btn.active {
  background: #ffffff;
  color: #0f172a;
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.08);
}

.form-head {
  margin-bottom: 22px;
}

.form-head h2 {
  margin: 0 0 6px;
  font-size: 24px;
  font-weight: 800;
  color: #0f172a;
}

.form-head p {
  margin: 0;
  font-size: 13px;
  color: #64748b;
}

.submit-btn {
  width: 100%;
  height: 44px;
  margin-top: 8px;
  font-size: 15px;
  font-weight: 600;
  border: none;
  background: linear-gradient(135deg, #2563eb 0%, #1d4ed8 100%);
  box-shadow: 0 8px 20px rgba(37, 99, 235, 0.24);
}

.submit-btn:hover {
  opacity: 0.95;
}

.switch-tip {
  margin-top: 20px;
  text-align: center;
  font-size: 13px;
  color: #64748b;
}

.switch-tip a {
  color: #2563eb;
  font-weight: 600;
  text-decoration: none;
}

.switch-tip a:hover {
  text-decoration: underline;
}

@media (max-width: 860px) {
  .auth-shell {
    grid-template-columns: 1fr;
  }
  .brand-panel {
    padding: 28px 24px;
  }
  .form-panel {
    padding: 28px 24px;
  }
}
</style>
