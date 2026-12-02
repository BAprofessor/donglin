import axios from 'axios'
import { ElMessage } from 'element-plus'

const TOKEN_KEY = 'donglin_token'

const http = axios.create({
  baseURL: '/api',
  timeout: 15000
})

http.interceptors.request.use((config) => {
  const token = localStorage.getItem(TOKEN_KEY)
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

http.interceptors.response.use(
  (response) => {
    const body = response.data
    if (body && typeof body.code === 'number') {
      if (body.code === 0) {
        return body.data
      }
      const msg = body.traceId ? `${body.message} (TraceId: ${body.traceId})` : body.message
      ElMessage.error(msg || '请求失败')
      return Promise.reject(Object.assign(new Error(body.message || '请求失败'), { code: body.code, body }))
    }
    return body
  },
  (error) => {
    const status = error.response?.status
    const body = error.response?.data
    if (status === 401 || body?.code === 40101) {
      localStorage.removeItem(TOKEN_KEY)
      window.dispatchEvent(new Event('donglin-unauthorized'))
    }
    const serverMsg = body?.message || error.message || '网络异常'
    const traceTip = body?.traceId ? ` [TraceId: ${body.traceId}]` : ''
    ElMessage.error(`${serverMsg}${traceTip}`)
    return Promise.reject(Object.assign(new Error(serverMsg), { code: body?.code, status, body }))
  }
)

export default http
export { TOKEN_KEY }
