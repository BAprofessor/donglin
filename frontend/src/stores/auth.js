import { computed, reactive } from 'vue'
import { authApi } from '../api/donglin'
import { TOKEN_KEY } from '../api/http'

export const authState = reactive({
  token: localStorage.getItem(TOKEN_KEY) || '',
  user: null,
  loading: false,
  initializing: false
})

export const isAdminUser = computed(() => authState.user?.role === 'ADMIN')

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

export async function registerAccount(payload) {
  authState.loading = true
  try {
    const res = await authApi.register(payload)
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
  authState.initializing = true
  try {
    const me = await authApi.me()
    authState.user = me
    return me
  } catch {
    clearAuth()
    return null
  } finally {
    authState.initializing = false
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
