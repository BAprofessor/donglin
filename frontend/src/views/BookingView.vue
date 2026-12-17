<template>
  <div class="booking-view">
    <!-- 顶部日期与智能找台栏 -->
    <div class="surface-card control-card">
      <div class="date-bar">
        <div class="date-pills">
          <button
            v-for="item in quickDates"
            :key="item.value"
            type="button"
            class="date-pill"
            :class="{ active: selectedDate === item.value }"
            @click="selectQuickDate(item.value)"
          >
            <span class="pill-week">{{ item.label }}</span>
            <strong class="pill-day">{{ item.shortDate }}</strong>
          </button>

          <el-date-picker
            v-model="selectedDate"
            type="date"
            value-format="YYYY-MM-DD"
            :clearable="false"
            style="width: 146px"
            @change="onDateChange"
          />
        </div>

        <div class="legend-strip">
          <span class="legend-chip"><i class="swatch free"></i>可预订</span>
          <span class="legend-chip"><i class="swatch hot"></i>黄金热门</span>
          <span class="legend-chip"><i class="swatch picked"></i>已选择</span>
          <span class="legend-chip"><i class="swatch mine"></i>我的预订</span>
          <span class="legend-chip"><i class="swatch waitlisted"></i>候补中</span>
          <span class="legend-chip"><i class="swatch full"></i>已约满(可候补)</span>
          <span class="legend-chip"><i class="swatch match"></i>推荐空台</span>
          <el-button circle size="small" :loading="loadingGrid" title="刷新场地状态" @click="loadGrid">
            <el-icon><Refresh /></el-icon>
          </el-button>
        </div>
      </div>

      <!-- 智能找台筛选条 -->
      <div class="finder-bar">
        <div class="finder-label">
          <el-icon><Search /></el-icon>
          <span>快速找台</span>
        </div>

        <el-radio-group v-model="searchMode" size="small">
          <el-radio-button value="exact">按指定时段</el-radio-button>
          <el-radio-button value="window">按连续时长</el-radio-button>
        </el-radio-group>

        <template v-if="searchMode === 'exact'">
          <el-select v-model="exactStart" size="small" style="width: 100px">
            <el-option v-for="t in START_TIME_OPTIONS" :key="t" :label="t.slice(0, 5)" :value="t" />
          </el-select>
          <span class="sep-text">至</span>
          <el-select v-model="exactEnd" size="small" style="width: 100px">
            <el-option v-for="t in END_TIME_OPTIONS" :key="t" :label="t.slice(0, 5)" :value="t" />
          </el-select>
        </template>

        <template v-else>
          <el-select v-model="windowStart" size="small" style="width: 100px">
            <el-option v-for="t in START_TIME_OPTIONS" :key="t" :label="t.slice(0, 5)" :value="t" />
          </el-select>
          <span class="sep-text">至</span>
          <el-select v-model="windowEnd" size="small" style="width: 100px">
            <el-option v-for="t in END_TIME_OPTIONS" :key="t" :label="t.slice(0, 5)" :value="t" />
          </el-select>
          <span class="sep-text">连打</span>
          <el-select v-model="durationSlots" size="small" style="width: 105px">
            <el-option :value="2" label="1 小时" />
            <el-option :value="3" label="1.5 小时" />
            <el-option :value="4" label="2 小时" />
            <el-option :value="6" label="3 小时" />
          </el-select>
        </template>

        <el-select v-model="tableTypeFilter" size="small" clearable placeholder="全部球台类型" style="width: 138px">
          <el-option label="红双喜彩虹VIP台" value="VIP_RAINBOW" />
          <el-option label="双鱼训练台" value="NORMAL_TRAIN" />
        </el-select>

        <el-button type="primary" size="small" plain :loading="searchingSlots" @click="runSmartSearch">
          查找空闲球台
        </el-button>
        <el-button v-if="filterSearched" size="small" @click="clearFilter">重置筛选</el-button>

        <span v-if="filterSearched && filterSummary" class="finder-summary">{{ filterSummary }}</span>
      </div>
    </div>

    <!-- 球台时段选择矩阵 -->
    <div class="surface-card matrix-card" v-loading="loadingGrid">
      <el-empty
        v-if="!loadingGrid && (!gridData || !gridData.tables?.length || !gridData.tables[0]?.slots?.length)"
        description="当日场地暂未开放预订，请切换日期或联系球馆开放"
      />

      <div v-else-if="gridData?.tables?.length && gridData.tables[0]?.slots?.length" class="matrix-scroll">
        <table class="court-matrix">
          <thead>
            <tr>
              <th class="sticky-col head-court-col">球台与附加设备</th>
              <th
                v-for="headerSlot in headerSlots"
                :key="headerSlot.slotIndex"
                class="slot-th"
                :class="{ 'is-peak': headerSlot.bookingMode === 'HOT_ASYNC' }"
              >
                <div class="th-time">{{ formatTime(headerSlot.startTime) }}</div>
                <div v-if="headerSlot.bookingMode === 'HOT_ASYNC'" class="th-peak">热门</div>
              </th>
            </tr>
          </thead>

          <tbody>
            <tr v-for="row in gridData.tables" :key="row.tableId">
              <td class="sticky-col court-info-td">
                <div class="court-title">
                  <span>{{ row.tableName }}</span>
                  <el-tag
                    size="small"
                    :type="row.tableType === 'VIP_RAINBOW' ? 'warning' : 'info'"
                    effect="light"
                  >
                    {{ row.tableType === 'VIP_RAINBOW' ? 'VIP台' : '训练台' }}
                  </el-tag>
                </div>
                <div class="court-meta">
                  {{ row.slots.filter(s => s.availableStock > 0 && s.status === 'AVAILABLE').length }} 个时段可约
                </div>
              </td>

              <td
                v-for="cell in row.slots"
                :key="cell.slotId"
                class="slot-td"
                :class="cellClass(cell, row.tableType)"
                @click="handleCellClick(row, cell)"
              >
                <div class="td-price">¥{{ Number(cell.price).toFixed(0) }}</div>
                <div class="td-state">
                  <template v-if="selectedMap.has(cell.slotId)">已选</template>
                  <template v-else-if="cell.status === 'OFFLINE'">维护</template>
                  <template v-else-if="cell.bookedByMe">已订</template>
                  <template v-else-if="cell.waitlistedByMe">候补中</template>
                  <template v-else-if="cell.availableStock > 0">可订</template>
                  <template v-else>候补</template>
                </div>
              </td>
            </tr>

            <!-- 共享发球机加购行 -->
            <tr v-if="gridData.robotPool && gridData.robotPool.slots?.length" class="robot-tr">
              <td class="sticky-col court-info-td">
                <div class="court-title">
                  <span>{{ gridData.robotPool.tableName }}</span>
                  <el-tag size="small" type="success" effect="light">加购</el-tag>
                </div>
                <div class="court-meta robot-hint">可搭配任意球台同笔下单</div>
              </td>

              <td
                v-for="cell in gridData.robotPool.slots"
                :key="cell.slotId"
                class="slot-td"
                :class="cellClass(cell, gridData.robotPool.tableType)"
                @click="handleCellClick(gridData.robotPool, cell)"
              >
                <div class="td-price">¥{{ Number(cell.price).toFixed(0) }}</div>
                <div class="td-state">
                  <template v-if="selectedMap.has(cell.slotId)">已选</template>
                  <template v-else-if="cell.status === 'OFFLINE'">维护</template>
                  <template v-else>余{{ cell.availableStock }}</template>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- 底部悬浮确认条 -->
    <transition name="slide-up">
      <div v-if="selectedList.length > 0" class="checkout-dock">
        <div class="dock-inner">
          <div class="dock-left">
            <div class="dock-headline">
              <span>已选择 <strong>{{ selectedList.length }}</strong> 个时段</span>
              <el-tag v-if="hasHotSelected" size="small" type="warning" effect="dark">含黄金热门时段</el-tag>
            </div>
            <div class="dock-tags">
              <el-tag
                v-for="item in selectedList"
                :key="item.slotId"
                size="small"
                closable
                effect="plain"
                @close="removeSelected(item.slotId)"
              >
                {{ item.tableName }} {{ formatTime(item.startTime) }}-{{ formatTime(item.endTime) }} (¥{{ item.price }})
              </el-tag>
            </div>
          </div>

          <div class="dock-right">
            <div class="dock-total">
              <span>合计</span>
              <strong>¥{{ totalSelectedAmount.toFixed(2) }}</strong>
            </div>
            <el-button @click="clearSelection">清空</el-button>
            <el-button
              type="warning"
              plain
              :disabled="!canCreateMatchFromSelection"
              @click="triggerMatchRoom"
            >
              发起约球局
            </el-button>
            <el-button type="primary" :loading="submittingBooking" @click="submitBooking">
              立即预订
            </el-button>
          </div>
        </div>
      </div>
    </transition>

    <!-- 热门时段下单确认进度弹窗 -->
    <el-dialog v-model="asyncDialogVisible" title="热门场次锁定进度" width="430px" :close-on-click-modal="false">
      <div class="async-box">
        <div class="async-row">
          <span>受理状态</span>
          <el-tag :type="asyncTagType" effect="dark">{{ asyncStatusLabel }}</el-tag>
        </div>
        <div v-if="asyncResult.orderNo" class="async-row">
          <span>订单编号</span>
          <strong class="mono-text">{{ asyncResult.orderNo }}</strong>
        </div>

        <el-alert
          v-if="asyncResult.status === 'PROCESSING' && !asyncPollTimedOut"
          title="系统正在为您锁定热门球台席位，请稍候..."
          type="info"
          :closable="false"
          show-icon
        />
        <el-alert
          v-else-if="asyncResult.status === 'PENDING_PAYMENT' || asyncResult.status === 'SUCCESS'"
          title="锁台成功！请在 15 分钟内完成支付。"
          type="success"
          :closable="false"
          show-icon
        />
        <el-alert
          v-else-if="asyncResult.status === 'FAILED'"
          :title="asyncResult.reason || '很抱歉，该时段已被其他球友抢先锁定，请重新选台。'"
          type="error"
          :closable="false"
          show-icon
        />
        <el-alert
          v-else-if="asyncPollTimedOut"
          title="当前排队人数较多，请稍后前往“我的订单”查看锁定结果。"
          type="warning"
          :closable="false"
          show-icon
        />
      </div>

      <template #footer>
        <el-button @click="closeAsyncDialog">关闭</el-button>
        <el-button
          v-if="(asyncResult.status === 'PENDING_PAYMENT' || asyncResult.status === 'SUCCESS') && asyncResult.orderId"
          type="primary"
          @click="payAsyncOrderNow"
        >
          立即支付
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onUnmounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bookingApi, slotApi, waitlistApi } from '../api/donglin'
import { refreshMe } from '../stores/auth'

const props = defineProps({
  venueId: {
    type: [Number, String],
    default: 1
  }
})

const emit = defineEmits(['order-updated', 'create-match-with-slots'])

const START_TIME_OPTIONS = Array.from({ length: 28 }, (_, i) => slotIdxToStr(i))
const END_TIME_OPTIONS = Array.from({ length: 28 }, (_, i) => slotIdxToStr(i + 1))

function slotIdxToStr(idx) {
  const totalMinutes = 8 * 60 + idx * 30
  const h = String(Math.floor(totalMinutes / 60)).padStart(2, '0')
  const m = String(totalMinutes % 60).padStart(2, '0')
  return `${h}:${m}:00`
}

function formatLocalDate(dateObj) {
  const y = dateObj.getFullYear()
  const m = String(dateObj.getMonth() + 1).padStart(2, '0')
  const d = String(dateObj.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

const quickDates = computed(() => {
  const weekNames = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
  return Array.from({ length: 5 }, (_, idx) => {
    const d = new Date()
    d.setDate(d.getDate() + idx)
    const val = formatLocalDate(d)
    let label = weekNames[d.getDay()]
    if (idx === 0) label = '今天'
    if (idx === 1) label = '明天'
    if (idx === 2) label = '后天'
    return {
      value: val,
      label,
      shortDate: `${d.getMonth() + 1}/${d.getDate()}`
    }
  })
})

function defaultTomorrow() {
  const d = new Date()
  d.setDate(d.getDate() + 1)
  return formatLocalDate(d)
}

const selectedDate = ref(defaultTomorrow())
const loadingGrid = ref(false)
const gridData = ref(null)

// 智能找台条件
const searchMode = ref('exact')
const exactStart = ref('19:00:00')
const exactEnd = ref('21:00:00')
const windowStart = ref('18:00:00')
const windowEnd = ref('22:00:00')
const durationSlots = ref(4)
const tableTypeFilter = ref('')
const searchingSlots = ref(false)
const filterSearched = ref(false)
const filterSummary = ref('')
const matchedSlotIds = ref(new Set())

// 已选时段
const selectedMap = reactive(new Map())
const submittingBooking = ref(false)

// 热门时段轮询弹窗
const asyncDialogVisible = ref(false)
const asyncPollTimedOut = ref(false)
const asyncResult = reactive({
  requestId: '',
  status: '',
  orderId: null,
  orderNo: '',
  reason: ''
})
let pollTimer = null

const headerSlots = computed(() => gridData.value?.tables?.[0]?.slots || [])

const selectedList = computed(() => {
  return Array.from(selectedMap.values()).sort((a, b) => {
    const idA = BigInt(a.slotId)
    const idB = BigInt(b.slotId)
    return idA < idB ? -1 : idA > idB ? 1 : 0
  })
})

const totalSelectedAmount = computed(() =>
  selectedList.value.reduce((sum, item) => sum + Number(item.price || 0), 0)
)

const hasHotSelected = computed(() =>
  selectedList.value.some((item) => item.bookingMode === 'HOT_ASYNC')
)

const canCreateMatchFromSelection = computed(() => {
  if (selectedList.value.length === 0) return false
  if (selectedList.value.some((s) => s.tableType === 'ROBOT')) return false
  return new Set(selectedList.value.map((s) => s.tableId)).size === 1
})

const asyncTagType = computed(() => {
  if (asyncResult.status === 'PENDING_PAYMENT' || asyncResult.status === 'SUCCESS' || asyncResult.status === 'BOOKED') {
    return 'success'
  }
  if (asyncResult.status === 'FAILED') return 'danger'
  return 'warning'
})

const asyncStatusLabel = computed(() => {
  if (asyncResult.status === 'PROCESSING') return '锁定中'
  if (asyncResult.status === 'PENDING_PAYMENT' || asyncResult.status === 'SUCCESS') return '待支付'
  if (asyncResult.status === 'BOOKED') return '已预订'
  if (asyncResult.status === 'FAILED') return '未抢到'
  return asyncResult.status
})

function formatTime(t) {
  return t ? String(t).slice(0, 5) : ''
}

async function loadGrid() {
  loadingGrid.value = true
  try {
    gridData.value = await slotApi.grid(props.venueId, selectedDate.value)
  } finally {
    loadingGrid.value = false
  }
}

function selectQuickDate(val) {
  if (selectedDate.value === val) return
  selectedDate.value = val
  onDateChange()
}

function onDateChange() {
  clearSelection()
  clearFilter()
  loadGrid()
}

async function runSmartSearch() {
  searchingSlots.value = true
  try {
    const hits = new Set()
    if (searchMode.value === 'exact') {
      const list = await slotApi.availableExact({
        venueId: props.venueId,
        date: selectedDate.value,
        startTime: exactStart.value,
        endTime: exactEnd.value,
        tableType: tableTypeFilter.value || undefined
      })
      list.forEach((item) => item.slotIds.forEach((sid) => hits.add(sid)))
      filterSummary.value = `找到 ${list.length} 张全程空闲球台`
    } else {
      const list = await slotApi.availableWindow({
        venueId: props.venueId,
        date: selectedDate.value,
        windowStart: windowStart.value,
        windowEnd: windowEnd.value,
        durationSlots: durationSlots.value,
        tableType: tableTypeFilter.value || undefined
      })
      const slotMap = new Map()
      ;(gridData.value?.tables || []).forEach((t) => {
        const m = new Map()
        t.slots.forEach((s) => m.set(s.slotIndex, s.slotId))
        slotMap.set(t.tableId, m)
      })
      list.forEach((item) => {
        const tSlots = slotMap.get(item.tableId)
        if (tSlots) {
          item.availableRanges.forEach((r) => {
            for (let idx = r.startSlotIndex; idx <= r.endSlotIndex; idx++) {
              const sid = tSlots.get(idx)
              if (sid) hits.add(sid)
            }
          })
        }
      })
      filterSummary.value = `找到 ${list.length} 张可连打球台`
    }
    matchedSlotIds.value = hits
    filterSearched.value = true
  } finally {
    searchingSlots.value = false
  }
}

function clearFilter() {
  filterSearched.value = false
  filterSummary.value = ''
  matchedSlotIds.value = new Set()
}

function cellClass(cell, tableType) {
  const classes = []
  const isRobot = tableType === 'ROBOT'
  if (selectedMap.has(cell.slotId)) {
    classes.push('is-selected')
  } else if (cell.status === 'OFFLINE') {
    classes.push('is-offline')
  } else if (!isRobot && cell.bookedByMe) {
    classes.push('is-mine')
  } else if (!isRobot && cell.waitlistedByMe) {
    classes.push('is-waitlisted')
  } else if (cell.availableStock <= 0 || cell.status !== 'AVAILABLE') {
    classes.push('is-full')
  } else if (cell.bookingMode === 'HOT_ASYNC') {
    classes.push('is-hot')
  } else {
    classes.push('is-free')
  }
  if (matchedSlotIds.value.has(cell.slotId)) {
    classes.push('is-matched')
  }
  return classes
}

async function handleCellClick(row, cell) {
  if (selectedMap.has(cell.slotId)) {
    selectedMap.delete(cell.slotId)
    return
  }
  if (cell.status === 'OFFLINE') {
    ElMessage.info('该时段暂未开放预订')
    return
  }
  if (row.tableType !== 'ROBOT' && cell.bookedByMe) {
    ElMessage.info('您已预订或参与该时段，可前往“我的订单”查看详情')
    return
  }
  if (row.tableType !== 'ROBOT' && cell.waitlistedByMe) {
    ElMessage.info('您已在该时段候补队列中，可前往“我的订单”查看进度')
    return
  }
  if (cell.availableStock > 0 && cell.status === 'AVAILABLE') {
    selectedMap.set(cell.slotId, {
      slotId: cell.slotId,
      tableId: row.tableId,
      tableName: row.tableName,
      tableType: row.tableType,
      startTime: cell.startTime,
      endTime: cell.endTime,
      price: cell.price,
      bookingMode: cell.bookingMode
    })
    return
  }
  if (row.tableType === 'ROBOT') {
    ElMessage.info('该时段共享发球机已约满')
    return
  }

  try {
    await ElMessageBox.confirm(
      `${row.tableName} ${formatTime(cell.startTime)}-${formatTime(cell.endTime)} 当前已满。是否冻结 ¥${Number(cell.price).toFixed(2)} 加入候补排队？如有人退订将按序自动为您转正。`,
      '加入时段候补',
      { confirmButtonText: '确认候补', cancelButtonText: '取消', type: 'warning' }
    )
    const reqId = `wl-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
    const res = await waitlistApi.join(reqId, cell.slotId)
    ElMessage.success(`已加入候补，当前预估排第 ${res.currentRank} 位`)
    await loadGrid()
    await refreshMe()
    emit('order-updated')
  } catch {
    // 用户取消
  }
}

function removeSelected(slotId) {
  selectedMap.delete(slotId)
}

function clearSelection() {
  selectedMap.clear()
}

function triggerMatchRoom() {
  emit('create-match-with-slots', {
    date: selectedDate.value,
    slotIds: selectedList.value.map((s) => s.slotId),
    totalAmount: totalSelectedAmount.value,
    summary: selectedList.value
      .map((s) => `${s.tableName} ${formatTime(s.startTime)}-${formatTime(s.endTime)}`)
      .join('、')
  })
}

async function submitBooking() {
  const slotIds = selectedList.value.map((s) => s.slotId)
  const reqId = `bk-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
  submittingBooking.value = true
  try {
    const res = await bookingApi.create(reqId, props.venueId, slotIds)
    clearSelection()
    if (res.bookingMode === 'NORMAL_SYNC') {
      ElMessage.success(`预订已生成（${res.orderNo}），请前往“我的订单”完成支付`)
      await loadGrid()
      emit('order-updated')
    } else {
      asyncResult.requestId = res.requestId
      asyncResult.status = res.status
      asyncResult.orderId = res.orderId
      asyncResult.orderNo = res.orderNo || ''
      asyncResult.reason = ''
      asyncDialogVisible.value = true
      startPolling(res.requestId)
    }
  } finally {
    submittingBooking.value = false
  }
}

function startPolling(requestId) {
  stopPolling()
  asyncPollTimedOut.value = false
  let tries = 0
  pollTimer = setInterval(async () => {
    tries++
    try {
      const st = await bookingApi.status(requestId, props.venueId)
      asyncResult.status = st.status
      asyncResult.orderId = st.orderId
      asyncResult.orderNo = st.orderNo || ''
      asyncResult.reason = st.reason || ''
      if (st.status !== 'PROCESSING' || tries >= 25) {
        if (st.status === 'PROCESSING' && tries >= 25) {
          asyncPollTimedOut.value = true
        }
        stopPolling()
        await loadGrid()
        emit('order-updated')
      }
    } catch {
      stopPolling()
    }
  }, 500)
}

function stopPolling() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

function closeAsyncDialog() {
  stopPolling()
  asyncDialogVisible.value = false
}

async function payAsyncOrderNow() {
  if (!asyncResult.orderId) return
  await bookingApi.pay(asyncResult.orderId)
  ElMessage.success('支付成功，球台已为您锁定')
  closeAsyncDialog()
  await refreshMe()
  await loadGrid()
  emit('order-updated')
}

watch(
  () => props.venueId,
  () => loadGrid(),
  { immediate: true }
)

onUnmounted(() => stopPolling())

defineExpose({ loadGrid, selectedDate })
</script>

<style scoped>
.booking-view {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.control-card {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.date-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
}

.date-pills {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.date-pill {
  border: 1px solid var(--dl-line);
  background: #f8fafc;
  padding: 6px 14px;
  border-radius: 12px;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  align-items: center;
  min-width: 68px;
  transition: all 0.16s ease;
}

.date-pill:hover {
  border-color: #93c5fd;
  background: #ffffff;
}

.date-pill.active {
  border-color: var(--dl-blue);
  background: var(--dl-blue);
  color: #ffffff;
  box-shadow: 0 6px 14px rgba(37, 99, 235, 0.22);
}

.pill-week {
  font-size: 11px;
  opacity: 0.8;
}

.pill-day {
  font-size: 13px;
  margin-top: 1px;
}

.legend-strip {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  font-size: 12px;
  color: var(--dl-muted);
}

.legend-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.swatch {
  width: 11px;
  height: 11px;
  border-radius: 3px;
  display: inline-block;
}

.swatch.free { background: #ecfdf5; border: 1px solid #34d399; }
.swatch.hot { background: #fff7ed; border: 1px solid #fb923c; }
.swatch.picked { background: #2563eb; }
.swatch.mine { background: #eef2ff; border: 1px solid #6366f1; }
.swatch.waitlisted { background: #faf5ff; border: 1px solid #c084fc; }
.swatch.full { background: #f1f5f9; border: 1px solid #cbd5e1; }
.swatch.match { background: #ffffff; border: 2px solid #10b981; }

.finder-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding-top: 14px;
  border-top: 1px solid #f1f5f9;
}

.finder-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 700;
  color: var(--dl-ink);
}

.sep-text {
  font-size: 12px;
  color: var(--dl-muted);
}

.finder-summary {
  font-size: 13px;
  font-weight: 600;
  color: #059669;
  margin-left: 4px;
}

.matrix-scroll {
  overflow-x: auto;
  padding-bottom: 4px;
}

.court-matrix {
  border-collapse: separate;
  border-spacing: 4px;
  width: max-content;
  min-width: 100%;
}

.sticky-col {
  position: sticky;
  left: 0;
  z-index: 3;
  background: #ffffff;
}

.head-court-col {
  min-width: 210px;
  text-align: left;
  padding: 10px 12px;
  font-size: 13px;
  color: var(--dl-slate);
  background: #f8fafc;
  border-radius: 10px;
}

.slot-th {
  min-width: 54px;
  padding: 6px 4px;
  text-align: center;
  background: #f8fafc;
  border-radius: 8px;
}

.slot-th.is-peak {
  background: #fff7ed;
  color: #c2410c;
}

.th-time {
  font-size: 12px;
  font-weight: 600;
}

.th-peak {
  font-size: 10px;
  color: #ea580c;
}

.court-info-td {
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid #f1f5f9;
  box-shadow: 4px 0 10px rgba(15, 23, 42, 0.03);
}

.court-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 13px;
  font-weight: 700;
  color: var(--dl-ink);
}

.court-meta {
  font-size: 11px;
  color: var(--dl-muted);
  margin-top: 4px;
}

.robot-hint {
  color: #059669;
}

.slot-td {
  min-width: 54px;
  height: 48px;
  text-align: center;
  border-radius: 9px;
  cursor: pointer;
  user-select: none;
  padding: 4px 2px;
  transition: transform 0.12s ease, box-shadow 0.12s ease;
}

.slot-td:hover {
  transform: translateY(-1px);
}

.slot-td.is-free {
  background: #ecfdf5;
  border: 1px solid #a7f3d0;
  color: #065f46;
}

.slot-td.is-hot {
  background: #fff7ed;
  border: 1px solid #fdba74;
  color: #9a3412;
}

.slot-td.is-selected {
  background: #2563eb;
  border: 1px solid #1d4ed8;
  color: #ffffff;
  box-shadow: 0 4px 10px rgba(37, 99, 235, 0.25);
}

.slot-td.is-mine {
  background: #eef2ff;
  border: 1px solid #818cf8;
  color: #3730a3;
}

.slot-td.is-waitlisted {
  background: #faf5ff;
  border: 1px solid #d8b4fe;
  color: #7e22ce;
}

.slot-td.is-full {
  background: #f1f5f9;
  border: 1px solid #e2e8f0;
  color: #94a3b8;
}

.slot-td.is-offline {
  background: #f8fafc;
  border: 1px dashed #cbd5e1;
  color: #cbd5e1;
  cursor: not-allowed;
}

.slot-td.is-matched {
  box-shadow: 0 0 0 2px #10b981;
}

.td-price {
  font-size: 12px;
  font-weight: 700;
}

.td-state {
  font-size: 10px;
  margin-top: 2px;
  opacity: 0.9;
}

.checkout-dock {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 16px;
  z-index: 35;
  padding: 0 24px;
}

.dock-inner {
  max-width: 1332px;
  margin: 0 auto;
  background: rgba(15, 23, 42, 0.94);
  backdrop-filter: blur(12px);
  color: #ffffff;
  border-radius: 18px;
  padding: 14px 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  box-shadow: 0 18px 40px rgba(15, 23, 42, 0.28);
}

.dock-headline {
  font-size: 14px;
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 6px;
}

.dock-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.dock-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.dock-total {
  margin-right: 8px;
  display: flex;
  align-items: baseline;
  gap: 6px;
}

.dock-total span {
  font-size: 12px;
  color: #cbd5e1;
}

.dock-total strong {
  font-size: 22px;
  color: #fde047;
}

.async-box {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.async-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 14px;
  color: var(--dl-slate);
}
</style>
