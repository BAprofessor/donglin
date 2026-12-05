<template>
  <header class="app-header">
    <div class="header-inner">
      <div class="brand-area">
        <div class="brand-mark">
          <span class="ball-dot"></span>
        </div>
        <div>
          <div class="brand-name">动邻乒乓</div>
          <div class="brand-sub">
            {{ venue ? `${venue.name} · ${venue.city} (${formatTime(venue.openTime)}-${formatTime(venue.closeTime)})` : '城市乒乓球馆在线预订平台' }}
          </div>
        </div>
      </div>

      <nav class="nav-pills" aria-label="主导航">
        <template v-if="isAdminUser && activeSpace === 'admin'">
          <span class="admin-badge">
            <el-icon><Monitor /></el-icon>
            球馆管理后台
          </span>
          <button
            type="button"
            class="nav-pill switch-space"
            @click="$emit('switch-space', 'player')"
          >
            切换球友订场视图
          </button>
        </template>

        <template v-else>
          <button
            type="button"
            class="nav-pill"
            :class="{ active: activeTab === 'booking' }"
            @click="$emit('change-tab', 'booking')"
          >
            订场选台
          </button>
          <button
            type="button"
            class="nav-pill"
            :class="{ active: activeTab === 'matchplay' }"
            @click="$emit('change-tab', 'matchplay')"
          >
            约球大厅
          </button>
          <button
            type="button"
            class="nav-pill"
            :class="{ active: activeTab === 'orders' }"
            @click="$emit('change-tab', 'orders')"
          >
            我的订单
          </button>
          <button
            v-if="isAdminUser"
            type="button"
            class="nav-pill switch-space"
            @click="$emit('switch-space', 'admin')"
          >
            返回管理后台
          </button>
        </template>
      </nav>

      <div class="user-area">
        <el-dropdown trigger="click" @command="handleMenuCommand">
          <button type="button" class="profile-trigger">
            <el-avatar :size="32" class="user-avatar">
              {{ avatarText }}
            </el-avatar>
            <div class="user-meta">
              <span class="user-nick">{{ authState.user?.nickname || authState.user?.username }}</span>
              <span class="user-sub">
                {{ isAdminUser ? '管理员' : `积分 ${authState.user?.eloScore ?? 1500}` }}
              </span>
            </div>
            <el-icon class="caret-icon"><ArrowDown /></el-icon>
          </button>

          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="profile">
                <el-icon><User /></el-icon>
                <span>个人中心</span>
              </el-dropdown-item>
              <el-dropdown-item divided command="logout">
                <el-icon><SwitchButton /></el-icon>
                <span>退出登录</span>
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </div>
  </header>
</template>

<script setup>
import { computed } from 'vue'
import { ElMessage } from 'element-plus'
import { authState, isAdminUser, logoutUser } from '../stores/auth'

defineProps({
  venue: {
    type: Object,
    default: null
  },
  activeTab: {
    type: String,
    default: 'booking'
  },
  activeSpace: {
    type: String,
    default: 'player'
  }
})

const emit = defineEmits(['change-tab', 'switch-space', 'open-profile', 'logged-out'])

const avatarText = computed(() => {
  const name = authState.user?.nickname || authState.user?.username || '球'
  return String(name).slice(0, 1).toUpperCase()
})

function formatTime(t) {
  return t ? String(t).slice(0, 5) : ''
}

async function handleMenuCommand(cmd) {
  if (cmd === 'profile') {
    emit('open-profile')
    return
  }
  if (cmd === 'logout') {
    await logoutUser()
    ElMessage.info('已安全退出登录')
    emit('logged-out')
  }
}
</script>

<style scoped>
.app-header {
  position: sticky;
  top: 0;
  z-index: 40;
  background: rgba(255, 255, 255, 0.88);
  backdrop-filter: blur(14px);
  border-bottom: 1px solid var(--dl-line);
}

.header-inner {
  max-width: 1380px;
  margin: 0 auto;
  padding: 12px 24px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  flex-wrap: wrap;
}

.brand-area {
  display: flex;
  align-items: center;
  gap: 12px;
}

.brand-mark {
  width: 38px;
  height: 38px;
  border-radius: 12px;
  background: linear-gradient(135deg, #0f172a 0%, #1e3a8a 100%);
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 6px 14px rgba(15, 23, 42, 0.16);
}

.ball-dot {
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: linear-gradient(135deg, #fb923c, #f97316);
  box-shadow: 0 0 10px rgba(249, 115, 22, 0.7);
}

.brand-name {
  font-size: 17px;
  font-weight: 800;
  color: var(--dl-ink);
  letter-spacing: 0.01em;
}

.brand-sub {
  font-size: 12px;
  color: var(--dl-muted);
  margin-top: 1px;
}

.nav-pills {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 4px;
  background: #f1f5f9;
  border-radius: 14px;
  flex-wrap: wrap;
}

.nav-pill {
  border: none;
  background: transparent;
  padding: 8px 18px;
  border-radius: 10px;
  font-size: 14px;
  font-weight: 600;
  color: var(--dl-muted);
  cursor: pointer;
  transition: all 0.18s ease;
}

.nav-pill:hover {
  color: var(--dl-ink);
}

.nav-pill.active {
  background: #ffffff;
  color: var(--dl-blue);
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.08);
}

.nav-pill.switch-space {
  color: #ea580c;
  background: #fff7ed;
}

.nav-pill.switch-space:hover {
  background: #ffedd5;
}

.admin-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 14px;
  border-radius: 10px;
  background: #0f172a;
  color: #ffffff;
  font-size: 13px;
  font-weight: 600;
}

.profile-trigger {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  padding: 5px 12px 5px 6px;
  border-radius: 999px;
  border: 1px solid var(--dl-line);
  background: #ffffff;
  cursor: pointer;
  transition: border-color 0.2s ease, box-shadow 0.2s ease;
}

.profile-trigger:hover {
  border-color: #cbd5e1;
  box-shadow: 0 4px 12px rgba(15, 23, 42, 0.06);
}

.user-avatar {
  background: linear-gradient(135deg, #2563eb, #1d4ed8);
  color: #ffffff;
  font-weight: 700;
}

.user-meta {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  line-height: 1.25;
}

.user-nick {
  font-size: 13px;
  font-weight: 700;
  color: var(--dl-ink);
}

.user-sub {
  font-size: 11px;
  color: var(--dl-muted);
}

.caret-icon {
  color: var(--dl-muted);
  font-size: 12px;
}
</style>
