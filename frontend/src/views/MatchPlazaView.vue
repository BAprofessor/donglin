<template>
  <div class="stack-col">
    <div class="surface-card flex-between">
      <div class="flex-row">
        <el-date-picker v-model="filterDate" type="date" value-format="YYYY-MM-DD" clearable placeholder="全部日期" style="width: 150px" @change="loadRooms" />
        <el-switch v-model="onlyMyElo" active-text="只看符合我积分的局" @change="loadRooms" />
        <el-button :loading="loading" @click="loadRooms"><el-icon><Refresh /></el-icon>刷新大厅</el-button>
      </div>
      <el-button type="primary" @click="openEmptyDialog"><el-icon><Plus /></el-icon>发起约球局</el-button>
    </div>

    <div v-loading="loading" class="rooms-grid">
      <el-empty v-if="!loading && rooms.length === 0" description="当前暂无待拼台的约球局，快去“订场选台”勾选时段发起一局吧" style="grid-column: 1 / -1" />

      <div v-for="room in rooms" :key="room.id" class="surface-card room-card">
        <div class="flex-between">
          <div>
            <span class="room-court">{{ tableNameMap.get(String(room.tableId)) || `${room.tableId} 号球台` }}</span>
            <el-tag size="small" type="warning" effect="light" style="margin-left: 8px">
              {{ room.targetPlayers === 4 ? '双打 4人局' : '单打 2人局' }}
            </el-tag>
          </div>
          <el-tag size="small" type="success" effect="plain">拼台中</el-tag>
        </div>

        <div class="room-info">
          <div class="info-line"><el-icon><Clock /></el-icon><span>开球时间：<strong>{{ formatDateTime(room.startTime) }}</strong></span></div>
          <div class="info-line">
            <el-icon><Trophy /></el-icon>
            <span>
              积分门槛：{{ room.minEloScore }} - {{ room.maxEloScore }} 分
              <el-tag v-if="authState.user" size="small" :type="isEloEligible(room) ? 'success' : 'danger'" style="margin-left: 6px">
                {{ isEloEligible(room) ? '符合要求' : '积分不符' }}
              </el-tag>
            </span>
          </div>
        </div>

        <div>
          <div class="progress-head"><span>当前人数</span><strong>{{ room.currentPlayers }} / {{ room.targetPlayers }} 人</strong></div>
          <el-progress :percentage="Math.round((room.currentPlayers / room.targetPlayers) * 100)" :stroke-width="8" :show-text="false" />
        </div>

        <div class="room-actions">
          <el-button size="small" @click="showDetail(room.id)">查看参与者</el-button>
          <el-button type="primary" size="small" :loading="joiningRoomId === room.id" @click="handleJoin(room)">加入拼台</el-button>
        </div>
      </div>
    </div>

    <el-dialog v-model="createVisible" title="发起积分约球局" width="500px" destroy-on-close>
      <el-form :model="createForm" label-width="108px">
        <el-form-item label="已选场次">
          <div class="slot-summary">
            <template v-if="createForm.slotIds.length > 0">
              <div>{{ createForm.summary || `已选 ${createForm.slotIds.length} 个时段` }}</div>
              <div v-if="createForm.totalAmount > 0" class="pay-tip">
                场费总计 <strong>{{ formatMoney(createForm.totalAmount) }}</strong>（由发起人全额预付，未成局自动全额退还）
              </div>
            </template>
            <span v-else class="empty-tip">请先在“订场选台”勾选同一张球台的空闲时段，再点击“发起约球局”。</span>
          </div>
        </el-form-item>
        <el-form-item label="拼台人数">
          <el-radio-group v-model="createForm.targetPlayers">
            <el-radio :value="2">单打 (2人)</el-radio>
            <el-radio :value="4">双打 (4人)</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="最低积分"><el-input-number v-model="createForm.minEloScore" :min="0" :max="3000" :step="50" /></el-form-item>
        <el-form-item label="最高积分"><el-input-number v-model="createForm.maxEloScore" :min="0" :max="3000" :step="50" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :disabled="createForm.slotIds.length === 0" :loading="creating" @click="submitCreateRoom">锁定球台并全额预付</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="detailVisible" title="约球参与者" width="460px">
      <template v-if="detailData">
        <div class="detail-head flex-between">
          <span>状态：<el-tag size="small">{{ roomStatusLabel(detailData.room.status) }}</el-tag></span>
          <span>{{ detailData.room.currentPlayers }} / {{ detailData.room.targetPlayers }} 人</span>
        </div>
        <el-table :data="detailData.participants" size="small" border>
          <el-table-column prop="userId" label="球友ID" min-width="140" />
          <el-table-column label="角色" width="90"><template #default="{ row }">{{ row.role === 'HOST' ? '发起人' : '球友' }}</template></el-table-column>
          <el-table-column label="预付金额" width="100"><template #default="{ row }">{{ formatMoney(row.depositAmount) }}</template></el-table-column>
          <el-table-column label="状态" width="90"><template #default="{ row }">{{ row.status === 'JOINED' ? '已加入' : '已退回' }}</template></el-table-column>
        </el-table>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { matchApi, venueApi } from '../api/donglin'
import { authState, refreshMe } from '../stores/auth'
import { formatDateTime, formatMoney, makeReqId, roomStatusLabel, withLoading } from '../utils/common'

const props = defineProps({ venueId: { type: [Number, String], default: 1 } })
const emit = defineEmits(['room-changed'])

const filterDate = ref('')
const onlyMyElo = ref(false)
const loading = ref(false)
const rooms = ref([])
const tableNameMap = ref(new Map())
const joiningRoomId = ref(null)
const createVisible = ref(false)
const creating = ref(false)
const createForm = reactive({ slotIds: [], totalAmount: 0, summary: '', targetPlayers: 2, minEloScore: 1500, maxEloScore: 1800 })
const detailVisible = ref(false)
const detailData = ref(null)

const isEloEligible = (room) =>
  !authState.user || (authState.user.eloScore >= room.minEloScore && authState.user.eloScore <= room.maxEloScore)

const loadRooms = () => withLoading(loading, async () => {
  if (tableNameMap.value.size === 0) {
    try {
      const detail = await venueApi.detail(props.venueId)
      tableNameMap.value = new Map((detail?.tables || []).map((t) => [String(t.id), t.tableName]))
    } catch { /* ignore */ }
  }
  rooms.value = await matchApi.list({
    venueId: props.venueId,
    date: filterDate.value || undefined,
    eloScore: onlyMyElo.value && authState.user ? authState.user.eloScore : undefined
  })
})

function openWithSlots(payload) {
  const myElo = authState.user?.eloScore || 1650
  Object.assign(createForm, {
    slotIds: payload.slotIds || [], totalAmount: payload.totalAmount || 0, summary: payload.summary || '',
    targetPlayers: 2, minEloScore: Math.max(0, myElo - 150), maxEloScore: Math.min(3000, myElo + 150)
  })
  createVisible.value = true
}

function openEmptyDialog() {
  Object.assign(createForm, { slotIds: [], totalAmount: 0, summary: '' })
  createVisible.value = true
}

const submitCreateRoom = () => withLoading(creating, async () => {
  await matchApi.create({
    requestId: makeReqId('mp'), venueId: props.venueId, slotIds: createForm.slotIds,
    minEloScore: createForm.minEloScore, maxEloScore: createForm.maxEloScore, targetPlayers: createForm.targetPlayers
  })
  ElMessage.success('约球局发起成功，已为您锁定球台')
  createVisible.value = false
  await Promise.all([refreshMe(), loadRooms()])
  emit('room-changed')
})

async function handleJoin(room) {
  joiningRoomId.value = room.id
  try {
    const res = await matchApi.join(room.id)
    ElMessage.success(res.room.status === 'FORMED'
      ? '加入成功！人数已满，约球已成局'
      : `加入成功！当前 ${res.room.currentPlayers}/${res.room.targetPlayers} 人`)
    await Promise.all([refreshMe(), loadRooms()])
    emit('room-changed')
  } finally {
    joiningRoomId.value = null
  }
}

async function showDetail(roomId) {
  detailData.value = await matchApi.detail(roomId)
  detailVisible.value = true
}

watch(() => props.venueId, loadRooms, { immediate: true })
defineExpose({ loadRooms, openWithSlots })
</script>

<style scoped>
.rooms-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(330px, 1fr)); gap: 16px; }
.room-card { display: flex; flex-direction: column; gap: 14px; transition: transform 0.16s ease, box-shadow 0.16s ease; }
.room-card:hover { transform: translateY(-2px); box-shadow: var(--dl-shadow-md); }
.room-court { font-size: 16px; font-weight: 700; color: var(--dl-ink); }
.room-info { display: flex; flex-direction: column; gap: 8px; font-size: 13px; color: var(--dl-slate); }
.info-line { display: flex; align-items: center; gap: 6px; }
.progress-head { display: flex; justify-content: space-between; font-size: 12px; color: var(--dl-muted); margin-bottom: 6px; }
.room-actions { display: flex; justify-content: flex-end; gap: 8px; padding-top: 6px; border-top: 1px solid #f1f5f9; }
.slot-summary { background: #f8fafc; border: 1px solid var(--dl-line); border-radius: 10px; padding: 10px 12px; font-size: 13px; line-height: 1.55; width: 100%; }
.pay-tip { margin-top: 6px; color: #ea580c; }
.empty-tip { color: var(--dl-muted); }
.detail-head { margin-bottom: 12px; font-size: 13px; color: var(--dl-slate); }
</style>
