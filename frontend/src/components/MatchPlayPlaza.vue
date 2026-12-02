<template>
  <div class="match-plaza">
    <div class="section-card plaza-toolbar">
      <div class="toolbar-left">
        <span class="field-label">约球日期</span>
        <el-date-picker
          v-model="filterDate"
          type="date"
          value-format="YYYY-MM-DD"
          clearable
          placeholder="全部日期"
          style="width: 150px"
          @change="loadRooms"
        />
        <el-switch
          v-model="onlyMyElo"
          active-text="仅看符合我积分的局"
          :disabled="!authState.user"
          @change="loadRooms"
        />
        <el-button :loading="loading" @click="loadRooms">
          <el-icon><Refresh /></el-icon>
          刷新约球广场
        </el-button>
      </div>

      <el-button type="primary" @click="openEmptyDialog">
        <el-icon><Plus /></el-icon>
        发起积分约球局
      </el-button>
    </div>

    <div v-if="!authState.token" class="section-card">
      <el-empty description="登录后即可查看和加入同城球友发起的积分拼台局" />
    </div>

    <div v-else class="rooms-grid" v-loading="loading">
      <el-empty v-if="!loading && rooms.length === 0" description="暂无待拼台约球局，快去球台矩阵勾选连场发起一局吧！" />

      <div v-for="room in rooms" :key="room.id" class="section-card room-card">
        <div class="room-head">
          <div>
            <span class="room-table">{{ room.tableId }} 号台</span>
            <el-tag size="small" type="warning" style="margin-left: 8px">
              {{ room.targetPlayers === 4 ? '双打 4人' : '单打 2人' }}
            </el-tag>
          </div>
          <el-tag size="small" :type="room.abortMsgSent === 1 ? 'success' : 'info'">
            {{ room.abortMsgSent === 1 ? '流局定时已投递' : '二级延迟待补发' }}
          </el-tag>
        </div>

        <div class="room-meta">
          <div>开球时间：<strong>{{ formatDateTime(room.startTime) }}</strong></div>
          <div>
            积分门槛：
            <el-tag size="small" effect="plain">{{ room.minEloScore }} - {{ room.maxEloScore }} 分</el-tag>
            <el-tag
              v-if="authState.user"
              size="small"
              :type="isEloEligible(room) ? 'success' : 'danger'"
              style="margin-left: 6px"
            >
              {{ isEloEligible(room) ? '积分达标' : '超出你的积分范围' }}
            </el-tag>
          </div>
        </div>

        <div class="room-progress">
          <span>拼台进度：{{ room.currentPlayers }} / {{ room.targetPlayers }} 人</span>
          <el-progress
            :percentage="Math.round((room.currentPlayers / room.targetPlayers) * 100)"
            :stroke-width="10"
            style="margin-top: 6px"
          />
        </div>

        <div class="room-actions">
          <el-button size="small" @click="showDetail(room.id)">查看参与者</el-button>
          <el-button
            type="primary"
            size="small"
            :loading="joiningRoomId === room.id"
            @click="handleJoin(room)"
          >
            加入拼台
          </el-button>
        </div>
      </div>
    </div>

    <!-- 发起约球弹窗 -->
    <el-dialog v-model="createVisible" title="发起积分分级约球局" width="500px" destroy-on-close>
      <el-form :model="createForm" label-width="110px">
        <el-form-item label="已选时段">
          <div class="slot-summary-box">
            <template v-if="createForm.slotIds.length > 0">
              <div>{{ createForm.summary || `已选 ${createForm.slotIds.length} 个时段 (ID: ${createForm.slotIds.join(', ')})` }}</div>
              <div v-if="createForm.totalAmount > 0" class="deposit-tip">
                场费总计 <strong>¥{{ createForm.totalAmount.toFixed(2) }}</strong>（由发起人全额预付，未成局自动全额退还）
              </div>
            </template>
            <template v-else>
              <span style="color: #64748b">请先在“球台预订与 BitMap 检索”勾选同一张球台的连续空闲时段，点击“以此连场发起约球”自动带入。</span>
            </template>
          </div>
        </el-form-item>

        <el-form-item label="拼台人数">
          <el-radio-group v-model="createForm.targetPlayers">
            <el-radio :value="2">单打 (2人)</el-radio>
            <el-radio :value="4">双打 (4人)</el-radio>
          </el-radio-group>
        </el-form-item>

        <el-form-item label="最低积分要求">
          <el-input-number v-model="createForm.minEloScore" :min="0" :max="3000" :step="50" />
        </el-form-item>

        <el-form-item label="最高积分要求">
          <el-input-number v-model="createForm.maxEloScore" :min="0" :max="3000" :step="50" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button
          type="primary"
          :disabled="createForm.slotIds.length === 0"
          :loading="creating"
          @click="submitCreateRoom"
        >
          锁定球台并全额预付
        </el-button>
      </template>
    </el-dialog>

    <!-- 约球详情弹窗 -->
    <el-dialog v-model="detailVisible" title="约球室参与者明细" width="460px">
      <template v-if="detailData">
        <p>约球室 ID：<code class="mono-text">{{ detailData.room.id }}</code> · 状态：<el-tag size="small">{{ detailData.room.status }}</el-tag></p>
        <el-table :data="detailData.participants" size="small" border>
          <el-table-column prop="userId" label="用户ID" width="90" />
          <el-table-column prop="role" label="角色" width="90" />
          <el-table-column prop="depositAmount" label="预付金额(¥)" width="110" />
          <el-table-column prop="status" label="状态" />
        </el-table>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { matchApi } from '../api/donglin'
import { authState, refreshMe } from '../stores/auth'

const props = defineProps({
  venueId: {
    type: [Number, String],
    default: 1
  }
})

const emit = defineEmits(['room-changed'])

const filterDate = ref('')
const onlyMyElo = ref(false)
const loading = ref(false)
const rooms = ref([])
const joiningRoomId = ref(null)

const createVisible = ref(false)
const creating = ref(false)
const createForm = reactive({
  slotIds: [],
  totalAmount: 0,
  summary: '',
  targetPlayers: 2,
  minEloScore: 1500,
  maxEloScore: 1800
})

const detailVisible = ref(false)
const detailData = ref(null)

function formatDateTime(dt) {
  return dt ? String(dt).replace('T', ' ').slice(0, 16) : ''
}

function isEloEligible(room) {
  if (!authState.user) return true
  const elo = authState.user.eloScore
  return elo >= room.minEloScore && elo <= room.maxEloScore
}

async function loadRooms() {
  if (!authState.token) {
    rooms.value = []
    return
  }
  loading.value = true
  try {
    rooms.value = await matchApi.list({
      venueId: props.venueId,
      date: filterDate.value || undefined,
      eloScore: onlyMyElo.value && authState.user ? authState.user.eloScore : undefined
    })
  } finally {
    loading.value = false
  }
}

function openWithSlots(payload) {
  createForm.slotIds = payload.slotIds || []
  createForm.totalAmount = payload.totalAmount || 0
  createForm.summary = payload.summary || ''
  createForm.targetPlayers = 2
  const myElo = authState.user?.eloScore || 1650
  createForm.minEloScore = Math.max(0, myElo - 150)
  createForm.maxEloScore = Math.min(3000, myElo + 150)
  createVisible.value = true
}

function openEmptyDialog() {
  createForm.slotIds = []
  createForm.totalAmount = 0
  createForm.summary = ''
  createVisible.value = true
}

async function submitCreateRoom() {
  creating.value = true
  try {
    const reqId = `mp-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
    const res = await matchApi.create({
      requestId: reqId,
      venueId: props.venueId,
      slotIds: createForm.slotIds,
      minEloScore: createForm.minEloScore,
      maxEloScore: createForm.maxEloScore,
      targetPlayers: createForm.targetPlayers
    })
    ElMessage.success(`发起约球成功！房间号 ${res.room.id}`)
    createVisible.value = false
    await refreshMe()
    await loadRooms()
    emit('room-changed')
  } finally {
    creating.value = false
  }
}

async function handleJoin(room) {
  joiningRoomId.value = room.id
  try {
    const res = await matchApi.join(room.id)
    const msg = res.room.status === 'FORMED'
      ? '加入成功！人数已满，约球已成局(FORMED)！'
      : `加入成功！当前人数 ${res.room.currentPlayers}/${res.room.targetPlayers}`
    ElMessage.success(msg)
    await refreshMe()
    await loadRooms()
    emit('room-changed')
  } finally {
    joiningRoomId.value = null
  }
}

async function showDetail(roomId) {
  detailData.value = await matchApi.detail(roomId)
  detailVisible.value = true
}

watch(
  () => authState.token,
  () => loadRooms(),
  { immediate: true }
)

defineExpose({ loadRooms, openWithSlots })
</script>

<style scoped>
.match-plaza {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.plaza-toolbar {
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

.rooms-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(340px, 1fr));
  gap: 14px;
}

.room-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.room-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.room-table {
  font-size: 16px;
  font-weight: 700;
  color: #0f2942;
}

.room-meta {
  font-size: 13px;
  color: #475569;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.room-progress {
  font-size: 13px;
  color: #334155;
}

.room-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.slot-summary-box {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 8px 10px;
  font-size: 13px;
  line-height: 1.5;
  width: 100%;
}

.deposit-tip {
  margin-top: 4px;
  color: #ea580c;
}
</style>
