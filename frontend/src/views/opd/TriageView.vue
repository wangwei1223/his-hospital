<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { opdApi, orgApi } from '@/api'
import type { Dept, OpdRoom, QueueBoard, QueueRow } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import { useScanner } from '@/agent/useScanner'
import { hm, useOpd } from './useOpd'

/** 分诊叫号（OPD-04）：签到、候诊队列、叫号、过号、复呼、优先。 */
const { t } = useI18n()
const { enumLabel, dictLabel, age, dateTime } = useFormat()
const { ln } = useLocaleName()
const { doctorName } = useOpd()
const dict = useDictStore()
const auth = useAuthStore()

const depts = ref<Dept[]>([])
const deptId = ref<string>()
const rooms = ref<OpdRoom[]>([])
const boards = ref<QueueBoard[]>([])
const onlyWithPatients = ref(true)
const shown = computed(() => (onlyWithPatients.value ? boards.value.filter((b) => b.rows.length) : boards.value))
const loading = ref(false)
const busy = ref(false)
const code = ref('')
const codeInput = ref<HTMLInputElement>()

const scoped = computed(() => auth.me?.scopeDeptIds ?? [])
const deptOptions = computed(() => (scoped.value.length ? depts.value.filter((d) => scoped.value.includes(d.id!)) : depts.value))
const deptRooms = (id: string) => rooms.value.filter((r) => r.deptId === id && r.status === 1)

async function load(silent = false) {
  if (busy.value) return
  if (!silent) loading.value = true
  try { boards.value = await opdApi.queue(deptId.value) } finally { loading.value = false }
}
watch(deptId, () => load())

/** 执行一个队列操作后刷新。 */
async function act<T>(fn: () => Promise<T>, done?: (r: T) => void) {
  busy.value = true
  try {
    const r = await fn()
    done ? done(r) : ElMessage.success(t('common.operationDone'))
  } finally {
    busy.value = false
    load(true)
  }
}

function signIn(c?: string) {
  const v = (c ?? code.value).trim()
  if (!v) return
  act(() => opdApi.signIn(v), (r) => {
    ElMessage.success(t('opd.signedIn', { name: r.patientName, no: r.queueNo }))
    code.value = ''
  })
}
useScanner((c) => signIn(c))

const callDone = (r: QueueRow) => ElMessage.success(t('opd.calledOk', { no: r.queueNo, name: r.patientName }))
const callNext = (b: QueueBoard) => act(() => opdApi.callNext(b.scheduleId), callDone)
const call = (r: QueueRow) => act(() => opdApi.call(r.visitId), callDone)
const recall = (r: QueueRow) => act(() => opdApi.recall(r.visitId), callDone)
const miss = (r: QueueRow) => act(() => opdApi.miss(r.visitId))
const undo = (r: QueueRow) => act(() => opdApi.undoSignIn(r.visitId))
const prioritize = (r: QueueRow) => act(() => opdApi.priority(r.visitId))
const assignRoom = (b: QueueBoard, roomId: string | null) => act(() => opdApi.assignRoom(b.scheduleId, roomId || null))

const STATUS_TAG: Record<string, 'primary' | 'success' | 'warning' | 'info' | 'danger'> = { WAITING: 'primary', CALLED: 'success', MISSED: 'warning', REGISTERED: 'info', IN_PROGRESS: 'danger' }

let timer: number | undefined
onMounted(async () => {
  dict.load(['GENDER', 'TITLE'])
  ;[depts.value, rooms.value] = await Promise.all([orgApi.depts({}).then((l) => l.filter((d) => d.outpatient === 1)), opdApi.rooms(undefined, true)])
  if (scoped.value.length === 1) deptId.value = scoped.value[0]
  else load()
  timer = window.setInterval(() => { if (!document.hidden) load(true) }, 5000)
  codeInput.value?.focus()
})
onUnmounted(() => window.clearInterval(timer))
</script>

<template>
  <div class="page">
    <div class="card toolbar">
      <el-select v-model="deptId" :clearable="deptOptions.length > 1" filterable :placeholder="t('opd.allDepts')" style="width: 180px">
        <el-option v-for="d in deptOptions" :key="d.id" :value="d.id!" :label="ln(d)" />
      </el-select>
      <el-input ref="codeInput" v-model="code" class="scan" :placeholder="t('opd.scanHint')" clearable @keyup.enter="signIn()">
        <template #prefix><el-icon><Postcard /></el-icon></template>
        <template #append><el-button :disabled="busy" @click="signIn()">{{ t('opd.signIn') }}</el-button></template>
      </el-input>
      <el-checkbox v-model="onlyWithPatients">{{ t('opd.onlyWithPatients') }}</el-checkbox>
      <span style="flex: 1" />
      <span class="hint">{{ t('opd.autoRefresh') }}</span>
      <el-button icon="Refresh" @click="load()">{{ t('common.refresh') }}</el-button>
    </div>

    <div v-loading="loading">
      <div v-if="!shown.length" class="card hint empty">{{ t('common.noData') }}</div>
      <div v-for="b in shown" :key="b.scheduleId" class="card board">
        <div class="head">
          <div class="title">
            <b>{{ ln({ name: b.deptName, nameEn: b.deptNameEn ?? undefined }) }}</b>
            <span>{{ doctorName(b) }}</span>
            <span v-if="b.titleCode" class="hint">{{ dictLabel('TITLE', b.titleCode) }}</span>
            <el-tag size="small" effect="plain">{{ enumLabel('clinicType', b.clinicType) }}</el-tag>
            <span class="hint">{{ enumLabel('period', b.period) }} {{ hm(b.startTime) }}-{{ hm(b.endTime) }}</span>
            <el-tag v-if="b.status === 'STOPPED'" type="danger" size="small">{{ enumLabel('scheduleStatus', 'STOPPED') }}</el-tag>
          </div>
          <div class="ops">
            <el-select :model-value="b.roomId ?? ''" size="small" clearable :placeholder="t('opd.noRoom')" style="width: 140px"
                       :class="{ 'no-room': !b.roomId }" @change="(v: string) => assignRoom(b, v)">
              <el-option v-for="r in deptRooms(b.deptId)" :key="r.id" :value="r.id" :label="ln(r)" />
            </el-select>
            <span class="count">{{ t('opd.waitingCount', { n: b.waiting }) }}</span>
            <span class="count hint">{{ t('opd.notArrived', { n: b.registered }) }}</span>
            <span v-if="b.missed" class="count warn">{{ t('opd.missedCount', { n: b.missed }) }}</span>
            <span v-if="b.inProgress" class="count">{{ t('opd.inProgressCount', { n: b.inProgress }) }}</span>
            <el-button type="primary" icon="Microphone" :disabled="busy || !b.waiting || b.status !== 'OPEN'" @click="callNext(b)">{{ t('opd.callNext') }}</el-button>
          </div>
        </div>
        <el-table :data="b.rows" size="small" :row-class-name="({ row }: { row: QueueRow }) => `st-${row.status}`">
          <el-table-column :label="t('opd.queueNo')" width="70">
            <template #default="{ row }"><span class="qno">{{ row.queueNo }}</span></template>
          </el-table-column>
          <el-table-column :label="t('opd.patient')" min-width="150">
            <template #default="{ row }">
              {{ row.patientName }} <span class="hint">{{ dictLabel('GENDER', row.genderCode) }} {{ age(row.age) }}</span>
              <el-tag v-if="row.allergy" type="danger" size="small">{{ t('patient.allergy') }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('patient.patientNo')" prop="patientNo" width="110" />
          <el-table-column :label="t('opd.slotTime')" width="110"><template #default="{ row }">{{ hm(row.slotStart) }}-{{ hm(row.slotEnd) }}</template></el-table-column>
          <el-table-column :label="t('common.status')" min-width="170">
            <template #default="{ row }">
              <el-tag :type="STATUS_TAG[row.status]" size="small">{{ enumLabel('visitStatus', row.status) }}</el-tag>
              <el-tag v-if="row.priority" type="danger" effect="dark" size="small">{{ t('opd.priorityTag') }}</el-tag>
              <el-tag v-if="row.late" type="warning" effect="plain" size="small">{{ t('opd.late') }}</el-tag>
              <span v-if="row.callCount" class="hint"> {{ t('opd.called', { n: row.callCount }) }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('opd.checkedInAt')" width="100">
            <template #default="{ row }">{{ row.checkedInAt ? dateTime(row.checkedInAt).slice(11, 16) : '' }}</template>
          </el-table-column>
          <el-table-column :label="t('common.actions')" width="230" fixed="right">
            <template #default="{ row }">
              <template v-if="row.status === 'REGISTERED' || row.status === 'MISSED'">
                <el-button link type="primary" :disabled="busy" @click="signIn(row.visitNo)">{{ t('opd.signIn') }}</el-button>
              </template>
              <template v-else-if="row.status === 'WAITING'">
                <el-button link type="primary" :disabled="busy || b.status !== 'OPEN'" @click="call(row)">{{ t('opd.call') }}</el-button>
                <el-button v-if="!row.priority" link type="danger" :disabled="busy" @click="prioritize(row)">{{ t('opd.priority') }}</el-button>
                <el-button link :disabled="busy" @click="undo(row)">{{ t('opd.undoSignIn') }}</el-button>
              </template>
              <template v-else-if="row.status === 'CALLED'">
                <el-button link type="primary" :disabled="busy || b.status !== 'OPEN'" @click="recall(row)">{{ t('opd.recall') }}</el-button>
                <el-button link type="warning" :disabled="busy" @click="miss(row)">{{ t('opd.miss') }}</el-button>
              </template>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 12px; }
.scan { width: 420px; }
.empty { text-align: center; padding: 40px; }
.board { margin-bottom: 12px; }
.head { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 8px; margin-bottom: 8px; }
.title, .ops { display: flex; gap: 8px; align-items: center; }
.title b { font-size: 15px; }
.count { font-size: 13px; }
.warn { color: var(--el-color-warning); }
.qno { font-size: 16px; font-weight: 600; }
.no-room :deep(.el-select__wrapper) { box-shadow: 0 0 0 1px var(--el-color-warning) inset; }
:deep(.st-CALLED) { background: var(--el-color-success-light-9); }
:deep(.st-REGISTERED), :deep(.st-MISSED) { color: var(--el-text-color-secondary); }
</style>
