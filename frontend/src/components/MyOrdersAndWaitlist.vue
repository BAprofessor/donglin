<template>
  <div class="orders-waitlist">
    <div v-if="!authState.token" class="section-card">
      <el-empty description="登录后查看您的预订订单与候补排队记录" />
    </div>

    <template v-else>
      <!-- 我的订单 -->
      <div class="section-card">
        <div class="panel-header">
          <div>
            <h3>我的预订订单</h3>
            <span class="sub-tip">退订后将自动发送 SLOT_RELEASED 顺序消息给候补队列（无候补时归还公海池）</span>
          </div>
          <el-button size="small" :loading="loading" @click="loadAll">
            <el-icon><Refresh /></el-icon>
            刷新列表
          </el-button>
        </div>

        <el-table :data="orders" v-loading="loading" border size="small">
          <el-table-column prop="orderNo" label="订单号" min-width="170">
            <template #default="{ row }">
              <span class="mono-text">{{ row.orderNo }}</span>
            </template>
          </el-table-column>
          <el-table-column label="订单类型" width="115">
            <template #default="{ row }">
              <el-tag size="small" :type="orderTypeTag(row.orderType)">
                {{ orderTypeLabel(row.orderType) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="slotCount" label="时段数" width="75" align="center" />
          <el-table-column label="总金额" width="95">
            <template #default="{ row }">¥{{ Number(row.totalAmount).toFixed(2) }}</template>
          </el-table-column>
          <el-table-column label="状态机状态" width="165">
            <template #default="{ row }">
              <el-tag size="small" :type="orderStatusTag(row.status)" effect="dark">
                {{ row.status }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="截止时间" width="155">
            <template #default="{ row }">{{ formatDateTime(row.expireTime) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="210" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="viewOrderDetail(row.id)">明细</el-button>
              <el-button
                v-if="row.status === 'PENDING_PAYMENT'"
                link
                type="success"
                size="small"
                @click="handlePay(row.id)"
              >
                支付
              </el-button>
              <el-button
                v-if="row.status === 'PENDING_PAYMENT' || row.status === 'BOOKED' || row.status === 'MATCHING_PAID'"
                link
                type="danger"
                size="small"
                @click="handleCancelOrder(row.id)"
              >
                退订释放
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <!-- 我的候补 -->
      <div class="section-card">
        <div class="panel-header">
          <div>
            <h3>我的热门时段候补队列</h3>
            <span class="sub-tip">按排队时间戳与守约信用分排序，转正后自动生成 WAITLIST_TURN 正式订单</span>
          </div>
        </div>

        <el-table :data="waitlists" v-loading="loading" border size="small">
          <el-table-column label="候补单ID" min-width="175">
            <template #default="{ row }">
              <span class="mono-text">{{ row.id }}</span>
            </template>
          </el-table-column>
          <el-table-column label="目标槽位ID" min-width="175">
            <template #default="{ row }">
              <span class="mono-text">{{ row.slotId }}</span>
            </template>
          </el-table-column>
          <el-table-column label="冻结金额" width="95">
            <template #default="{ row }">¥{{ Number(row.frozenAmount).toFixed(2) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="120">
            <template #default="{ row }">
              <el-tag size="small" :type="waitlistStatusTag(row.status)" effect="dark">
                {{ row.status }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="转正订单ID" min-width="175">
            <template #default="{ row }">
              <span class="mono-text">{{ row.fulfilledOrderId || '-' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="160" fixed="right">
            <template #default="{ row }">
              <el-button
                v-if="row.status === 'WAITING'"
                link
                type="primary"
                size="small"
                @click="checkRank(row.slotId)"
              >
                查实时位次
              </el-button>
              <el-button
                v-if="row.status === 'WAITING'"
                link
                type="danger"
                size="small"
                @click="handleCancelWaitlist(row.id)"
              >
                取消候补
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </template>

    <!-- 订单明细弹窗 -->
    <el-dialog v-model="detailVisible" title="订单时段明细" width="520px">
      <template v-if="orderDetail">
        <p>订单号：<strong class="mono-text">{{ orderDetail.order.orderNo }}</strong> · 状态：{{ orderDetail.order.status }}</p>
        <el-table :data="orderDetail.items" size="small" border>
          <el-table-column prop="slotId" label="槽位ID" min-width="165" />
          <el-table-column prop="tableId" label="球台ID" width="75" />
          <el-table-column prop="bookingDate" label="日期" width="105" />
          <el-table-column prop="slotIndex" label="槽序号" width="70" />
          <el-table-column prop="itemStatus" label="明细状态" width="95" />
        </el-table>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bookingApi, waitlistApi } from '../api/donglin'
import { authState, refreshMe } from '../stores/auth'

const emit = defineEmits(['data-changed'])

const loading = ref(false)
const orders = ref([])
const waitlists = ref([])
const detailVisible = ref(false)
const orderDetail = ref(null)

function formatDateTime(dt) {
  return dt ? String(dt).replace('T', ' ').slice(0, 16) : ''
}

function orderTypeLabel(type) {
  if (type === 'FULL_RENT') return '整租连场'
  if (type === 'MATCH_PLAY') return '积分约球'
  if (type === 'WAITLIST_TURN') return '候补转正'
  return type
}

function orderTypeTag(type) {
  if (type === 'WAITLIST_TURN') return 'success'
  if (type === 'MATCH_PLAY') return 'warning'
  return 'primary'
}

function orderStatusTag(status) {
  if (status === 'BOOKED' || status === 'COMPLETED') return 'success'
  if (status === 'PENDING_PAYMENT' || status === 'MATCHING_PAID') return 'warning'
  return 'info'
}

function waitlistStatusTag(status) {
  if (status === 'FULFILLED') return 'success'
  if (status === 'WAITING') return 'warning'
  return 'info'
}

async function loadAll() {
  if (!authState.token) {
    orders.value = []
    waitlists.value = []
    return
  }
  loading.value = true
  try {
    const [oList, wList] = await Promise.all([bookingApi.my(), waitlistApi.my()])
    orders.value = oList || []
    waitlists.value = wList || []
  } finally {
    loading.value = false
  }
}

async function viewOrderDetail(orderId) {
  orderDetail.value = await bookingApi.detail(orderId)
  detailVisible.value = true
}

async function handlePay(orderId) {
  await bookingApi.pay(orderId)
  ElMessage.success('支付成功！')
  await refreshMe()
  await loadAll()
  emit('data-changed')
}

async function handleCancelOrder(orderId) {
  try {
    await ElMessageBox.confirm(
      '确认退订该订单吗？若已支付将全额退还至账户余额（约球单将同步关闭拼台室），同时向 RocketMQ 发送 SLOT_RELEASED 顺序消息给候补队列。',
      '退订确认',
      { confirmButtonText: '确认退订', cancelButtonText: '取消', type: 'warning' }
    )
    await bookingApi.cancel(orderId)
    ElMessage.success('退订成功，已触发 SLOT_RELEASED 事件')
    await refreshMe()
    await loadAll()
    // 短暂延时后再通知主屏刷新一次，便于看到异步顺序消费者回补后的库存与 BitMap
    setTimeout(() => emit('data-changed'), 600)
  } catch {
    // 取消确认
  }
}

async function checkRank(slotId) {
  const res = await waitlistApi.rank(slotId)
  ElMessage.info(`当前在槽位 ${slotId} 候补池排第 ${res.rank ?? '-'} 位（共 ${res.totalWaiting} 人等待）`)
}

async function handleCancelWaitlist(waitlistId) {
  await waitlistApi.cancel(waitlistId)
  ElMessage.success('已取消候补，冻结金额已退回账户（可随时重新排队该槽位）')
  await refreshMe()
  await loadAll()
}

watch(
  () => authState.token,
  () => loadAll(),
  { immediate: true }
)

defineExpose({ loadAll })
</script>

<style scoped>
.orders-waitlist {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.panel-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
  gap: 12px;
  flex-wrap: wrap;
}

.panel-header h3 {
  margin: 0;
  font-size: 16px;
  color: #0f2942;
}

.sub-tip {
  font-size: 12px;
  color: #64748b;
}
</style>
