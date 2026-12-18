<template>
  <div class="stack-col">
    <div class="surface-card stack-col">
      <div class="flex-between">
        <div class="flex-row" style="gap: 8px">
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
          <el-date-picker v-model="selectedDate" type="date" value-format="YYYY-MM-DD" :clearable="false" style="width: 146px" @change="onDateChange" />
        </div>

        <div class="legend-strip flex-row">
          <span v-for="lg in legends" :key="lg.cls" class="legend-chip"><i class="swatch" :class="lg.cls"></i>{{ lg.label }}</span>
          <el-button circle size="small" :loading="loadingGrid" title="刷新场地状态" @click="loadGrid"><el-icon><Refresh /></el-icon></el-button>
        </div>
      </div>

      <div class="finder-bar flex-row">
        <div class="finder-label"><el-icon><Search /></el-icon><span>快速找台</span></div>
        <el-radio-group v-model="searchMode" size="small">
          <el-radio-button value="exact">按指定时段</el-radio-button>
          <el-radio-button value="window">按连续时长</el-radio-button>
        </el-radio-group>

        <el-select v-model="activeStart" size="small" style="width: 100px">
          <el-option v-for="t in START_TIME_OPTIONS" :key="t" :label="t.slice(0, 5)" :value="t" />
        </el-select>
        <span class="sep-text">至</span>
        <el-select v-model="activeEnd" size="small" style="width: 100px">
          <el-option v-for="t in END_TIME_OPTIONS" :key="t" :label="t.slice(0, 5)" :value="t" />
        </el-select>

        <template v-if="searchMode === 'window'">
          <span class="sep-text">连打</span>
          <el-select v-model="durationSlots" size="small" style="width: 105px">
            <el-option v-for="opt in durationOptions" :key="opt.value" :value="opt.value" :label="opt.label" />
          </el-select>
        </template>

        <el-select v-model="tableTypeFilter" size="small" clearable placeholder="全部球台类型" style="width: 138px">
          <el-option label="红双喜彩虹VIP台" value="VIP_RAINBOW" />
          <el-option label="双鱼训练台" value="NORMAL_TRAIN" />
        </el-select>
        <el-button type="primary" size="small" plain :loading="searchingSlots" @click="runSmartSearch">查找空闲球台</el-button>
        <el-button v-if="filterSearched" size="small" @click="clearFilter">重置筛选</el-button>
        <span v-if="filterSearched && filterSummary" class="finder-summary">{{ filterSummary }}</span>
      </div>
    </div>

    <div class="surface-card" v-loading="loadingGrid">
      <el-empty v-if="!loadingGrid && !hasGridSlots" description="当日场地暂未开放预订，请切换日期或联系球馆开放" />

      <div v-else-if="hasGridSlots" class="matrix-scroll">
        <table class="court-matrix">
          <thead>
            <tr>
              <th class="sticky-col head-court-col">球台与附加设备</th>
              <th v-for="h in headerSlots" :key="h.slotIndex" class="slot-th" :class="{ 'is-peak': h.bookingMode === 'HOT_ASYNC' }">
                <div class="th-time">{{ formatTime(h.startTime) }}</div>
                <div v-if="h.bookingMode === 'HOT_ASYNC'" class="th-peak">热门</div>
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in gridData.tables" :key="row.tableId">
              <td class="sticky-col court-info-td">
                <div class="court-title">
                  <span>{{ row.tableName }}</span>
                  <el-tag size="small" :type="row.tableType === 'VIP_RAINBOW' ? 'warning' : 'info'" effect="light">
                    {{ row.tableType === 'VIP_RAINBOW' ? 'VIP台' : '训练台' }}
                  </el-tag>
                </div>
                <div class="court-meta">{{ row.slots.filter((s) => s.availableStock > 0 && s.status === 'AVAILABLE').length }} 个时段可约</div>
              </td>
              <td v-for="cell in row.slots" :key="cell.slotId" class="slot-td" :class="cellClass(cell, row.tableType)" @click="handleCellClick(row, cell)">
                <div class="td-price">¥{{ Number(cell.price).toFixed(0) }}</div>
                <div class="td-state">{{ courtCellText(cell) }}</div>
              </td>
            </tr>

            <tr v-if="gridData.robotPool?.slots?.length">
              <td class="sticky-col court-info-td">
                <div class="court-title">
                  <span>{{ gridData.robotPool.tableName }}</span>
                  <el-tag size="small" type="success" effect="light">加购</el-tag>
                </div>
                <div class="court-meta robot-hint">可搭配任意球台同笔下单</div>
              </td>
              <td v-for="cell in gridData.robotPool.slots" :key="cell.slotId" class="slot-td" :class="cellClass(cell, 'ROBOT')" @click="handleCellClick(gridData.robotPool, cell)">
                <div class="td-price">¥{{ Number(cell.price).toFixed(0) }}</div>
                <div class="td-state">{{ selectedMap.has(cell.slotId) ? '已选' : cell.status === 'OFFLINE' ? '维护' : `余${cell.availableStock}` }}</div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <transition name="slide-up">
      <div v-if="selectedList.length > 0" class="checkout-dock">
        <div class="dock-inner flex-between">
          <div>
            <div class="dock-headline flex-row">
              <span>已选择 <strong>{{ selectedList.length }}</strong> 个时段</span>
              <el-tag v-if="hasHotSelected" size="small" type="warning" effect="dark">含黄金热门时段</el-tag>
            </div>
            <div class="dock-tags">
              <el-tag v-for="item in selectedList" :key="item.slotId" size="small" closable effect="plain" @close="selectedMap.delete(item.slotId)">
                {{ item.tableName }} {{ formatTime(item.startTime) }}-{{ formatTime(item.endTime) }} (¥{{ item.price }})
              </el-tag>
            </div>
          </div>
          <div class="flex-row">
            <div class="dock-total"><span>合计</span><strong>{{ formatMoney(totalSelectedAmount) }}</strong></div>
            <el-button @click="selectedMap.clear()">清空</el-button>
            <el-button type="warning" plain :disabled="!canCreateMatchFromSelection" @click="triggerMatchRoom">发起约球局</el-button>
            <el-button type="primary" :loading="submittingBooking" @click="submitBooking">立即预订</el-button>
          </div>
        </div>
      </div>
    </transition>

    <el-dialog v-model="asyncDialogVisible" title="热门场次锁定进度" width="430px" :close-on-click-modal="false">
      <div class="async-box">
        <div class="async-row"><span>受理状态</span><el-tag :type="asyncTagType" effect="dark">{{ asyncStatusLabel }}</el-tag></div>
        <div v-if="asyncResult.orderNo" class="async-row"><span>订单编号</span><strong class="mono-text">{{ asyncResult.orderNo }}</strong></div>
        <el-alert v-if="asyncAlert" :title="asyncAlert.title" :type="asyncAlert.type" :closable="false" show-icon />
      </div>
      <template #footer>
        <el-button @click="closeAsyncDialog">关闭</el-button>
        <el-button v-if="(asyncResult.status === 'PENDING_PAYMENT' || asyncResult.status === 'SUCCESS') && asyncResult.orderId" type="primary" @click="payAsyncOrderNow">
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
import { defaultTomorrow, formatLocalDate, formatMoney, formatTime, makeReqId, withLoading } from '../utils/common'

const props = defineProps({ venueId: { type: [Number, String], default: 1 } })
const emit = defineEmits(['order-updated', 'create-match-with-slots'])

const slotIdxToStr = (idx) => {
  const mins = 8 * 60 + idx * 30
  return `${String(Math.floor(mins / 60)).padStart(2, '0')}:${String(mins % 60).padStart(2, '0')}:00`
}
const START_TIME_OPTIONS = Array.from({ length: 28 }, (_, i) => slotIdxToStr(i))
const END_TIME_OPTIONS = Array.from({ length: 28 }, (_, i) => slotIdxToStr(i + 1))
const durationOptions = [{ value: 2, label: '1 小时' }, { value: 3, label: '1.5 小时' }, { value: 4, label: '2 小时' }, { value: 6, label: '3 小时' }]
const legends = [
  { cls: 'free', label: '可预订' }, { cls: 'hot', label: '黄金热门' }, { cls: 'picked', label: '已选择' },
  { cls: 'mine', label: '我的预订' }, { cls: 'waitlisted', label: '候补中' },
  { cls: 'full', label: '已约满(可候补)' }, { cls: 'match', label: '推荐空台' }
]

const quickDates = computed(() => {
  const weeks = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
  const specials = ['今天', '明天', '后天']
  return Array.from({ length: 5 }, (_, idx) => {
    const d = new Date()
    d.setDate(d.getDate() + idx)
    return { value: formatLocalDate(d), label: specials[idx] || weeks[d.getDay()], shortDate: `${d.getMonth() + 1}/${d.getDate()}` }
  })
})

const selectedDate = ref(defaultTomorrow())
const loadingGrid = ref(false)
const gridData = ref(null)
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

const selectedMap = reactive(new Map())
const submittingBooking = ref(false)
const asyncDialogVisible = ref(false)
const asyncPollTimedOut = ref(false)
const asyncResult = reactive({ requestId: '', status: '', orderId: null, orderNo: '', reason: '' })
let pollTimer = null

const activeStart = computed({
  get: () => (searchMode.value === 'exact' ? exactStart.value : windowStart.value),
  set: (v) => { if (searchMode.value === 'exact') exactStart.value = v; else windowStart.value = v }
})
const activeEnd = computed({
  get: () => (searchMode.value === 'exact' ? exactEnd.value : windowEnd.value),
  set: (v) => { if (searchMode.value === 'exact') exactEnd.value = v; else windowEnd.value = v }
})
const headerSlots = computed(() => gridData.value?.tables?.[0]?.slots || [])
const hasGridSlots = computed(() => headerSlots.value.length > 0)
const selectedList = computed(() =>
  Array.from(selectedMap.values()).sort((a, b) => (BigInt(a.slotId) < BigInt(b.slotId) ? -1 : BigInt(a.slotId) > BigInt(b.slotId) ? 1 : 0))
)
const totalSelectedAmount = computed(() => selectedList.value.reduce((s, i) => s + Number(i.price || 0), 0))
const hasHotSelected = computed(() => selectedList.value.some((i) => i.bookingMode === 'HOT_ASYNC'))
const canCreateMatchFromSelection = computed(() =>
  selectedList.value.length > 0
  && !selectedList.value.some((s) => s.tableType === 'ROBOT')
  && new Set(selectedList.value.map((s) => s.tableId)).size === 1
)
const asyncTagType = computed(() => {
  const s = asyncResult.status
  if (s === 'PENDING_PAYMENT' || s === 'SUCCESS' || s === 'BOOKED') return 'success'
  return s === 'FAILED' ? 'danger' : 'warning'
})
const asyncStatusLabel = computed(() =>
  ({ PROCESSING: '锁定中', PENDING_PAYMENT: '待支付', SUCCESS: '待支付', BOOKED: '已预订', FAILED: '未抢到' }[asyncResult.status] || asyncResult.status)
)
const asyncAlert = computed(() => {
  const s = asyncResult.status
  if (s === 'PROCESSING' && !asyncPollTimedOut.value) return { type: 'info', title: '系统正在为您锁定热门球台席位，请稍候...' }
  if (s === 'PENDING_PAYMENT' || s === 'SUCCESS') return { type: 'success', title: '锁台成功！请在 15 分钟内完成支付。' }
  if (s === 'FAILED') return { type: 'error', title: asyncResult.reason || '很抱歉，该时段已被其他球友抢先锁定，请重新选台。' }
  if (asyncPollTimedOut.value) return { type: 'warning', title: '当前排队人数较多，请稍后前往“我的订单”查看锁定结果。' }
  return null
})

const loadGrid = () => withLoading(loadingGrid, async () => {
  gridData.value = await slotApi.grid(props.venueId, selectedDate.value)
})

function selectQuickDate(val) {
  if (selectedDate.value !== val) {
    selectedDate.value = val
    onDateChange()
  }
}

function onDateChange() {
  selectedMap.clear()
  clearFilter()
  loadGrid()
}

const runSmartSearch = () => withLoading(searchingSlots, async () => {
  const hits = new Set()
  const base = { venueId: props.venueId, date: selectedDate.value, tableType: tableTypeFilter.value || undefined }
  if (searchMode.value === 'exact') {
    const list = await slotApi.availableExact({ ...base, startTime: exactStart.value, endTime: exactEnd.value })
    list.forEach((item) => item.slotIds.forEach((sid) => hits.add(sid)))
    filterSummary.value = `找到 ${list.length} 张全程空闲球台`
  } else {
    const list = await slotApi.availableWindow({ ...base, windowStart: windowStart.value, windowEnd: windowEnd.value, durationSlots: durationSlots.value })
    const slotMap = new Map((gridData.value?.tables || []).map((t) => [t.tableId, new Map(t.slots.map((s) => [s.slotIndex, s.slotId]))]))
    list.forEach((item) => {
      const tSlots = slotMap.get(item.tableId)
      if (!tSlots) return
      item.availableRanges.forEach((r) => {
        for (let idx = r.startSlotIndex; idx <= r.endSlotIndex; idx++) {
          const sid = tSlots.get(idx)
          if (sid) hits.add(sid)
        }
      })
    })
    filterSummary.value = `找到 ${list.length} 张可连打球台`
  }
  matchedSlotIds.value = hits
  filterSearched.value = true
})

function clearFilter() {
  filterSearched.value = false
  filterSummary.value = ''
  matchedSlotIds.value = new Set()
}

function courtCellText(cell) {
  if (selectedMap.has(cell.slotId)) return '已选'
  if (cell.status === 'OFFLINE') return '维护'
  if (cell.bookedByMe) return '已订'
  if (cell.waitlistedByMe) return '候补中'
  return cell.availableStock > 0 ? '可订' : '候补'
}

function cellClass(cell, tableType) {
  const isRobot = tableType === 'ROBOT'
  let stateCls = 'is-free'
  if (selectedMap.has(cell.slotId)) stateCls = 'is-selected'
  else if (cell.status === 'OFFLINE') stateCls = 'is-offline'
  else if (!isRobot && cell.bookedByMe) stateCls = 'is-mine'
  else if (!isRobot && cell.waitlistedByMe) stateCls = 'is-waitlisted'
  else if (cell.availableStock <= 0 || cell.status !== 'AVAILABLE') stateCls = 'is-full'
  else if (cell.bookingMode === 'HOT_ASYNC') stateCls = 'is-hot'
  return matchedSlotIds.value.has(cell.slotId) ? [stateCls, 'is-matched'] : [stateCls]
}

async function handleCellClick(row, cell) {
  if (selectedMap.has(cell.slotId)) return selectedMap.delete(cell.slotId)
  if (cell.status === 'OFFLINE') return ElMessage.info('该时段暂未开放预订')
  if (row.tableType !== 'ROBOT' && cell.bookedByMe) return ElMessage.info('您已预订或参与该时段，可前往“我的订单”查看详情')
  if (row.tableType !== 'ROBOT' && cell.waitlistedByMe) return ElMessage.info('您已在该时段候补队列中，可前往“我的订单”查看进度')
  if (cell.availableStock > 0 && cell.status === 'AVAILABLE') {
    return selectedMap.set(cell.slotId, {
      slotId: cell.slotId, tableId: row.tableId, tableName: row.tableName, tableType: row.tableType,
      startTime: cell.startTime, endTime: cell.endTime, price: cell.price, bookingMode: cell.bookingMode
    })
  }
  if (row.tableType === 'ROBOT') return ElMessage.info('该时段共享发球机已约满')

  try {
    await ElMessageBox.confirm(
      `${row.tableName} ${formatTime(cell.startTime)}-${formatTime(cell.endTime)} 当前已满。是否冻结 ${formatMoney(cell.price)} 加入候补排队？如有人退订将按序自动为您转正。`,
      '加入时段候补', { confirmButtonText: '确认候补', cancelButtonText: '取消', type: 'warning' }
    )
    const res = await waitlistApi.join(makeReqId('wl'), cell.slotId)
    ElMessage.success(`已加入候补，当前预估排第 ${res.currentRank} 位`)
    await Promise.all([loadGrid(), refreshMe()])
    emit('order-updated')
  } catch { /* cancel */ }
}

function triggerMatchRoom() {
  emit('create-match-with-slots', {
    date: selectedDate.value,
    slotIds: selectedList.value.map((s) => s.slotId),
    totalAmount: totalSelectedAmount.value,
    summary: selectedList.value.map((s) => `${s.tableName} ${formatTime(s.startTime)}-${formatTime(s.endTime)}`).join('、')
  })
}

const submitBooking = () => withLoading(submittingBooking, async () => {
  const res = await bookingApi.create(makeReqId('bk'), props.venueId, selectedList.value.map((s) => s.slotId))
  selectedMap.clear()
  if (res.bookingMode === 'NORMAL_SYNC') {
    ElMessage.success(`预订已生成（${res.orderNo}），请前往“我的订单”完成支付`)
    await loadGrid()
    emit('order-updated')
  } else {
    Object.assign(asyncResult, { requestId: res.requestId, status: res.status, orderId: res.orderId, orderNo: res.orderNo || '', reason: '' })
    asyncDialogVisible.value = true
    startPolling(res.requestId)
  }
})

function startPolling(requestId) {
  stopPolling()
  asyncPollTimedOut.value = false
  let tries = 0
  pollTimer = setInterval(async () => {
    tries++
    try {
      const st = await bookingApi.status(requestId, props.venueId)
      Object.assign(asyncResult, { status: st.status, orderId: st.orderId, orderNo: st.orderNo || '', reason: st.reason || '' })
      if (st.status !== 'PROCESSING' || tries >= 25) {
        if (st.status === 'PROCESSING' && tries >= 25) asyncPollTimedOut.value = true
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
  if (pollTimer) { clearInterval(pollTimer); pollTimer = null }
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
  await Promise.all([refreshMe(), loadGrid()])
  emit('order-updated')
}

watch(() => props.venueId, loadGrid, { immediate: true })
onUnmounted(stopPolling)
defineExpose({ loadGrid, selectedDate })
</script>

<style scoped>
.date-pill { border: 1px solid var(--dl-line); background: #f8fafc; padding: 6px 14px; border-radius: 12px; cursor: pointer; display: flex; flex-direction: column; align-items: center; min-width: 68px; transition: all 0.16s ease; }
.date-pill:hover { border-color: #93c5fd; background: #ffffff; }
.date-pill.active { border-color: var(--dl-blue); background: var(--dl-blue); color: #ffffff; box-shadow: 0 6px 14px rgba(37, 99, 235, 0.22); }
.pill-week { font-size: 11px; opacity: 0.8; }
.pill-day { font-size: 13px; margin-top: 1px; }
.legend-strip { gap: 12px; font-size: 12px; color: var(--dl-muted); }
.legend-chip { display: inline-flex; align-items: center; gap: 5px; }
.swatch { width: 11px; height: 11px; border-radius: 3px; display: inline-block; }
.swatch.free { background: #ecfdf5; border: 1px solid #34d399; }
.swatch.hot { background: #fff7ed; border: 1px solid #fb923c; }
.swatch.picked { background: #2563eb; }
.swatch.mine { background: #eef2ff; border: 1px solid #6366f1; }
.swatch.waitlisted { background: #faf5ff; border: 1px solid #c084fc; }
.swatch.full { background: #f1f5f9; border: 1px solid #cbd5e1; }
.swatch.match { background: #ffffff; border: 2px solid #10b981; }
.finder-bar { padding-top: 14px; border-top: 1px solid #f1f5f9; }
.finder-label { display: inline-flex; align-items: center; gap: 6px; font-size: 13px; font-weight: 700; color: var(--dl-ink); }
.sep-text { font-size: 12px; color: var(--dl-muted); }
.finder-summary { font-size: 13px; font-weight: 600; color: #059669; margin-left: 4px; }
.matrix-scroll { overflow-x: auto; padding-bottom: 4px; }
.court-matrix { border-collapse: separate; border-spacing: 4px; width: max-content; min-width: 100%; }
.head-court-col { min-width: 210px; text-align: left; padding: 10px 12px; font-size: 13px; color: var(--dl-slate); background: #f8fafc; border-radius: 10px; }
.slot-th { min-width: 54px; padding: 6px 4px; text-align: center; background: #f8fafc; border-radius: 8px; }
.slot-th.is-peak { background: #fff7ed; color: #c2410c; }
.th-time { font-size: 12px; font-weight: 600; }
.th-peak { font-size: 10px; color: #ea580c; }
.court-info-td { padding: 10px 12px; border-radius: 10px; border: 1px solid #f1f5f9; box-shadow: 4px 0 10px rgba(15, 23, 42, 0.03); }
.court-title { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 13px; font-weight: 700; color: var(--dl-ink); }
.court-meta { font-size: 11px; color: var(--dl-muted); margin-top: 4px; }
.robot-hint { color: #059669; }
.slot-td { min-width: 54px; height: 48px; text-align: center; border-radius: 9px; cursor: pointer; user-select: none; padding: 4px 2px; transition: transform 0.12s ease, box-shadow 0.12s ease; }
.slot-td:hover { transform: translateY(-1px); }
.slot-td.is-free { background: #ecfdf5; border: 1px solid #a7f3d0; color: #065f46; }
.slot-td.is-hot { background: #fff7ed; border: 1px solid #fdba74; color: #9a3412; }
.slot-td.is-selected { background: #2563eb; border: 1px solid #1d4ed8; color: #ffffff; box-shadow: 0 4px 10px rgba(37, 99, 235, 0.25); }
.slot-td.is-mine { background: #eef2ff; border: 1px solid #818cf8; color: #3730a3; }
.slot-td.is-waitlisted { background: #faf5ff; border: 1px solid #d8b4fe; color: #7e22ce; }
.slot-td.is-full { background: #f1f5f9; border: 1px solid #e2e8f0; color: #94a3b8; }
.slot-td.is-offline { background: #f8fafc; border: 1px dashed #cbd5e1; color: #cbd5e1; cursor: not-allowed; }
.slot-td.is-matched { box-shadow: 0 0 0 2px #10b981; }
.td-price { font-size: 12px; font-weight: 700; }
.td-state { font-size: 10px; margin-top: 2px; opacity: 0.9; }
.checkout-dock { position: fixed; left: 0; right: 0; bottom: 16px; z-index: 35; padding: 0 24px; }
.dock-inner { max-width: 1332px; margin: 0 auto; background: rgba(15, 23, 42, 0.94); backdrop-filter: blur(12px); color: #ffffff; border-radius: 18px; padding: 14px 20px; gap: 16px; box-shadow: 0 18px 40px rgba(15, 23, 42, 0.28); }
.dock-headline { font-size: 14px; margin-bottom: 6px; }
.dock-tags { display: flex; flex-wrap: wrap; gap: 6px; }
.dock-total { margin-right: 8px; display: flex; align-items: baseline; gap: 6px; }
.dock-total span { font-size: 12px; color: #cbd5e1; }
.dock-total strong { font-size: 22px; color: #fde047; }
.async-box { display: flex; flex-direction: column; gap: 12px; }
.async-row { display: flex; align-items: center; justify-content: space-between; font-size: 14px; color: var(--dl-slate); }
</style>
