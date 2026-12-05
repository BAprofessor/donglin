<template>
  <el-drawer
    v-model="visible"
    title="个人中心"
    size="420px"
    destroy-on-close
  >
    <div v-if="authState.user" class="profile-drawer">
      <!-- 运动身份概览卡 -->
      <div class="identity-card">
        <div class="id-top">
          <div class="id-main">
            <el-avatar :size="48" class="id-avatar">
              {{ (authState.user.nickname || authState.user.username || '球').slice(0, 1).toUpperCase() }}
            </el-avatar>
            <div>
              <div class="id-name">
                <strong>{{ authState.user.nickname }}</strong>
                <el-tag size="small" :type="authState.user.role === 'ADMIN' ? 'danger' : 'primary'" effect="light">
                  {{ authState.user.role === 'ADMIN' ? '球馆管理员' : '注册球友' }}
                </el-tag>
              </div>
              <div class="id-sub">@{{ authState.user.username }} · {{ authState.user.phone }}</div>
            </div>
          </div>
        </div>

        <div class="stat-grid">
          <div class="stat-box">
            <span class="stat-label">业余积分</span>
            <strong class="stat-val">{{ authState.user.eloScore }}</strong>
          </div>
          <div class="stat-box">
            <span class="stat-label">守约信用</span>
            <strong class="stat-val">{{ authState.user.creditScore }}</strong>
          </div>
          <div class="stat-box">
            <span class="stat-label">账户余额</span>
            <strong class="stat-val money">¥{{ Number(authState.user.balance || 0).toFixed(2) }}</strong>
          </div>
        </div>
      </div>

      <!-- 切换标签 -->
      <el-tabs v-model="activeSection" class="profile-tabs">
        <el-tab-pane label="基本资料" name="info">
          <el-form
            ref="profileFormRef"
            :model="profileForm"
            :rules="profileRules"
            label-position="top"
          >
            <el-form-item label="用户名（不可修改）">
              <el-input :model-value="authState.user.username" disabled />
            </el-form-item>
            <el-form-item label="球友昵称" prop="nickname">
              <el-input v-model="profileForm.nickname" maxlength="32" placeholder="请输入昵称" />
            </el-form-item>
            <el-form-item label="手机号码" prop="phone">
              <el-input v-model="profileForm.phone" maxlength="11" placeholder="请输入 11 位手机号" />
            </el-form-item>
            <el-button type="primary" :loading="savingProfile" style="width: 100%" @click="saveProfile">
              保存资料修改
            </el-button>
          </el-form>
        </el-tab-pane>

        <el-tab-pane label="修改密码" name="password">
          <el-form
            ref="passwordFormRef"
            :model="passwordForm"
            :rules="passwordRules"
            label-position="top"
          >
            <el-form-item label="原密码" prop="oldPassword">
              <el-input
                v-model="passwordForm.oldPassword"
                type="password"
                show-password
                placeholder="请输入当前密码"
              />
            </el-form-item>
            <el-form-item label="新密码" prop="newPassword">
              <el-input
                v-model="passwordForm.newPassword"
                type="password"
                show-password
                placeholder="请设置 6~32 位新密码"
              />
            </el-form-item>
            <el-form-item label="确认新密码" prop="confirmPassword">
              <el-input
                v-model="passwordForm.confirmPassword"
                type="password"
                show-password
                placeholder="请再次输入新密码"
              />
            </el-form-item>
            <el-button type="primary" :loading="savingPassword" style="width: 100%" @click="savePassword">
              确认更改密码
            </el-button>
          </el-form>
        </el-tab-pane>
      </el-tabs>

      <div class="drawer-footer">
        <el-button type="danger" plain style="width: 100%" @click="handleLogout">
          <el-icon><SwitchButton /></el-icon>
          退出当前账号
        </el-button>
      </div>
    </div>
  </el-drawer>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { authApi } from '../api/donglin'
import { authState, logoutUser, refreshMe } from '../stores/auth'

const props = defineProps({
  modelValue: {
    type: Boolean,
    default: false
  }
})

const emit = defineEmits(['update:modelValue', 'logged-out'])

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

const activeSection = ref('info')
const savingProfile = ref(false)
const savingPassword = ref(false)
const profileFormRef = ref(null)
const passwordFormRef = ref(null)

const profileForm = reactive({
  nickname: '',
  phone: ''
})

const passwordForm = reactive({
  oldPassword: '',
  newPassword: '',
  confirmPassword: ''
})

const profileRules = {
  nickname: [{ required: true, message: '请输入昵称', trigger: 'blur' }],
  phone: [
    { required: true, message: '请输入手机号', trigger: 'blur' },
    { pattern: /^1[3-9]\d{9}$/, message: '请输入有效的 11 位手机号', trigger: 'blur' }
  ]
}

const validateNewConfirm = (_rule, value, callback) => {
  if (!value) {
    callback(new Error('请再次输入新密码'))
  } else if (value !== passwordForm.newPassword) {
    callback(new Error('两次输入的新密码不一致'))
  } else {
    callback()
  }
}

const passwordRules = {
  oldPassword: [{ required: true, message: '请输入原密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 6, max: 32, message: '新密码需在 6~32 位之间', trigger: 'blur' }
  ],
  confirmPassword: [{ validator: validateNewConfirm, trigger: 'blur' }]
}

watch(
  () => props.modelValue,
  (opened) => {
    if (opened && authState.user) {
      activeSection.value = 'info'
      profileForm.nickname = authState.user.nickname || ''
      profileForm.phone = authState.user.phone || ''
      passwordForm.oldPassword = ''
      passwordForm.newPassword = ''
      passwordForm.confirmPassword = ''
      refreshMe()
    }
  }
)

async function saveProfile() {
  if (!profileFormRef.value) return
  const valid = await profileFormRef.value.validate().catch(() => false)
  if (!valid) return

  savingProfile.value = true
  try {
    await authApi.updateProfile({
      nickname: profileForm.nickname.trim(),
      phone: profileForm.phone.trim()
    })
    await refreshMe()
    ElMessage.success('个人资料已更新')
  } finally {
    savingProfile.value = false
  }
}

async function savePassword() {
  if (!passwordFormRef.value) return
  const valid = await passwordFormRef.value.validate().catch(() => false)
  if (!valid) return

  savingPassword.value = true
  try {
    await authApi.changePassword({
      oldPassword: passwordForm.oldPassword,
      newPassword: passwordForm.newPassword
    })
    passwordForm.oldPassword = ''
    passwordForm.newPassword = ''
    passwordForm.confirmPassword = ''
    ElMessage.success('密码修改成功，下次登录请使用新密码')
  } finally {
    savingPassword.value = false
  }
}

async function handleLogout() {
  visible.value = false
  await logoutUser()
  ElMessage.info('已退出登录')
  emit('logged-out')
}
</script>

<style scoped>
.profile-drawer {
  display: flex;
  flex-direction: column;
  gap: 20px;
  height: 100%;
}

.identity-card {
  background: linear-gradient(145deg, #0f172a 0%, #1e3a8a 100%);
  color: #ffffff;
  border-radius: 18px;
  padding: 20px;
  box-shadow: 0 12px 26px rgba(15, 23, 42, 0.18);
}

.id-main {
  display: flex;
  align-items: center;
  gap: 14px;
}

.id-avatar {
  background: linear-gradient(135deg, #fb923c, #f97316);
  color: #ffffff;
  font-size: 20px;
  font-weight: 800;
}

.id-name {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 17px;
}

.id-sub {
  font-size: 12px;
  color: #cbd5e1;
  margin-top: 4px;
}

.stat-grid {
  margin-top: 18px;
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}

.stat-box {
  background: rgba(255, 255, 255, 0.1);
  border-radius: 12px;
  padding: 10px 12px;
}

.stat-label {
  display: block;
  font-size: 11px;
  color: #cbd5e1;
  margin-bottom: 4px;
}

.stat-val {
  font-size: 17px;
  font-weight: 700;
}

.stat-val.money {
  color: #fde047;
}

.profile-tabs {
  flex: 1;
}

.drawer-footer {
  margin-top: auto;
  padding-top: 12px;
  border-top: 1px solid #f1f5f9;
}
</style>
