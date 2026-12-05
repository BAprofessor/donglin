<template>
  <div class="admin-layout">
    <!-- 左侧工作台导航 -->
    <aside class="admin-sidebar surface-card">
      <div class="side-title">管理导航</div>
      <button
        v-for="item in menuItems"
        :key="item.key"
        type="button"
        class="side-item"
        :class="{ active: section === item.key }"
        @click="switchSection(item.key)"
      >
        <el-icon><component :is="item.icon" /></el-icon>
        <span>{{ item.label }}</span>
      </button>
    </aside>

    <!-- 右侧主内容区 -->
    <section class="admin-main">
      <!-- 1. 运营概览 -->
      <template v-if="section === 'overview'">
        <div class="surface-card">
          <div class="section-heading">
            <div>
              <h3>球馆运营概览</h3>
              <div class="section-sub">实时掌握营收、热门订单与场地使用状况</div>
            </div>
            <div class="head-actions">
              <el-date-picker
                v-model="statDate"
                type="date"
                value-format="YYYY-MM-DD"
                :clearable="false"
                style="width: 150px"
                @change="loadDashboard"
              />
              <el-button :loading="loadingDashboard" @click="loadDashboard">
                <el-icon><Refresh /></el-icon>
                刷新
              </el-button>
            </div>
          </div>

          <div v-if="dashboard" class="kpi-grid">
            <div class="kpi-card accent-blue">
              <span class="kpi-label">累计有效营收</span>
              <strong class="kpi-value">¥{{ Number(dashboard.totalRevenue || 0).toFixed(2) }}</strong>
              <span class="kpi-sub">今日新增订单 {{ dashboard.todayOrders }} 笔</span>
            </div>
            <div class="kpi-card accent-orange">
              <span class="kpi-label">热门时段订单</span>
              <strong class="kpi-value">{{ dashboard.hotOrders }}</strong>
              <span class="kpi-sub">全部订单共 {{ dashboard.totalOrders }} 笔</span>
            </div>
            <div class="kpi-card accent-mint">
              <span class="kpi-label">营业中球桌</span>
              <strong class="kpi-value">{{ dashboard.activeTables }}</strong>
              <span class="kpi-sub">维护中 {{ dashboard.maintenanceTables }} 张</span>
            </div>
            <div class="kpi-card accent-slate">
              <span class="kpi-label">当前活跃事务</span>
              <strong class="kpi-value">{{ dashboard.activeBookings }}</strong>
              <span class="kpi-sub">候补 {{ dashboard.waitingCount }} 人 · 约球 {{ dashboard.matchingRooms }} 局</span>
            </div>
          </div>

          <div v-if="dashboard" class="rate-grid">
            <div class="rate-box">
              <div class="rate-head">
                <span>{{ dashboard.statDate }} 全天场次占用率</span>
                <strong>{{ dashboard.dayOccupiedSlots }} / {{ dashboard.dayTotalSlots }} 槽</strong>
              </div>
              <el-progress
                :percentage="calcPercent(dashboard.dayOccupiedSlots, dashboard.dayTotalSlots)"
                :stroke-width="10"
              />
            </div>

            <div class="rate-box">
              <div class="rate-head">
                <span>{{ dashboard.statDate }} 黄金热门时段占用率</span>
                <strong>{{ dashboard.dayHotOccupiedSlots }} / {{ dashboard.dayHotSlots }} 槽</strong>
              </div>
              <el-progress
                :percentage="calcPercent(dashboard.dayHotOccupiedSlots, dashboard.dayHotSlots)"
                status="warning"
                :stroke-width="10"
              />
            </div>
          </div>
        </div>
      </template>

      <!-- 2. 订单与热门订单管理 -->
      <template v-else-if="section === 'orders'">
        <div class="surface-card">
          <div class="section-heading">
            <div>
              <h3>订单与热门订单管理</h3>
              <div class="section-sub">支持按热门时段、订单状态筛选，并可查看明细或代客强制退单</div>
            </div>
            <el-button :loading="loadingOrders" @click="loadOrders">
              <el-icon><Refresh /></el-icon>
              刷新订单
            </el-button>
          </div>

          <div class="filter-toolbar">
            <el-segmented v-model="orderFilterPreset" :options="orderFilterOptions" @change="loadOrders" />
            <el-input
              v-model="orderKeyword"
              placeholder="搜索订单号 / 球友昵称 / 手机号 / 球台"
              clearable
              style="width: 280px"
              @keyup.enter="loadOrders"
              @clear="loadOrders"
            >
              <template #append>
                <el-button @click="loadOrders"><el-icon><Search /></el-icon></el-button>
              </template>
            </el-input>
          </div>

          <el-table :data="orders" v-loading="loadingOrders" stripe>
            <el-table-column prop="orderNo" label="订单号" min-width="175">
              <template #default="{ row }">
                <div class="order-no-cell">
                  <span class="mono-text">{{ row.orderNo }}</span>
                  <el-tag v-if="row.hotOrder" size="small" type="warning" effect="dark">热门</el-tag>
                </div>
              </template>
            </el-table-column>

            <el-table-column label="下单球友" min-width="150">
              <template #default="{ row }">
                <div class="customer-cell">
                  <strong>{{ row.nickname }}</strong>
                  <span>{{ row.phone }}</span>
                </div>
              </template>
            </el-table-column>

            <el-table-column prop="slotSummary" label="场次摘要" min-width="230" show-overflow-tooltip />

            <el-table-column label="类型" width="95">
              <template #default="{ row }">{{ orderTypeLabel(row.orderType) }}</template>
            </el-table-column>

            <el-table-column label="金额" width="95">
              <template #default="{ row }">
                <strong>¥{{ Number(row.totalAmount).toFixed(2) }}</strong>
              </template>
            </el-table-column>

            <el-table-column label="状态" width="110">
              <template #default="{ row }">
                <el-tag size="small" :type="orderStatusTag(row.status)" effect="dark">
                  {{ orderStatusLabel(row.status) }}
                </el-tag>
              </template>
            </el-table-column>

            <el-table-column label="操作" width="175" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" size="small" @click="openOrderDetail(row.id)">详情</el-button>
                <el-button
                  v-if="row.status === 'PENDING_PAYMENT' || row.status === 'BOOKED' || row.status === 'MATCHING_PAID'"
                  link
                  type="danger"
                  size="small"
                  @click="forceCancelOrder(row)"
                >
                  强制退单
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </template>

      <!-- 3. 球桌与号源状况 -->
      <template v-else-if="section === 'tables'">
        <div class="surface-card">
          <div class="section-heading">
            <div>
              <h3>球桌与设备状况</h3>
              <div class="section-sub">管理球台名称、单槽定价与营业/维护状态</div>
            </div>
            <div class="head-actions">
              <el-date-picker
                v-model="tableDate"
                type="date"
                value-format="YYYY-MM-DD"
                :clearable="false"
                style="width: 150px"
                @change="loadTablesAndSlots"
              />
              <el-button :loading="loadingTables" @click="loadTablesAndSlots">
                <el-icon><Refresh /></el-icon>
                刷新
              </el-button>
            </div>
          </div>

          <div class="tables-grid" v-loading="loadingTables">
            <div v-for="t in tables" :key="t.id" class="table-card">
              <div class="table-card-head">
                <div>
                  <span class="table-no">#{{ t.tableNo }}</span>
                  <strong class="table-title">{{ t.tableName }}</strong>
                </div>
                <el-tag :type="t.status === 'ACTIVE' ? 'success' : 'danger'" size="small" effect="light">
                  {{ t.status === 'ACTIVE' ? '营业中' : '维护中' }}
                </el-tag>
              </div>

              <div class="table-card-meta">
                <span>类型：{{ tableTypeLabel(t.tableType) }}</span>
                <span>单价：<strong>¥{{ Number(t.baseSlotPrice).toFixed(2) }}</strong>/半小时</span>
                <span>总库存：{{ t.totalStock }}</span>
              </div>

              <div class="table-card-stats">
                <span>{{ tableDate }} 号源：共 {{ t.dayTotalSlots }} 槽</span>
                <span>可约 {{ t.dayAvailableSlots }} · 已订 {{ t.dayLockedSlots }} · 下架 {{ t.dayOfflineSlots }}</span>
              </div>

              <div class="table-card-actions">
                <el-button size="small" @click="openEditTable(t)">
                  <el-icon><Edit /></el-icon>
                  编辑配置
                </el-button>
                <el-button
                  size="small"
                  :type="t.status === 'ACTIVE' ? 'warning' : 'success'"
                  plain
                  @click="toggleTableStatus(t)"
                >
                  {{ t.status === 'ACTIVE' ? '设为维护' : '恢复营业' }}
                </el-button>
              </div>
            </div>
          </div>
        </div>

        <div class="surface-card" style="margin-top: 16px">
          <div class="section-heading">
            <div>
              <h3>{{ tableDate }} 场次放号与时段调控</h3>
              <div class="section-sub">点击任意时段格可调整“热门时段/常规时段”或“开放/下架维护”</div>
            </div>
            <div class="head-actions">
              <el-checkbox v-model="markGoldenHot">18:00-22:00 设为黄金热门</el-checkbox>
              <el-button type="primary" :loading="generatingSlots" @click="handleGenerateSlots">
                <el-icon><Plus /></el-icon>
                生成当日号源
              </el-button>
            </div>
          </div>

          <div v-loading="loadingSlotGrid">
            <el-empty
              v-if="!loadingSlotGrid && (!adminSlotGrid || !adminSlotGrid.tables?.length || !adminSlotGrid.tables[0]?.slots?.length)"
              description="该日尚未生成号源，点击右上角“生成当日号源”即可一键开放"
            />
            <div v-else-if="adminSlotGrid?.tables?.length && adminSlotGrid.tables[0]?.slots?.length" class="admin-grid-scroll">
              <table class="admin-matrix">
                <thead>
                  <tr>
                    <th class="sticky-col th-name">球台 / 设备</th>
                    <th v-for="h in adminHeaderSlots" :key="h.slotIndex" class="th-slot">
                      {{ formatTime(h.startTime) }}
                    </th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="row in adminAllRows" :key="row.tableId">
                    <td class="sticky-col td-name">{{ row.tableName }}</td>
                    <td
                      v-for="cell in row.slots"
                      :key="cell.slotId"
                      class="admin-slot-cell"
                      :class="adminCellClass(cell)"
                      @click="openEditSlot(row, cell)"
                    >
                      <div>{{ cell.bookingMode === 'HOT_ASYNC' ? '热' : '常' }}</div>
                      <div class="sub-s">
                        {{ cell.status === 'OFFLINE' ? '停' : (cell.availableStock > 0 ? `余${cell.availableStock}` : '满') }}
                      </div>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>
        </div>
      </template>

      <!-- 4. 球友管理 -->
      <template v-else-if="section === 'users'">
        <div class="surface-card">
          <div class="section-heading">
            <div>
              <h3>注册球友管理</h3>
              <div class="section-sub">查看会员积分与余额状态，支持充值演示或停用账号</div>
            </div>
            <div class="head-actions">
              <el-input
                v-model="userKeyword"
                placeholder="搜索用户名 / 昵称 / 手机号"
                clearable
                style="width: 240px"
                @keyup.enter="loadUsers"
                @clear="loadUsers"
              />
              <el-button :loading="loadingUsers" @click="loadUsers">
                <el-icon><Refresh /></el-icon>
                刷新
              </el-button>
            </div>
          </div>

          <el-table :data="users" v-loading="loadingUsers" stripe>
            <el-table-column prop="username" label="用户名" width="120" />
            <el-table-column prop="nickname" label="昵称" min-width="140" />
            <el-table-column prop="phone" label="手机号" width="130" />
            <el-table-column label="角色" width="95">
              <template #default="{ row }">
                <el-tag size="small" :type="row.role === 'ADMIN' ? 'danger' : 'info'">
                  {{ row.role === 'ADMIN' ? '管理员' : '球友' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="eloScore" label="积分" width="85" align="center" />
            <el-table-column prop="creditScore" label="信用" width="80" align="center" />
            <el-table-column label="余额" width="110">
              <template #default="{ row }">¥{{ Number(row.balance || 0).toFixed(2) }}</template>
            </el-table-column>
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === 'ACTIVE' ? 'success' : 'danger'">
                  {{ row.status === 'ACTIVE' ? '正常' : '停用' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="220" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" size="small" @click="rechargeUser(row)">充值¥200</el-button>
                <el-button
                  v-if="row.id !== authState.user?.id"
                  link
                  :type="row.status === 'ACTIVE' ? 'danger' : 'success'"
                  size="small"
                  @click="toggleUserStatus(row)"
                >
                  {{ row.status === 'ACTIVE' ? '停用' : '启用' }}
                </el-button>
                <el-button
                  v-if="row.id !== authState.user?.id && row.role !== 'ADMIN'"
                  link
                  type="danger"
                  size="small"
                  @click="handleDeleteUser(row)"
                >
                  删除
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </template>
    </section>

    <!-- 订单详情弹窗 -->
    <el-dialog v-model="orderDetailVisible" title="订单详情" width="580px">
      <template v-if="orderDetail">
        <div class="detail-summary">
          <span>订单号：<strong class="mono-text">{{ orderDetail.order.orderNo }}</strong></span>
          <span>球友：{{ orderDetail.customerNickname }}（{{ orderDetail.customerPhone }}）</span>
          <el-tag size="small">{{ orderStatusLabel(orderDetail.order.status) }}</el-tag>
        </div>
        <el-table :data="orderDetail.items" size="small" border>
          <el-table-column prop="tableName" label="球台" min-width="150" />
          <el-table-column prop="bookingDate" label="日期" width="105" />
          <el-table-column label="时间" width="110">
            <template #default="{ row }">{{ formatTime(row.startTime) }}-{{ formatTime(row.endTime) }}</template>
          </el-table-column>
          <el-table-column label="热度" width="75">
            <template #default="{ row }">{{ row.bookingMode === 'HOT_ASYNC' ? '热门' : '常规' }}</template>
          </el-table-column>
          <el-table-column label="价格" width="80">
            <template #default="{ row }">¥{{ Number(row.price).toFixed(2) }}</template>
          </el-table-column>
        </el-table>
      </template>
    </el-dialog>

    <!-- 编辑球桌弹窗 -->
    <el-dialog v-model="editTableVisible" title="编辑球桌配置" width="440px">
      <el-form :model="editTableForm" label-width="92px">
        <el-form-item label="球台名称">
          <el-input v-model="editTableForm.tableName" />
        </el-form-item>
        <el-form-item label="球台类型">
          <el-select v-model="editTableForm.tableType" style="width: 100%">
            <el-option label="彩虹 VIP 球台" value="VIP_RAINBOW" />
            <el-option label="比赛训练台" value="NORMAL_TRAIN" />
            <el-option label="共享发球机" value="ROBOT" />
          </el-select>
        </el-form-item>
        <el-form-item label="单槽定价">
          <el-input-number v-model="editTableForm.baseSlotPrice" :min="1" :max="999" :step="5" />
        </el-form-item>
        <el-form-item label="总库存">
          <el-input-number v-model="editTableForm.totalStock" :min="1" :max="20" />
        </el-form-item>
        <el-form-item label="营业状态">
          <el-radio-group v-model="editTableForm.status">
            <el-radio value="ACTIVE">营业中</el-radio>
            <el-radio value="MAINTENANCE">维护中</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editTableVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingTable" @click="saveTable">保存配置</el-button>
      </template>
    </el-dialog>

    <!-- 调控时间槽弹窗 -->
    <el-dialog v-model="editSlotVisible" title="时段号源调控" width="420px">
      <el-form :model="editSlotForm" label-width="92px">
        <el-form-item label="所属球台">
          <span>{{ editSlotForm.tableName }} · {{ editSlotForm.timeLabel }}</span>
        </el-form-item>
        <el-form-item label="时段属性">
          <el-radio-group v-model="editSlotForm.bookingMode">
            <el-radio value="NORMAL_SYNC">常规时段</el-radio>
            <el-radio value="HOT_ASYNC">黄金热门时段</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="开放状态">
          <el-radio-group v-model="editSlotForm.status">
            <el-radio value="AVAILABLE">开放预订</el-radio>
            <el-radio value="OFFLINE">暂停维护</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editSlotVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingSlot" @click="saveSlot">应用更改</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '../api/donglin'
import { authState } from '../stores/auth'

const props = defineProps({
  venueId: {
    type: [Number, String],
    default: 1
  }
})

function formatLocalDate(dateObj) {
  const y = dateObj.getFullYear()
  const m = String(dateObj.getMonth() + 1).padStart(2, '0')
  const d = String(dateObj.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

function defaultTomorrow() {
  const d = new Date()
  d.setDate(d.getDate() + 1)
  return formatLocalDate(d)
}

const menuItems = [
  { key: 'overview', label: '运营概览', icon: 'DataBoard' },
  { key: 'orders', label: '订单与热门订单', icon: 'Tickets' },
  { key: 'tables', label: '球桌与号源状况', icon: 'Grid' },
  { key: 'users', label: '球友管理', icon: 'UserFilled' }
]

const section = ref('overview')

// 1. 概览
const statDate = ref(defaultTomorrow())
const loadingDashboard = ref(false)
const dashboard = ref(null)

// 2. 订单
const orderFilterPreset = ref('ALL')
const orderFilterOptions = [
  { label: '全部订单', value: 'ALL' },
  { label: '热门订单', value: 'HOT' },
  { label: '待支付', value: 'PENDING_PAYMENT' },
  { label: '已预订', value: 'BOOKED' },
  { label: '积分约球', value: 'MATCH_PLAY' }
]
const orderKeyword = ref('')
const loadingOrders = ref(false)
const orders = ref([])
const orderDetailVisible = ref(false)
const orderDetail = ref(null)

// 3. 球桌与号源
const tableDate = ref(defaultTomorrow())
const loadingTables = ref(false)
const tables = ref([])
const loadingSlotGrid = ref(false)
const adminSlotGrid = ref(null)
const markGoldenHot = ref(true)
const generatingSlots = ref(false)

const editTableVisible = ref(false)
const savingTable = ref(false)
const editTableForm = reactive({
  id: null,
  tableName: '',
  tableType: 'NORMAL_TRAIN',
  baseSlotPrice: 25,
  totalStock: 1,
  status: 'ACTIVE'
})

const editSlotVisible = ref(false)
const savingSlot = ref(false)
const editSlotForm = reactive({
  slotId: null,
  tableName: '',
  timeLabel: '',
  bookingMode: 'NORMAL_SYNC',
  status: 'AVAILABLE'
})

// 4. 球友
const userKeyword = ref('')
const loadingUsers = ref(false)
const users = ref([])

const adminHeaderSlots = computed(() => adminSlotGrid.value?.tables?.[0]?.slots || [])
const adminAllRows = computed(() => {
  const rows = [...(adminSlotGrid.value?.tables || [])]
  if (adminSlotGrid.value?.robotPool) {
    rows.push(adminSlotGrid.value.robotPool)
  }
  return rows
})

function calcPercent(part, total) {
  if (!total || total <= 0) return 0
  return Math.min(100, Math.round((part / total) * 100))
}

function formatTime(t) {
  return t ? String(t).slice(0, 5) : ''
}

function tableTypeLabel(t) {
  if (t === 'VIP_RAINBOW') return '彩虹 VIP 台'
  if (t === 'ROBOT') return '共享发球机'
  return '普通训练台'
}

function orderTypeLabel(type) {
  if (type === 'FULL_RENT') return '整租预订'
  if (type === 'MATCH_PLAY') return '积分约球'
  if (type === 'WAITLIST_TURN') return '候补转正'
  return type
}

function orderStatusLabel(status) {
  const map = {
    PENDING_PAYMENT: '待支付',
    MATCHING_PAID: '拼台中',
    BOOKED: '已预订',
    TIMEOUT_CLOSED: '超时关闭',
    USER_CANCELLED: '已退订',
    UNFILLED_CANCELLED: '流局退款',
    COMPLETED: '已完成'
  }
  return map[status] || status
}

function orderStatusTag(status) {
  if (status === 'BOOKED' || status === 'COMPLETED') return 'success'
  if (status === 'PENDING_PAYMENT' || status === 'MATCHING_PAID') return 'warning'
  return 'info'
}

function adminCellClass(cell) {
  if (cell.status === 'OFFLINE') return 'slot-offline'
  if (cell.availableStock <= 0) return 'slot-full'
  if (cell.bookingMode === 'HOT_ASYNC') return 'slot-hot'
  return 'slot-free'
}

async function switchSection(next) {
  section.value = next
  if (next === 'overview') await loadDashboard()
  if (next === 'orders') await loadOrders()
  if (next === 'tables') await loadTablesAndSlots()
  if (next === 'users') await loadUsers()
}

async function loadDashboard() {
  loadingDashboard.value = true
  try {
    dashboard.value = await adminApi.dashboard(props.venueId, statDate.value)
  } finally {
    loadingDashboard.value = false
  }
}

async function loadOrders() {
  loadingOrders.value = true
  try {
    const params = { keyword: orderKeyword.value || undefined }
    if (orderFilterPreset.value === 'HOT') params.hotOnly = true
    else if (orderFilterPreset.value === 'PENDING_PAYMENT' || orderFilterPreset.value === 'BOOKED') {
      params.status = orderFilterPreset.value
    } else if (orderFilterPreset.value === 'MATCH_PLAY') {
      params.orderType = 'MATCH_PLAY'
    }
    orders.value = await adminApi.orders(params)
  } finally {
    loadingOrders.value = false
  }
}

async function openOrderDetail(orderId) {
  orderDetail.value = await adminApi.orderDetail(orderId)
  orderDetailVisible.value = true
}

async function forceCancelOrder(row) {
  try {
    await ElMessageBox.confirm(
      `确定代客强制取消订单 ${row.orderNo} 吗？若已支付将全额退还至球友账户并释放占用时段。`,
      '管理员退单确认',
      { confirmButtonText: '确认取消', cancelButtonText: '返回', type: 'warning' }
    )
    await adminApi.cancelOrder(row.id)
    ElMessage.success('已取消该订单并完成退款/释放')
    await loadOrders()
  } catch {
    // 取消确认
  }
}

async function loadTablesAndSlots() {
  loadingTables.value = true
  loadingSlotGrid.value = true
  try {
    const [tList, grid] = await Promise.all([
      adminApi.tables(props.venueId, tableDate.value),
      adminApi.slotGrid(props.venueId, tableDate.value)
    ])
    tables.value = tList || []
    adminSlotGrid.value = grid
  } finally {
    loadingTables.value = false
    loadingSlotGrid.value = false
  }
}

function openEditTable(table) {
  editTableForm.id = table.id
  editTableForm.tableName = table.tableName
  editTableForm.tableType = table.tableType
  editTableForm.baseSlotPrice = Number(table.baseSlotPrice)
  editTableForm.totalStock = Number(table.totalStock)
  editTableForm.status = table.status
  editTableVisible.value = true
}

async function saveTable() {
  savingTable.value = true
  try {
    await adminApi.updateTable(editTableForm.id, {
      tableName: editTableForm.tableName,
      tableType: editTableForm.tableType,
      baseSlotPrice: editTableForm.baseSlotPrice,
      totalStock: editTableForm.totalStock,
      status: editTableForm.status
    })
    ElMessage.success('球桌配置已更新')
    editTableVisible.value = false
    await loadTablesAndSlots()
  } finally {
    savingTable.value = false
  }
}

async function toggleTableStatus(table) {
  const nextStatus = table.status === 'ACTIVE' ? 'MAINTENANCE' : 'ACTIVE'
  await adminApi.updateTable(table.id, { status: nextStatus })
  ElMessage.success(nextStatus === 'ACTIVE' ? `${table.tableName} 已恢复营业` : `${table.tableName} 已设为维护中`)
  await loadTablesAndSlots()
}

async function handleGenerateSlots() {
  generatingSlots.value = true
  try {
    const res = await adminApi.generateSlots(props.venueId, tableDate.value, markGoldenHot.value)
    ElMessage.success(`号源开放完成：新增 ${res.createdSlots} 个时段，当日共 ${res.totalSlots} 个`)
    await loadTablesAndSlots()
  } finally {
    generatingSlots.value = false
  }
}

function openEditSlot(row, cell) {
  editSlotForm.slotId = cell.slotId
  editSlotForm.tableName = row.tableName
  editSlotForm.timeLabel = `${formatTime(cell.startTime)}-${formatTime(cell.endTime)}`
  editSlotForm.bookingMode = cell.bookingMode
  editSlotForm.status = cell.status === 'OFFLINE' ? 'OFFLINE' : 'AVAILABLE'
  editSlotVisible.value = true
}

async function saveSlot() {
  savingSlot.value = true
  try {
    await adminApi.updateSlot(editSlotForm.slotId, {
      bookingMode: editSlotForm.bookingMode,
      status: editSlotForm.status
    })
    ElMessage.success('时段状态已更新')
    editSlotVisible.value = false
    await loadTablesAndSlots()
  } finally {
    savingSlot.value = false
  }
}

async function loadUsers() {
  loadingUsers.value = true
  try {
    users.value = await adminApi.users(userKeyword.value || undefined)
  } finally {
    loadingUsers.value = false
  }
}

async function rechargeUser(row) {
  await adminApi.updateUser(row.id, { rechargeAmount: 200 })
  ElMessage.success(`已为 ${row.nickname} 充值 ¥200.00`)
  await loadUsers()
}

async function toggleUserStatus(row) {
  const nextStatus = row.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE'
  await adminApi.updateUser(row.id, { status: nextStatus })
  ElMessage.success(nextStatus === 'ACTIVE' ? '已启用该账号' : '已停用该账号')
  await loadUsers()
}

async function handleDeleteUser(row) {
  try {
    await ElMessageBox.confirm(
      `确定永久删除球友 ${row.nickname}（${row.username}）吗？此操作不可恢复。`,
      '删除球友确认',
      { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning' }
    )
    await adminApi.deleteUser(row.id)
    ElMessage.success('已删除球友账号')
    await loadUsers()
  } catch {
    // 取消确认
  }
}

onMounted(() => loadDashboard())
</script>

<style scoped>
.admin-layout {
  display: grid;
  grid-template-columns: 220px 1fr;
  gap: 18px;
  align-items: start;
}

.admin-sidebar {
  padding: 16px 12px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  position: sticky;
  top: 84px;
}

.side-title {
  font-size: 11px;
  font-weight: 700;
  text-transform: uppercase;
  letter-spacing: 0.06em;
  color: var(--dl-muted);
  padding: 4px 12px 8px;
}

.side-item {
  border: none;
  background: transparent;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 11px 14px;
  border-radius: 11px;
  font-size: 14px;
  font-weight: 600;
  color: var(--dl-slate);
  cursor: pointer;
  transition: all 0.16s ease;
  text-align: left;
}

.side-item:hover {
  background: #f1f5f9;
  color: var(--dl-ink);
}

.side-item.active {
  background: linear-gradient(135deg, #0f172a, #1e3a8a);
  color: #ffffff;
  box-shadow: 0 8px 16px rgba(15, 23, 42, 0.16);
}

.admin-main {
  min-width: 0;
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 18px;
}

.kpi-card {
  border-radius: 14px;
  padding: 16px 18px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  border: 1px solid var(--dl-line);
  background: #f8fafc;
}

.kpi-card.accent-blue { background: linear-gradient(135deg, #eff6ff, #ffffff); }
.kpi-card.accent-orange { background: linear-gradient(135deg, #fff7ed, #ffffff); }
.kpi-card.accent-mint { background: linear-gradient(135deg, #ecfdf5, #ffffff); }
.kpi-card.accent-slate { background: linear-gradient(135deg, #f8fafc, #ffffff); }

.kpi-label {
  font-size: 12px;
  color: var(--dl-muted);
  font-weight: 600;
}

.kpi-value {
  font-size: 26px;
  font-weight: 800;
  color: var(--dl-ink);
}

.kpi-sub {
  font-size: 12px;
  color: var(--dl-slate);
}

.rate-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}

.rate-box {
  background: #f8fafc;
  border: 1px solid var(--dl-line);
  border-radius: 14px;
  padding: 16px;
}

.rate-head {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  margin-bottom: 10px;
  color: var(--dl-slate);
}

.filter-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}

.order-no-cell {
  display: flex;
  align-items: center;
  gap: 6px;
}

.customer-cell {
  display: flex;
  flex-direction: column;
  line-height: 1.35;
}

.customer-cell span {
  font-size: 12px;
  color: var(--dl-muted);
}

.tables-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(290px, 1fr));
  gap: 14px;
}

.table-card {
  border: 1px solid var(--dl-line);
  border-radius: 14px;
  padding: 16px;
  background: #fbfcfe;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.table-card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}

.table-no {
  display: inline-block;
  padding: 2px 7px;
  border-radius: 6px;
  background: #e2e8f0;
  font-size: 11px;
  font-weight: 700;
  margin-right: 6px;
}

.table-title {
  font-size: 14px;
  color: var(--dl-ink);
}

.table-card-meta {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--dl-slate);
  flex-wrap: wrap;
  gap: 6px;
}

.table-card-stats {
  font-size: 12px;
  color: var(--dl-muted);
  display: flex;
  flex-direction: column;
  gap: 2px;
  background: #ffffff;
  border: 1px solid #f1f5f9;
  padding: 8px 10px;
  border-radius: 8px;
}

.table-card-actions {
  display: flex;
  gap: 8px;
}

.admin-grid-scroll {
  overflow-x: auto;
}

.admin-matrix {
  border-collapse: separate;
  border-spacing: 3px;
  width: max-content;
  min-width: 100%;
}

.sticky-col {
  position: sticky;
  left: 0;
  background: #ffffff;
  z-index: 2;
}

.th-name {
  min-width: 170px;
  text-align: left;
  padding: 8px 10px;
  font-size: 12px;
  background: #f8fafc;
  border-radius: 8px;
}

.th-slot {
  min-width: 44px;
  padding: 6px 2px;
  font-size: 11px;
  background: #f8fafc;
  border-radius: 6px;
  text-align: center;
}

.td-name {
  padding: 6px 10px;
  font-size: 12px;
  font-weight: 600;
  border: 1px solid #f1f5f9;
  border-radius: 8px;
}

.admin-slot-cell {
  min-width: 44px;
  height: 40px;
  border-radius: 7px;
  text-align: center;
  font-size: 11px;
  font-weight: 600;
  cursor: pointer;
  padding: 3px 2px;
}

.admin-slot-cell .sub-s {
  font-size: 10px;
  font-weight: 400;
}

.admin-slot-cell.slot-free { background: #ecfdf5; color: #065f46; border: 1px solid #a7f3d0; }
.admin-slot-cell.slot-hot { background: #fff7ed; color: #9a3412; border: 1px solid #fdba74; }
.admin-slot-cell.slot-full { background: #eff6ff; color: #1d4ed8; border: 1px solid #bfdbfe; }
.admin-slot-cell.slot-offline { background: #f1f5f9; color: #94a3b8; border: 1px dashed #cbd5e1; }

.detail-summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
  font-size: 13px;
}

@media (max-width: 960px) {
  .admin-layout {
    grid-template-columns: 1fr;
  }
  .admin-sidebar {
    position: static;
    flex-direction: row;
    overflow-x: auto;
  }
  .side-title {
    display: none;
  }
  .kpi-grid,
  .rate-grid {
    grid-template-columns: 1fr 1fr;
  }
}
</style>
