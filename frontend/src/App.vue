<template>
  <el-config-provider :locale="zhCn" :message="messageConfig">
    <div v-if="!authState.token" class="app-shell">
      <AuthView :venue="currentVenue" @authenticated="onAuthenticated" />
    </div>

    <div v-else class="app-shell">
      <AppHeader
        :venue="currentVenue"
        :active-tab="activeTab"
        :active-space="activeSpace"
        @change-tab="onChangeTab"
        @switch-space="onSwitchSpace"
        @open-profile="profileOpen = true"
        @logged-out="onLoggedOut"
      />

      <main class="page-wrap">
        <AdminConsoleView
          v-if="isAdminUser && activeSpace === 'admin'"
          :venue-id="venueId"
        />

        <template v-else>
          <BookingView
            v-show="activeTab === 'booking'"
            ref="bookingRef"
            :venue-id="venueId"
            @order-updated="onOrderUpdated"
            @create-match-with-slots="onCreateMatchWithSlots"
          />

          <MatchPlazaView
            v-show="activeTab === 'matchplay'"
            ref="matchRef"
            :venue-id="venueId"
            @room-changed="onRoomChanged"
          />

          <MyOrdersView
            v-if="activeTab === 'orders'"
            ref="ordersRef"
            @data-changed="onOrdersDataChanged"
          />
        </template>
      </main>

      <ProfileDrawer
        v-model="profileOpen"
        @logged-out="onLoggedOut"
      />
    </div>
  </el-config-provider>
</template>

<script setup>
import { nextTick, onMounted, ref } from 'vue'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import AppHeader from './components/AppHeader.vue'
import ProfileDrawer from './components/ProfileDrawer.vue'
import AuthView from './views/AuthView.vue'
import BookingView from './views/BookingView.vue'
import MatchPlazaView from './views/MatchPlazaView.vue'
import MyOrdersView from './views/MyOrdersView.vue'
import AdminConsoleView from './views/AdminConsoleView.vue'
import { venueApi } from './api/donglin'
import { authState, isAdminUser, refreshMe } from './stores/auth'

const venueId = ref(1)
const currentVenue = ref(null)
const activeTab = ref('booking')
const activeSpace = ref('player')
const profileOpen = ref(false)
const messageConfig = {
  offset: 78,
  grouping: true,
  max: 3
}

const bookingRef = ref(null)
const matchRef = ref(null)
const ordersRef = ref(null)

async function loadVenue() {
  try {
    const detail = await venueApi.detail(venueId.value)
    currentVenue.value = detail?.venue || null
  } catch {
    // 忽略初次加载失败
  }
}

function syncDefaultSpace() {
  activeSpace.value = isAdminUser.value ? 'admin' : 'player'
  activeTab.value = 'booking'
}

function onAuthenticated() {
  syncDefaultSpace()
  bookingRef.value?.loadGrid()
  matchRef.value?.loadRooms()
}

function onLoggedOut() {
  activeSpace.value = 'player'
  activeTab.value = 'booking'
  profileOpen.value = false
}

function onChangeTab(tab) {
  activeTab.value = tab
  if (tab === 'booking') bookingRef.value?.loadGrid()
  if (tab === 'matchplay') matchRef.value?.loadRooms()
  if (tab === 'orders') ordersRef.value?.loadAll()
}

function onSwitchSpace(space) {
  activeSpace.value = space
  if (space === 'player') {
    nextTick(() => bookingRef.value?.loadGrid())
  }
}

function onOrderUpdated() {
  ordersRef.value?.loadAll()
}

function onRoomChanged() {
  bookingRef.value?.loadGrid()
  ordersRef.value?.loadAll()
}

function onOrdersDataChanged() {
  bookingRef.value?.loadGrid()
}

async function onCreateMatchWithSlots(payload) {
  activeTab.value = 'matchplay'
  await nextTick()
  matchRef.value?.openWithSlots(payload)
}

onMounted(async () => {
  await Promise.all([loadVenue(), refreshMe()])
  syncDefaultSpace()
})
</script>
