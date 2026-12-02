import { reactive } from 'vue'
import { authApi } from '../api/donglin'
import { TOKEN_KEY } from '../api/http'

export const DEMO_USERS = [
  { username: 'alice', nickname: '直拍横打小王', elo: 1650, credit: 110 },
  { username: 'bob', nickname: '弧圈机器老李', elo: 1700, credit: 120 },
  { username: 'carol', nickname: '削球防守小陈', elo: 1400, credit: 100 },
  { username: 'dave', nickname: '长胶怪球手老赵', elo: 1850, credit: 105 },
  { username: 'eve', nickname: '反手拧拉小周', elo: 1600, credit: 115 }
]

export const authState = reactive({
  token: localStorage.getItem(TOKEN_KEY) || '',
  user: null,
  loading: false
})

export function clearAuth() {
  authState.token = ''
  authState.user = null
  localStorage.removeItem(TOKEN_KEY)
}

export async function loginWithCredentials(username, password) {
  authState.loading = true
  try {
    const res = await authApi.login(username, password)
    authState.token = res.token
    localStorage.setItem(TOKEN_KEY, res.token)
    await refreshMe()
    return res
  } finally {
    authState.loading = false
  }
}

export async function refreshMe() {
  if (!authState.token) {
    authState.user = null
    return null
  }
  try {
    const me = await authApi.me()
    authState.user = me
    return me
  } catch {
    clearAuth()
    return null
  }
}

export async function logoutUser() {
  try {
    if (authState.token) {
      await authApi.logout()
    }
  } finally {
    clearAuth()
  }
}

if (typeof window !== 'undefined') {
  window.addEventListener('donglin-unauthorized', () => {
    clearAuth()
  })
}
