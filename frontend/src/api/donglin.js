import http from './http'

export const authApi = {
  login: (username, password) => http.post('/auth/login', { username, password }),
  me: () => http.get('/auth/me'),
  logout: () => http.post('/auth/logout')
}

export const venueApi = {
  list: () => http.get('/venues'),
  detail: (venueId) => http.get(`/venues/${venueId}`)
}

export const slotApi = {
  grid: (venueId, date) => http.get('/slots/grid', { params: { venueId, date } }),
  generate: (venueId, date, markGoldenHoursHot = true) =>
    http.post('/slots/generate', null, { params: { venueId, date, markGoldenHoursHot } }),
  availableExact: (params) => http.get('/slots/available/exact', { params }),
  availableWindow: (params) => http.get('/slots/available/window', { params }),
  timeline: (venueId, date) => http.get('/slots/timeline', { params: { venueId, date } })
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
