<template>
  <el-config-provider :locale="zhCn">
    <div class="app-shell">
      <TopBar :venue="currentVenue" @user-changed="onUserChanged" />

      <main class="main-container">
        <el-alert
          v-if="!authState.token"
          type="info"
          show-icon
          :closable="false"
          style="margin-bottom: 14px"
        >
          <template #title>
            当前为访客浏览模式（可查看时间轴与 BitMap 位图检索）。
            <el-button type="primary" size="small" style="margin-left: 10px" @click="quickLoginAlice">
              一键以 alice (ELO 1650) 登录体验完整链路
            </el-button>
          </template>
        </el-alert>

        <el-tabs v-model="activeTab" type="border-card" @tab-change="onTabChange">
          <el-tab-pane label="球台预订与 BitMap 检索" name="board">
            <BookingBoard
              ref="boardRef"
              :venue-id="venueId"
              @order-updated="onOrderUpdated"
              @create-match-with-slots="onCreateMatchWithSlots"
            />
          </el-tab-pane>

          <el-tab-pane label="积分约球广场" name="matchplay">
            <MatchPlayPlaza
              ref="matchRef"
              :venue-id="venueId"
              @room-changed="onRoomChanged"
            />
          </el-tab-pane>

          <el-tab-pane label="我的订单与候补" name="orders">
            <MyOrdersAndWaitlist
              ref="ordersRef"
              @data-changed="onOrdersDataChanged"
            />
          </el-tab-pane>
        </el-tabs>
      </main>
    </div>
  </el-config-provider>
</template>

<script setup>
import { nextTick, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import TopBar from './components/TopBar.vue'
import BookingBoard from './components/BookingBoard.vue'
import MatchPlayPlaza from './components/MatchPlayPlaza.vue'
import MyOrdersAndWaitlist from './components/MyOrdersAndWaitlist.vue'
import { venueApi } from './api/donglin'
import { authState, loginWithCredentials, refreshMe } from './stores/auth'

const venueId = ref(1)
const currentVenue = ref(null)
const activeTab = ref('board')

const boardRef = ref(null)
const matchRef = ref(null)
const ordersRef = ref(null)

async function loadVenue() {
  try {
    const detail = await venueApi.detail(venueId.value)
    currentVenue.value = detail?.venue || null
  } catch {
    // 忽略初次异常
  }
}

async function quickLoginAlice() {
  await loginWithCredentials('alice', '123456')
  ElMessage.success('已登录直拍横打小王 (alice)')
  onUserChanged()
}

function onUserChanged() {
  boardRef.value?.loadGrid()
  matchRef.value?.loadRooms()
  ordersRef.value?.loadAll()
}

function onOrderUpdated() {
  ordersRef.value?.loadAll()
}

function onRoomChanged() {
  boardRef.value?.loadGrid()
  ordersRef.value?.loadAll()
}

function onOrdersDataChanged() {
  boardRef.value?.loadGrid()
}

async function onCreateMatchWithSlots(payload) {
  activeTab.value = 'matchplay'
  await nextTick()
  matchRef.value?.openWithSlots(payload)
}

function onTabChange(name) {
  if (name === 'board') boardRef.value?.loadGrid()
  if (name === 'matchplay') matchRef.value?.loadRooms()
  if (name === 'orders') ordersRef.value?.loadAll()
}

onMounted(async () => {
  await Promise.all([loadVenue(), refreshMe()])
})
</script>

<style scoped>
:deep(.el-tabs--border-card) {
  border-radius: 12px;
  overflow: hidden;
  border-color: #e2e8f0;
}
</style>
