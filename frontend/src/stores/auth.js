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

async function authenticate(requestFn) {
  authState.loading = true
  try {
    const res = await requestFn()
    authState.token = res.token
    localStorage.setItem(TOKEN_KEY, res.token)
    await refreshMe()
    return res
  } finally {
    authState.loading = false
  }
}

export const loginWithCredentials = (username, password) => authenticate(() => authApi.login(username, password))
export const registerAccount = (payload) => authenticate(() => authApi.register(payload))

export async function refreshMe() {
  if (!authState.token) {
    authState.user = null
    return null
  }
  authState.initializing = true
  try {
    return (authState.user = await authApi.me())
  } catch {
    clearAuth()
    return null
  } finally {
    authState.initializing = false
  }
}

export async function logoutUser() {
  try {
    if (authState.token) await authApi.logout()
  } finally {
    clearAuth()
  }
}

if (typeof window !== 'undefined') {
  window.addEventListener('donglin-unauthorized', clearAuth)
}
