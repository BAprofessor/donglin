export const formatTime = (t) => (t ? String(t).slice(0, 5) : '')

export const formatDateTime = (dt) => (dt ? String(dt).replace('T', ' ').slice(0, 16) : '')

export const formatMoney = (v) => `¥${Number(v || 0).toFixed(2)}`

export function formatLocalDate(d) {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

export function defaultTomorrow() {
  const d = new Date()
  d.setDate(d.getDate() + 1)
  return formatLocalDate(d)
}

export const makeReqId = (prefix) => `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`

export async function withLoading(loadingRef, fn) {
  loadingRef.value = true
  try {
    return await fn()
  } finally {
    loadingRef.value = false
  }
}

export const PHONE_RULE = {
  pattern: /^1[3-9]\d{9}$/,
  message: '请输入有效的 11 位中国大陆手机号',
  trigger: 'blur'
}

export const confirmPwdValidator = (getPwd, emptyMsg = '请再次输入密码', diffMsg = '两次输入的密码不一致') =>
  (_rule, value, cb) => {
    if (!value) cb(new Error(emptyMsg))
    else if (value !== getPwd()) cb(new Error(diffMsg))
    else cb()
  }

export const ORDER_TYPE_LABELS = { FULL_RENT: '整租预订', MATCH_PLAY: '积分约球', WAITLIST_TURN: '候补转正' }
export const ORDER_STATUS_LABELS = {
  PENDING_PAYMENT: '待支付', MATCHING_PAID: '拼台中', BOOKED: '已预订',
  TIMEOUT_CLOSED: '超时关闭', USER_CANCELLED: '已退订', UNFILLED_CANCELLED: '未成局退款', COMPLETED: '已完成'
}
export const WAITLIST_STATUS_LABELS = { WAITING: '排队中', FULFILLED: '已转正', EXPIRED: '已过期', CANCELLED: '已取消' }
export const TABLE_TYPE_LABELS = { VIP_RAINBOW: '彩虹 VIP 台', ROBOT: '共享发球机', NORMAL_TRAIN: '普通训练台' }
export const ROOM_STATUS_LABELS = { MATCHING: '拼台中', FORMED: '已成局', UNFILLED_CANCELLED: '未成局已取消', USER_CANCELLED: '已取消' }

export const orderTypeLabel = (t) => ORDER_TYPE_LABELS[t] || t
export const orderStatusLabel = (s) => ORDER_STATUS_LABELS[s] || s
export const tableTypeLabel = (t) => TABLE_TYPE_LABELS[t] || '普通训练台'
export const waitlistStatusLabel = (s) => WAITLIST_STATUS_LABELS[s] || s
export const roomStatusLabel = (s) => ROOM_STATUS_LABELS[s] || s

export const orderStatusTag = (s) =>
  s === 'BOOKED' || s === 'COMPLETED' ? 'success' : s === 'PENDING_PAYMENT' || s === 'MATCHING_PAID' ? 'warning' : 'info'

export const canCancelOrder = (s) =>
  s === 'PENDING_PAYMENT' || s === 'BOOKED' || s === 'MATCHING_PAID'
