<template>
  <div class="stack-col">
    <div class="surface-card">
      <div class="section-heading">
        <div>
          <h3>我的预订订单</h3>
          <div class="section-sub">支持未开赛场次的在线支付与退订释放</div>
        </div>
        <el-button size="small" :loading="loading" @click="loadAll"><el-icon><Refresh /></el-icon>刷新列表</el-button>
      </div>

      <el-table :data="orders" v-loading="loading" stripe>
        <el-table-column prop="orderNo" label="订单号" min-width="180">
          <template #default="{ row }"><span class="mono-text">{{ row.orderNo }}</span></template>
        </el-table-column>
        <el-table-column label="预订类型" width="110">
          <template #default="{ row }">
            <el-tag size="small" :type="row.orderType === 'WAITLIST_TURN' ? 'success' : row.orderType === 'MATCH_PLAY' ? 'warning' : 'primary'" effect="light">
              {{ orderTypeLabel(row.orderType) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="slotCount" label="时段数" width="85" align="center" />
        <el-table-column label="订单金额" width="105">
          <template #default="{ row }"><strong>{{ formatMoney(row.totalAmount) }}</strong></template>
        </el-table-column>
        <el-table-column label="状态" width="115">
          <template #default="{ row }">
            <el-tag size="small" :type="orderStatusTag(row.status)" effect="dark">{{ orderStatusLabel(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="截止时间" width="160">
          <template #default="{ row }">{{ formatDateTime(row.expireTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="210" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="viewOrderDetail(row.id)">详情</el-button>
            <el-button v-if="row.status === 'PENDING_PAYMENT'" link type="success" size="small" @click="handlePay(row.id)">立即支付</el-button>
            <el-button v-if="canCancelOrder(row.status)" link type="danger" size="small" @click="handleCancelOrder(row.id)">退订</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <div class="surface-card">
      <div class="section-heading">
        <div>
          <h3>我的候补排队</h3>
          <div class="section-sub">满场候补单将在有人退订时自动按序转正，过期自动退还冻结金额</div>
        </div>
      </div>

      <el-table :data="waitlists" v-loading="loading" stripe>
        <el-table-column label="候补单号" min-width="175"><template #default="{ row }"><span class="mono-text">{{ row.id }}</span></template></el-table-column>
        <el-table-column label="时段编号" min-width="175"><template #default="{ row }"><span class="mono-text">{{ row.slotId }}</span></template></el-table-column>
        <el-table-column label="冻结金额" width="105"><template #default="{ row }">{{ formatMoney(row.frozenAmount) }}</template></el-table-column>
        <el-table-column label="状态" width="105">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 'FULFILLED' ? 'success' : row.status === 'WAITING' ? 'warning' : 'info'" effect="dark">
              {{ waitlistStatusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="截止时间" width="160"><template #default="{ row }">{{ formatDateTime(row.expireTime) }}</template></el-table-column>
        <el-table-column label="操作" width="170" fixed="right">
          <template #default="{ row }">
            <template v-if="row.status === 'WAITING'">
              <el-button link type="primary" size="small" @click="checkRank(row.slotId)">查看排位</el-button>
              <el-button link type="danger" size="small" @click="handleCancelWaitlist(row.id)">取消候补</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="detailVisible" title="订单场次明细" width="540px">
      <template v-if="orderDetail">
        <div class="order-detail-meta flex-between">
          <span>订单号：<strong class="mono-text">{{ orderDetail.order.orderNo }}</strong></span>
          <el-tag size="small">{{ orderStatusLabel(orderDetail.order.status) }}</el-tag>
        </div>
        <el-table :data="orderDetail.items" size="small" border>
          <el-table-column prop="bookingDate" label="日期" width="110" />
          <el-table-column prop="tableId" label="球台ID" width="80" />
          <el-table-column label="时间段" width="120"><template #default="{ row }">{{ slotIndexToRange(row.slotIndex) }}</template></el-table-column>
          <el-table-column label="价格" width="90"><template #default="{ row }">{{ formatMoney(row.price) }}</template></el-table-column>
          <el-table-column label="状态"><template #default="{ row }">{{ row.itemStatus === 'LOCKED' ? '已锁定' : '已释放' }}</template></el-table-column>
        </el-table>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bookingApi, waitlistApi } from '../api/donglin'
import { refreshMe } from '../stores/auth'
import {
  canCancelOrder, formatDateTime, formatMoney, orderStatusLabel, orderStatusTag,
  orderTypeLabel, waitlistStatusLabel, withLoading
} from '../utils/common'

const emit = defineEmits(['data-changed'])
const loading = ref(false)
const orders = ref([])
const waitlists = ref([])
const detailVisible = ref(false)
const orderDetail = ref(null)

function slotIndexToRange(idx) {
  const start = 8 * 60 + Number(idx) * 30
  const fmt = (m) => `${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`
  return `${fmt(start)}-${fmt(start + 30)}`
}

const loadAll = () => withLoading(loading, async () => {
  const [oList, wList] = await Promise.all([bookingApi.my(), waitlistApi.my()])
  orders.value = oList || []
  waitlists.value = wList || []
})

async function viewOrderDetail(orderId) {
  orderDetail.value = await bookingApi.detail(orderId)
  detailVisible.value = true
}

async function handlePay(orderId) {
  await bookingApi.pay(orderId)
  ElMessage.success('支付成功，球台已为您锁定')
  await Promise.all([refreshMe(), loadAll()])
  emit('data-changed')
}

async function handleCancelOrder(orderId) {
  try {
    await ElMessageBox.confirm(
      '确认退订该订单吗？若已支付将全额退还至账户余额（约球单将同步关闭拼台室）并释放场次。',
      '确认退订', { confirmButtonText: '确认退订', cancelButtonText: '取消', type: 'warning' }
    )
    await bookingApi.cancel(orderId)
    ElMessage.success('已退订并释放场次')
    await Promise.all([refreshMe(), loadAll()])
    setTimeout(() => emit('data-changed'), 500)
  } catch { /* cancel */ }
}

async function checkRank(slotId) {
  const res = await waitlistApi.rank(slotId)
  ElMessage.info(`当前排第 ${res.rank ?? '-'} 位（共 ${res.totalWaiting} 人排队中）`)
}

async function handleCancelWaitlist(waitlistId) {
  await waitlistApi.cancel(waitlistId)
  ElMessage.success('已取消候补，冻结金额已退回账户')
  await Promise.all([refreshMe(), loadAll()])
}

onMounted(loadAll)
defineExpose({ loadAll })
</script>

<style scoped>
.order-detail-meta { margin-bottom: 12px; font-size: 13px; }
</style>
