import http from './http'

export const authApi = {
  login: (username, password) => http.post('/auth/login', { username, password }),
  register: (payload) => http.post('/auth/register', payload),
  me: () => http.get('/auth/me'),
  updateProfile: (payload) => http.put('/auth/profile', payload),
  changePassword: (payload) => http.post('/auth/password', payload),
  logout: () => http.post('/auth/logout')
}

export const venueApi = {
  list: () => http.get('/venues'),
  detail: (venueId) => http.get(`/venues/${venueId}`)
}

export const slotApi = {
  grid: (venueId, date) => http.get('/slots/grid', { params: { venueId, date } }),
  availableExact: (params) => http.get('/slots/available/exact', { params }),
  availableWindow: (params) => http.get('/slots/available/window', { params })
}

export const bookingApi = {
  create: (requestId, venueId, slotIds) => http.post('/bookings', { requestId, venueId, slotIds }),
  status: (requestId, venueId) => http.get(`/bookings/status/${requestId}`, { params: { venueId } }),
  my: () => http.get('/bookings/my'),
  detail: (orderId) => http.get(`/bookings/${orderId}`),
  pay: (orderId) => http.post(`/bookings/${orderId}/pay`),
  cancel: (orderId) => http.post(`/bookings/${orderId}/cancel`)
}

export const matchApi = {
  list: (params) => http.get('/matchplay/rooms', { params }),
  detail: (roomId) => http.get(`/matchplay/rooms/${roomId}`),
  create: (payload) => http.post('/matchplay/rooms', payload),
  join: (roomId) => http.post(`/matchplay/rooms/${roomId}/join`)
}

export const waitlistApi = {
  join: (requestId, slotId) => http.post('/waitlist', { requestId, slotId }),
  cancel: (waitlistId) => http.post(`/waitlist/${waitlistId}/cancel`),
  my: () => http.get('/waitlist/my'),
  rank: (slotId) => http.get(`/waitlist/rank/${slotId}`)
}

export const adminApi = {
  dashboard: (venueId = 1, date) => http.get('/admin/dashboard', { params: { venueId, date } }),
  orders: (params) => http.get('/admin/orders', { params }),
  orderDetail: (orderId) => http.get(`/admin/orders/${orderId}`),
  cancelOrder: (orderId) => http.post(`/admin/orders/${orderId}/cancel`),
  tables: (venueId = 1, date) => http.get('/admin/tables', { params: { venueId, date } }),
  updateTable: (tableId, payload) => http.put(`/admin/tables/${tableId}`, payload),
  generateSlots: (venueId, date, markGoldenHoursHot = true) =>
    http.post('/admin/slots/generate', null, { params: { venueId, date, markGoldenHoursHot } }),
  slotGrid: (venueId = 1, date) => http.get('/admin/slots/grid', { params: { venueId, date } }),
  updateSlot: (slotId, payload) => http.put(`/admin/slots/${slotId}`, payload),
  users: (keyword) => http.get('/admin/users', { params: { keyword } }),
  updateUser: (userId, payload) => http.put(`/admin/users/${userId}`, payload),
  deleteUser: (userId) => http.delete(`/admin/users/${userId}`)
}
