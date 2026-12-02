<template>
  <header class="topbar">
    <div class="topbar-inner">
      <div class="brand">
        <div class="brand-badge">乒</div>
        <div>
          <div class="brand-title">动邻 DongLin</div>
          <div class="brand-sub">
            {{ venue ? `${venue.name} · ${venue.city} (${formatTime(venue.openTime)}-${formatTime(venue.closeTime)})` : '城市乒乓球馆连场预订与智能约球平台' }}
          </div>
        </div>
      </div>

      <div class="topbar-actions">
        <el-link href="/swagger-ui.html" target="_blank" :underline="false" class="swagger-link">
          <el-icon><Document /></el-icon>
          <span>Swagger API</span>
        </el-link>

        <el-dropdown trigger="click" @command="handleDemoSwitch">
          <el-button type="warning" plain size="small">
            一键切换测试球友
            <el-icon class="el-icon--right"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item
                v-for="u in DEMO_USERS"
                :key="u.username"
                :command="u.username"
              >
                <div class="demo-user-item">
                  <strong>{{ u.nickname }}</strong>
                  <span class="demo-meta">{{ u.username }} · ELO {{ u.elo }} · 信用 {{ u.credit }}</span>
                </div>
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>

        <template v-if="authState.user">
          <div class="user-pill">
            <span class="user-name">{{ authState.user.nickname }}</span>
            <el-tag size="small" type="primary" effect="dark">ELO {{ authState.user.eloScore }}</el-tag>
            <el-tag size="small" type="success" effect="dark">信用 {{ authState.user.creditScore }}</el-tag>
            <span class="user-balance">¥{{ Number(authState.user.balance || 0).toFixed(2) }}</span>
            <el-button link type="info" size="small" @click="handleRefreshMe" title="刷新个人信息">
              <el-icon><Refresh /></el-icon>
            </el-button>
            <el-button link type="danger" size="small" @click="handleLogout">退出</el-button>
          </div>
        </template>
        <template v-else>
          <el-button type="primary" size="small" @click="loginVisible = true">账号登录</el-button>
        </template>
      </div>
    </div>

    <el-dialog v-model="loginVisible" title="球友登录" width="380px" destroy-on-close>
      <el-form :model="loginForm" label-width="70px" @submit.prevent="submitLogin">
        <el-form-item label="用户名">
          <el-input v-model="loginForm.username" placeholder="alice / bob / carol / dave / eve" />
        </el-form-item>
        <el-form-item label="密码">
          <el-input v-model="loginForm.password" type="password" show-password placeholder="默认演示密码 123456" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="loginVisible = false">取消</el-button>
        <el-button type="primary" :loading="authState.loading" @click="submitLogin">登录</el-button>
      </template>
    </el-dialog>
  </header>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { authState, DEMO_USERS, loginWithCredentials, logoutUser, refreshMe } from '../stores/auth'

defineProps({
  venue: {
    type: Object,
    default: null
  }
})

const emit = defineEmits(['user-changed'])

const loginVisible = ref(false)
const loginForm = reactive({
  username: 'alice',
  password: '123456'
})

function formatTime(t) {
  if (!t) return ''
  return String(t).slice(0, 5)
}

async function handleDemoSwitch(username) {
  await loginWithCredentials(username, '123456')
  ElMessage.success(`已切换为 ${authState.user?.nickname || username}`)
  emit('user-changed')
}

async function submitLogin() {
  if (!loginForm.username || !loginForm.password) {
    ElMessage.warning('请输入用户名和密码')
    return
  }
  await loginWithCredentials(loginForm.username.trim(), loginForm.password)
  loginVisible.value = false
  ElMessage.success('登录成功')
  emit('user-changed')
}

async function handleRefreshMe() {
  await refreshMe()
  ElMessage.success('账户状态已刷新')
}

async function handleLogout() {
  await logoutUser()
  ElMessage.info('已退出登录')
  emit('user-changed')
}
</script>

<style scoped>
.topbar {
  background: linear-gradient(135deg, #0f2942 0%, #173d63 100%);
  color: #ffffff;
  box-shadow: 0 2px 10px rgba(15, 41, 66, 0.22);
}

.topbar-inner {
  max-width: 1420px;
  margin: 0 auto;
  padding: 12px 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.brand {
  display: flex;
  align-items: center;
  gap: 12px;
}

.brand-badge {
  width: 38px;
  height: 38px;
  border-radius: 10px;
  background: linear-gradient(135deg, #f97316, #fb923c);
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 800;
  font-size: 19px;
  box-shadow: 0 2px 6px rgba(249, 115, 22, 0.45);
}

.brand-title {
  font-size: 18px;
  font-weight: 700;
  letter-spacing: 0.4px;
}

.brand-sub {
  font-size: 12px;
  color: #cbd5e1;
  margin-top: 2px;
}

.topbar-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.swagger-link {
  color: #e2e8f0 !important;
  font-size: 13px;
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.user-pill {
  background: rgba(255, 255, 255, 0.12);
  border: 1px solid rgba(255, 255, 255, 0.2);
  border-radius: 999px;
  padding: 5px 12px;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
}

.user-name {
  font-weight: 600;
}

.user-balance {
  color: #fde047;
  font-weight: 700;
}

.demo-user-item {
  display: flex;
  flex-direction: column;
  line-height: 1.35;
}

.demo-meta {
  font-size: 12px;
  color: #64748b;
}
</style>
