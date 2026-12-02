<template>
  <div class="booking-board">
    <!-- 顶部控制条 -->
    <div class="section-card toolbar-card">
      <div class="toolbar-row">
        <div class="toolbar-left">
          <span class="field-label">预订日期</span>
          <el-date-picker
            v-model="selectedDate"
            type="date"
            value-format="YYYY-MM-DD"
            :clearable="false"
            style="width: 150px"
            @change="onDateChange"
          />
          <el-checkbox v-model="markGoldenHot">18:00-22:00 启用 HOT_ASYNC 削峰</el-checkbox>
          <el-button type="primary" plain :loading="generating" @click="handleGenerateSlots">
            <el-icon><MagicStick /></el-icon>
            生成当日号源
          </el-button>
          <el-button :loading="loadingGrid" @click="loadGrid">
            <el-icon><Refresh /></el-icon>
            刷新时间轴
          </el-button>
        </div>

        <div class="legend-row">
          <span class="legend-item"><i class="dot dot-free"></i>空闲可订</span>
          <span class="legend-item"><i class="dot dot-hot"></i>HOT_ASYNC 黄金时段</span>
          <span class="legend-item"><i class="dot dot-selected"></i>已选连场</span>
          <span class="legend-item"><i class="dot dot-full"></i>已订满(点击候补)</span>
          <span class="legend-item"><i class="dot dot-hit"></i>BitMap 命中</span>
        </div>
      </div>

      <!-- BitMap 极速检索面板 -->
      <div class="bitmap-panel">
        <div class="bitmap-controls">
          <el-tag type="info" effect="dark">Redis BitMap 位运算极速检索</el-tag>
          <el-radio-group v-model="searchMode" size="small">
            <el-radio-button value="exact">精确连续时段</el-radio-button>
            <el-radio-button value="window">滑动窗口连续空闲</el-radio-button>
          </el-radio-group>

          <template v-if="searchMode === 'exact'">
            <el-select v-model="exactStart" size="small" style="width: 105px">
              <el-option v-for="t in START_TIME_OPTIONS" :key="t" :label="t.slice(0,5)" :value="t" />
            </el-select>
            <span>至</span>
            <el-select v-model="exactEnd" size="small" style="width: 105px">
              <el-option v-for="t in END_TIME_OPTIONS" :key="t" :label="t.slice(0,5)" :value="t" />
            </el-select>
          </template>

          <template v-else>
            <el-select v-model="windowStart" size="small" style="width: 105px">
              <el-option v-for="t in START_TIME_OPTIONS" :key="t" :label="t.slice(0,5)" :value="t" />
            </el-select>
            <span>至</span>
            <el-select v-model="windowEnd" size="small" style="width: 105px">
              <el-option v-for="t in END_TIME_OPTIONS" :key="t" :label="t.slice(0,5)" :value="t" />
            </el-select>
            <span>连续</span>
            <el-input-number v-model="durationSlots" :min="1" :max="8" size="small" style="width: 95px" />
            <span>个半小时槽</span>
          </template>

          <el-select v-model="tableTypeFilter" size="small" clearable placeholder="全部球台类型" style="width: 140px">
            <el-option label="红双喜彩虹VIP台" value="VIP_RAINBOW" />
            <el-option label="双鱼普通训练台" value="NORMAL_TRAIN" />
          </el-select>

          <el-button type="success" size="small" :loading="searchingBitmap" @click="runBitmapSearch">
            <el-icon><Search /></el-icon>
            位运算筛选
          </el-button>
          <el-button v-if="bitmapHitSlotIds.size > 0 || bitmapSearched" size="small" @click="clearBitmapFilter">
            清除高亮
          </el-button>
        </div>

        <div v-if="bitmapSearched" class="bitmap-result-tip">
          <span v-if="bitmapSummary">{{ bitmapSummary }}</span>
        </div>
      </div>
    </div>

    <!-- 28槽位时间轴矩阵 -->
    <div class="section-card matrix-card" v-loading="loadingGrid">
      <el-empty
        v-if="!loadingGrid && (!gridData || !gridData.tables?.length || !gridData.tables[0].slots?.length)"
        description="当日尚未生成 28 个半小时时间槽号源"
      >
        <el-button type="primary" :loading="generating" @click="handleGenerateSlots">
          立即生成 {{ selectedDate }} 号源并初始化 BitMap
        </el-button>
      </el-empty>

      <div v-else-if="gridData?.tables?.length && gridData.tables[0]?.slots?.length" class="matrix-scroll">
        <table class="slot-matrix">
          <thead>
            <tr>
              <th class="sticky-col table-col-head">球台 / 28-bit 位图</th>
              <th
                v-for="headerSlot in headerSlots"
                :key="headerSlot.slotIndex"
                class="slot-head"
                :class="{ 'hot-head': headerSlot.bookingMode === 'HOT_ASYNC' }"
              >
                <div class="head-time">{{ formatTime(headerSlot.startTime) }}</div>
                <div class="head-idx">#{{ headerSlot.slotIndex }}</div>
              </th>
            </tr>
          </thead>
          <tbody>
            <!-- 球台行 -->
            <tr v-for="row in gridData.tables" :key="row.tableId">
              <td class="sticky-col table-info-cell">
                <div class="table-name-line">
                  <strong>{{ row.tableName }}</strong>
                  <el-tag
                    size="small"
                    :type="row.tableType === 'VIP_RAINBOW' ? 'warning' : 'info'"
                  >
                    {{ row.tableType === 'VIP_RAINBOW' ? 'VIP' : '训练' }}
                  </el-tag>
                </div>
                <div class="bitmap-bits mono-text" :title="`BitMap 28位状态字 (右端为#0，左端为#27): ${row.bitmaskBinary28}`">
                  {{ row.bitmaskBinary28 }}
                </div>
              </td>

              <td
                v-for="cell in row.slots"
                :key="cell.slotId"
                class="slot-cell"
                :class="cellClass(row, cell)"
                @click="handleCellClick(row, cell)"
              >
                <div class="cell-price">¥{{ Number(cell.price).toFixed(0) }}</div>
                <div class="cell-tag">
                  <template v-if="cell.availableStock > 0">
                    {{ cell.bookingMode === 'HOT_ASYNC' ? 'HOT' : '闲' }}
                  </template>
                  <template v-else>
                    候补
                  </template>
                </div>
              </td>
            </tr>

            <!-- 共享发球机附加资源行 -->
            <tr v-if="gridData.robotPool && gridData.robotPool.slots?.length" class="robot-row">
              <td class="sticky-col table-info-cell">
                <div class="table-name-line">
                  <strong>{{ gridData.robotPool.tableName }}</strong>
                  <el-tag size="small" type="success">加购</el-tag>
                </div>
                <div class="robot-sub">可与任意球台时段组合原子锁定</div>
              </td>
              <td
                v-for="cell in gridData.robotPool.slots"
                :key="cell.slotId"
                class="slot-cell"
                :class="cellClass(gridData.robotPool, cell)"
                @click="handleCellClick(gridData.robotPool, cell)"
              >
                <div class="cell-price">¥{{ Number(cell.price).toFixed(0) }}</div>
                <div class="cell-tag">{{ cell.availableStock }}/{{ cell.totalStock }}</div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- 底部悬浮连场操作栏 -->
    <div v-if="selectedList.length > 0" class="floating-checkout">
      <div class="checkout-inner">
        <div class="checkout-info">
          <div class="checkout-title">
            已选 <strong>{{ selectedList.length }}</strong> 个时段
            <el-tag
              size="small"
              :type="willRouteHotAsync ? 'warning' : 'success'"
              effect="dark"
            >
              {{ willRouteHotAsync ? '路由策略: HOT_ASYNC (Redis Lua + RocketMQ)' : '路由策略: NORMAL_SYNC (升序防死锁直连)' }}
            </el-tag>
          </div>
          <div class="selected-tags">
            <el-tag
              v-for="item in selectedList"
              :key="item.slotId"
              size="small"
              closable
              @close="removeSelected(item.slotId)"
            >
              {{ item.tableName }} {{ formatTime(item.startTime) }}-{{ formatTime(item.endTime) }} (¥{{ item.price }})
            </el-tag>
          </div>
        </div>

        <div class="checkout-actions">
          <div class="total-amount">
            合计 <span>¥{{ totalSelectedAmount.toFixed(2) }}</span>
          </div>
          <el-button @click="clearSelection">清空</el-button>
          <el-button
            type="warning"
            plain
            :disabled="!canCreateMatchFromSelection"
            @click="triggerMatchRoom"
          >
            以此连场发起约球
          </el-button>
          <el-button type="primary" :loading="submittingBooking" @click="submitBooking">
            提交连场预订
          </el-button>
        </div>
      </div>
    </div>

    <!-- 黄金时段异步排队落单状态弹窗 -->
    <el-dialog v-model="asyncDialogVisible" title="黄金时段异步排队受理" width="440px" :close-on-click-modal="false">
      <div class="async-status-box">
        <p>请求幂等键：<code class="mono-text">{{ asyncResult.requestId }}</code></p>
        <p>
          当前处理进度：
          <el-tag :type="asyncTagType" effect="dark">{{ asyncResult.status }}</el-tag>
        </p>
        <p v-if="asyncResult.orderNo">
          生成订单号：<strong class="mono-text">{{ asyncResult.orderNo }}</strong>
        </p>
        <el-alert
          v-if="asyncResult.status === 'PROCESSING'"
          title="Redis Lua 原子预扣与预扣流水已落盘，正在等待 RocketMQ 异步消费落库..."
          type="info"
          :closable="false"
          show-icon
        />
        <el-alert
          v-else-if="asyncResult.status === 'PENDING_PAYMENT' || asyncResult.status === 'SUCCESS'"
          title="MySQL 强一致落单成功！请在15分钟内完成支付。"
          type="success"
          :closable="false"
          show-icon
        />
        <el-alert
          v-else-if="asyncResult.status === 'FAILED'"
          title="落单失败，预扣库存已幂等补偿回补。"
          type="error"
          :closable="false"
          show-icon
        />
        <el-alert
          v-else-if="asyncPollTimedOut"
          title="后台排队处理耗时较长，请稍后前往“我的订单”刷新查看最终状态。"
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
          立即支付订单
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onUnmounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bookingApi, slotApi, waitlistApi } from '../api/donglin'
import { authState, refreshMe } from '../stores/auth'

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

function defaultTomorrow() {
  const d = new Date()
  d.setDate(d.getDate() + 1)
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const day = String(d.getDate()).padStart(2, '0')
  return `${y}-${m}-${day}`
}

const selectedDate = ref(defaultTomorrow())
const markGoldenHot = ref(true)
const loadingGrid = ref(false)
const generating = ref(false)
const gridData = ref(null)

// BitMap 检索状态
const searchMode = ref('exact')
const exactStart = ref('19:00:00')
const exactEnd = ref('21:00:00')
const windowStart = ref('18:00:00')
const windowEnd = ref('22:00:00')
const durationSlots = ref(4)
const tableTypeFilter = ref('')
const searchingBitmap = ref(false)
const bitmapSearched = ref(false)
const bitmapSummary = ref('')
const bitmapHitTableIds = ref(new Set())
const bitmapHitSlotIds = ref(new Set())

// 已选连场槽位 Map<slotId, item>
const selectedMap = reactive(new Map())
const submittingBooking = ref(false)

// 异步状态轮询弹窗
const asyncDialogVisible = ref(false)
const asyncPollTimedOut = ref(false)
const asyncResult = reactive({
  requestId: '',
  status: '',
  orderId: null,
  orderNo: ''
})
let pollTimer = null

const headerSlots = computed(() => {
  return gridData.value?.tables?.[0]?.slots || []
})

const selectedList = computed(() => {
  return Array.from(selectedMap.values()).sort((a, b) => {
    const idA = BigInt(a.slotId)
    const idB = BigInt(b.slotId)
    return idA < idB ? -1 : idA > idB ? 1 : 0
  })
})

const totalSelectedAmount = computed(() => {
  return selectedList.value.reduce((sum, item) => sum + Number(item.price || 0), 0)
})

const willRouteHotAsync = computed(() => {
  return selectedList.value.some((item) => item.bookingMode === 'HOT_ASYNC')
})

const canCreateMatchFromSelection = computed(() => {
  const courtSlots = selectedList.value.filter((s) => s.tableType !== 'ROBOT')
  if (courtSlots.length === 0) return false
  const tableIds = new Set(courtSlots.map((s) => s.tableId))
  return tableIds.size === 1
})

const asyncTagType = computed(() => {
  if (asyncResult.status === 'PENDING_PAYMENT' || asyncResult.status === 'SUCCESS' || asyncResult.status === 'BOOKED') {
    return 'success'
  }
  if (asyncResult.status === 'FAILED') return 'danger'
  return 'warning'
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

function onDateChange() {
  clearSelection()
  clearBitmapFilter()
  loadGrid()
}

async function handleGenerateSlots() {
  if (!authState.token) {
    ElMessage.warning('请先点击右上角“一键切换测试球友”登录后再生成号源')
    return
  }
  generating.value = true
  try {
    const res = await slotApi.generate(props.venueId, selectedDate.value, markGoldenHot.value)
    ElMessage.success(`号源就绪：新增 ${res.createdSlots} 个时间槽，当日共 ${res.totalSlots} 个`)
    await loadGrid()
  } finally {
    generating.value = false
  }
}

async function runBitmapSearch() {
  searchingBitmap.value = true
  try {
    const hitTables = new Set()
    const hitSlots = new Set()
    if (searchMode.value === 'exact') {
      const list = await slotApi.availableExact({
        venueId: props.venueId,
        date: selectedDate.value,
        startTime: exactStart.value,
        endTime: exactEnd.value,
        tableType: tableTypeFilter.value || undefined
      })
      list.forEach((item) => {
        hitTables.add(item.tableId)
        item.slotIds.forEach((sid) => hitSlots.add(sid))
      })
      bitmapSummary.value = `精确位运算命中 ${list.length} 张球台（${formatTime(exactStart.value)}-${formatTime(exactEnd.value)} 全时段空闲）`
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
        hitTables.add(item.tableId)
        const tSlots = slotMap.get(item.tableId)
        if (tSlots) {
          item.availableRanges.forEach((r) => {
            for (let idx = r.startSlotIndex; idx <= r.endSlotIndex; idx++) {
              const sid = tSlots.get(idx)
              if (sid) hitSlots.add(sid)
            }
          })
        }
      })
      bitmapSummary.value = `滑动窗口位运算命中 ${list.length} 张球台（存在连续 ${durationSlots.value} 槽空闲）`
    }
    bitmapHitTableIds.value = hitTables
    bitmapHitSlotIds.value = hitSlots
    bitmapSearched.value = true
  } finally {
    searchingBitmap.value = false
  }
}

function clearBitmapFilter() {
  bitmapSearched.value = false
  bitmapSummary.value = ''
  bitmapHitTableIds.value = new Set()
  bitmapHitSlotIds.value = new Set()
}

function cellClass(row, cell) {
  const classes = []
  if (selectedMap.has(cell.slotId)) {
    classes.push('is-selected')
  } else if (cell.availableStock <= 0 || cell.status !== 'AVAILABLE') {
    classes.push('is-full')
  } else if (cell.bookingMode === 'HOT_ASYNC') {
    classes.push('is-hot')
  } else {
    classes.push('is-free')
  }
  if (bitmapHitSlotIds.value.has(cell.slotId)) {
    classes.push('is-bitmap-hit')
  }
  return classes
}

async function handleCellClick(row, cell) {
  if (selectedMap.has(cell.slotId)) {
    selectedMap.delete(cell.slotId)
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

  // 已订满球台槽位 -> 引导加入 ZSet 候补队列
  if (row.tableType === 'ROBOT') {
    ElMessage.info('共享发球机库存已满，暂不支持候补')
    return
  }
  if (!authState.token) {
    ElMessage.warning('请先登录球友账号后再加入候补队列')
    return
  }
  try {
    await ElMessageBox.confirm(
      `${row.tableName} ${formatTime(cell.startTime)}-${formatTime(cell.endTime)} 当前已满。是否冻结 ¥${Number(cell.price).toFixed(2)} 加入 ZSet 候补队列？（退订/流局时按信用+时间自动递补转正）`,
      '加入热门时段候补',
      { confirmButtonText: '确认加入候补', cancelButtonText: '取消', type: 'warning' }
    )
    const reqId = `wl-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
    const res = await waitlistApi.join(reqId, cell.slotId)
    ElMessage.success(`加入候补成功！当前排队预估第 ${res.currentRank} 位`)
    await refreshMe()
    emit('order-updated')
  } catch (err) {
    // 用户取消确认框或接口已全局提示
  }
}

function removeSelected(slotId) {
  selectedMap.delete(slotId)
}

function clearSelection() {
  selectedMap.clear()
}

function triggerMatchRoom() {
  if (!authState.token) {
    ElMessage.warning('请先登录后发起约球')
    return
  }
  const slotIds = selectedList.value.map((s) => s.slotId)
  const total = totalSelectedAmount.value
  emit('create-match-with-slots', {
    date: selectedDate.value,
    slotIds,
    totalAmount: total,
    summary: selectedList.value.map((s) => `${s.tableName} ${formatTime(s.startTime)}-${formatTime(s.endTime)}`).join('、')
  })
}

async function submitBooking() {
  if (!authState.token) {
    ElMessage.warning('请先登录后提交预订')
    return
  }
  const slotIds = selectedList.value.map((s) => s.slotId)
  const reqId = `bk-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
  submittingBooking.value = true
  try {
    const res = await bookingApi.create(reqId, props.venueId, slotIds)
    clearSelection()
    if (res.bookingMode === 'NORMAL_SYNC') {
      ElMessage.success(`同步落单成功！订单号 ${res.orderNo}，请前往“我的订单”支付`)
      await loadGrid()
      emit('order-updated')
    } else {
      asyncResult.requestId = res.requestId
      asyncResult.status = res.status
      asyncResult.orderId = res.orderId
      asyncResult.orderNo = res.orderNo || ''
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
  ElMessage.success('支付成功！场次已锁定为 BOOKED')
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

onUnmounted(() => {
  stopPolling()
})

defineExpose({ loadGrid, selectedDate })
</script>

<style scoped>
.booking-board {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.toolbar-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.toolbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.field-label {
  font-size: 13px;
  font-weight: 600;
  color: #334155;
}

.legend-row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  font-size: 12px;
  color: #475569;
}

.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.dot {
  width: 12px;
  height: 12px;
  border-radius: 3px;
  display: inline-block;
}

.dot-free { background: #ecfdf5; border: 1px solid #34d399; }
.dot-hot { background: #fff7ed; border: 1px solid #fb923c; }
.dot-selected { background: #1d4ed8; }
.dot-full { background: #f1f5f9; border: 1px solid #cbd5e1; }
.dot-hit { background: #ffffff; border: 2px solid #10b981; box-shadow: 0 0 0 2px rgba(16, 185, 129, 0.25); }

.bitmap-panel {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed #e2e8f0;
}

.bitmap-controls {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 13px;
}

.bitmap-result-tip {
  margin-top: 8px;
  font-size: 13px;
  color: #059669;
  font-weight: 600;
}

.matrix-scroll {
  overflow-x: auto;
  padding-bottom: 6px;
}

.slot-matrix {
  border-collapse: separate;
  border-spacing: 3px;
  width: max-content;
  min-width: 100%;
}

.sticky-col {
  position: sticky;
  left: 0;
  z-index: 3;
  background: #ffffff;
  box-shadow: 2px 0 6px rgba(15, 23, 42, 0.06);
}

.table-col-head {
  min-width: 245px;
  text-align: left;
  padding: 8px 10px;
  font-size: 13px;
  color: #1e293b;
  background: #f8fafc;
  border-radius: 6px;
}

.slot-head {
  min-width: 52px;
  padding: 5px 2px;
  text-align: center;
  background: #f8fafc;
  border-radius: 6px;
  font-weight: 600;
}

.hot-head {
  background: #ffedd5;
  color: #c2410c;
}

.head-time {
  font-size: 12px;
}

.head-idx {
  font-size: 10px;
  color: #64748b;
  font-weight: 400;
}

.table-info-cell {
  padding: 8px 10px;
  border-radius: 6px;
  border: 1px solid #f1f5f9;
}

.table-name-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 13px;
}

.bitmap-bits {
  margin-top: 4px;
  font-size: 11px;
  color: #64748b;
  letter-spacing: 0.4px;
}

.robot-sub {
  margin-top: 4px;
  font-size: 11px;
  color: #059669;
}

.slot-cell {
  min-width: 52px;
  height: 46px;
  text-align: center;
  border-radius: 6px;
  cursor: pointer;
  transition: transform 0.12s ease, box-shadow 0.12s ease;
  user-select: none;
  padding: 4px 2px;
}

.slot-cell:hover {
  transform: translateY(-1px);
  box-shadow: 0 2px 6px rgba(15, 23, 42, 0.12);
}

.cell-price {
  font-size: 12px;
  font-weight: 700;
}

.cell-tag {
  font-size: 10px;
  margin-top: 2px;
}

.is-free {
  background: #ecfdf5;
  border: 1px solid #a7f3d0;
  color: #065f46;
}

.is-hot {
  background: #fff7ed;
  border: 1px solid #fdba74;
  color: #9a3412;
}

.is-selected {
  background: #1d4ed8;
  border: 1px solid #1e40af;
  color: #ffffff;
}

.is-full {
  background: #f1f5f9;
  border: 1px solid #cbd5e1;
  color: #94a3b8;
}

.is-bitmap-hit {
  outline: 2px solid #10b981;
  outline-offset: -2px;
  box-shadow: 0 0 0 2px rgba(16, 185, 129, 0.22);
}

.floating-checkout {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 50;
  background: rgba(255, 255, 255, 0.96);
  backdrop-filter: blur(8px);
  border-top: 1px solid #cbd5e1;
  box-shadow: 0 -4px 16px rgba(15, 23, 42, 0.1);
}

.checkout-inner {
  max-width: 1420px;
  margin: 0 auto;
  padding: 10px 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.checkout-title {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 14px;
  margin-bottom: 6px;
}

.selected-tags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.checkout-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.total-amount {
  font-size: 14px;
  color: #334155;
  margin-right: 6px;
}

.total-amount span {
  font-size: 20px;
  font-weight: 800;
  color: #ea580c;
}

.async-status-box p {
  margin: 8px 0;
  font-size: 14px;
}
</style>
