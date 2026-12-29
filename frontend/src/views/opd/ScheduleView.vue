<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import { opdApi, orgApi } from '@/api'
import type { Dept, OpdRoom, OpdSchedule, OpdTemplate, OpdVisit } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import ScheduleFormDialog from './ScheduleFormDialog.vue'
import RoomPanel from './RoomPanel.vue'
import { hm, money, today, useOpd } from './useOpd'

/** 出诊排班（OPD-01）：按周查看、临时加排、停诊；周模板维护与按模板生成。 */
const { t } = useI18n()
const { enumLabel, dictLabel } = useFormat()
const { ln } = useLocaleName()
const { doctorName, slotTime } = useOpd()
const dict = useDictStore()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('opd:schedule:edit'))

const tab = ref<'week' | 'templates' | 'rooms'>('week')
const depts = ref<Dept[]>([])
const deptId = ref<string>()
const deptName = (id: string) => { const d = depts.value.find((x) => x.id === id); return d ? ln(d) : '' }
const formDialog = ref<InstanceType<typeof ScheduleFormDialog>>()
const roomPanel = ref<InstanceType<typeof RoomPanel>>()
const rooms = ref<OpdRoom[]>([])
async function loadRooms() { rooms.value = await opdApi.rooms() }
const roomName = (id?: string | null) => { const r = id ? rooms.value.find((x) => x.id === id) : undefined; return r ? ln(r) : '' }

// ---------------- 周视图
const monday = ref(dayjs().startOf('day').subtract((dayjs().day() + 6) % 7, 'day'))
const days = computed(() => Array.from({ length: 7 }, (_, i) => monday.value.add(i, 'day')))
const schedules = ref<OpdSchedule[]>([])
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    schedules.value = await opdApi.schedules({ from: days.value[0]!.format('YYYY-MM-DD'), to: days.value[6]!.format('YYYY-MM-DD'), deptId: deptId.value })
  } finally { loading.value = false }
}

/** 行：科室 + 医生（普通号单独一行）。 */
const rows = computed(() => {
  const m = new Map<string, { key: string; deptId: string; s: OpdSchedule; cells: Record<string, OpdSchedule[]> }>()
  for (const s of schedules.value) {
    const key = `${s.deptId}:${s.doctorId ?? ''}`
    if (!m.has(key)) m.set(key, { key, deptId: s.deptId, s, cells: {} })
    ;(m.get(key)!.cells[s.workDate] ??= []).push(s)
  }
  const order = (id: string) => depts.value.findIndex((d) => d.id === id)
  return [...m.values()].sort((a, b) => order(a.deptId) - order(b.deptId) || (a.s.doctorName ?? '').localeCompare(b.s.doctorName ?? ''))
})

function shiftWeek(n: number) { monday.value = n === 0 ? dayjs().startOf('day').subtract((dayjs().day() + 6) % 7, 'day') : monday.value.add(n * 7, 'day') }
watch([monday, deptId], load)

// 详情
const detail = ref<OpdSchedule>()
const detailVisits = ref<OpdVisit[]>([])
const detailVisible = ref(false)
async function openDetail(s: OpdSchedule) {
  detail.value = s
  detailVisits.value = await opdApi.scheduleVisits(s.id)
  detailVisible.value = true
}
async function refreshDetail() {
  await load()
  if (detail.value) {
    const s = schedules.value.find((x) => x.id === detail.value!.id)
    if (s) { detail.value = s; detailVisits.value = await opdApi.scheduleVisits(s.id) } else detailVisible.value = false
  }
}

const stopVisits = ref<OpdVisit[]>([])
const stopVisible = ref(false)
async function stop() {
  const { value } = await ElMessageBox.prompt(t('opd.stopReason'), t('opd.stopTitle'), {
    inputValidator: (x: string) => !!x?.trim() || t('common.required', { field: t('opd.stopReason') }), type: 'warning',
  })
  stopVisits.value = await opdApi.stopSchedule(detail.value!.id, value)
  stopVisible.value = true
  refreshDetail()
}
async function resume() { await opdApi.resumeSchedule(detail.value!.id); ElMessage.success(t('common.operationDone')); refreshDetail() }
async function remove() {
  await ElMessageBox.confirm(t('opd.deleteConfirm'), t('common.confirmTitle'), { type: 'warning' })
  await opdApi.deleteSchedule(detail.value!.id)
  detailVisible.value = false
  load()
}

// 生成
const genVisible = ref(false)
const genRange = ref<[string, string]>([today(), dayjs().add(6, 'day').format('YYYY-MM-DD')])
async function generate() {
  const r = await opdApi.generate({ from: genRange.value[0], to: genRange.value[1], deptId: deptId.value })
  ElMessage.success(t('opd.generated', r))
  genVisible.value = false
  load()
}

// ---------------- 周模板
const templates = ref<OpdTemplate[]>([])
async function loadTemplates() { templates.value = await opdApi.templates(deptId.value) }
watch([tab, deptId], () => { if (tab.value === 'templates') loadTemplates() })
async function toggleTemplate(row: OpdTemplate) { await opdApi.templateStatus(row.id, row.status === 1 ? 0 : 1); loadTemplates() }
async function deleteTemplate(row: OpdTemplate) {
  await ElMessageBox.confirm(t('common.delete') + '？', t('common.confirmTitle'), { type: 'warning' })
  await opdApi.deleteTemplate(row.id)
  loadTemplates()
}
function onSaved() { if (tab.value === 'templates') loadTemplates(); else refreshDetail() }

const isPast = (d: string) => d < today()
const weekdayLabel = (n?: number | null) => (n ? enumLabel('weekday', String(n)) : '')

onMounted(async () => {
  dict.load(['GENDER', 'TITLE'])
  depts.value = (await orgApi.depts({})).filter((d) => d.outpatient === 1)
  load()
  loadRooms()
})
</script>

<template>
  <div class="page">
    <div class="card">
      <el-tabs v-model="tab">
        <el-tab-pane :label="t('opd.schedules')" name="week" />
        <el-tab-pane :label="t('opd.templates')" name="templates" />
        <el-tab-pane :label="t('opd.rooms')" name="rooms" />
      </el-tabs>
      <div class="toolbar">
        <el-select v-model="deptId" clearable filterable :placeholder="t('opd.allDepts')" style="width: 180px">
          <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="ln(d)" />
        </el-select>
        <template v-if="tab === 'week'">
          <el-button-group>
            <el-button icon="ArrowLeft" @click="shiftWeek(-1)">{{ t('opd.prevWeek') }}</el-button>
            <el-button @click="shiftWeek(0)">{{ t('opd.thisWeek') }}</el-button>
            <el-button @click="shiftWeek(1)">{{ t('opd.nextWeek') }}<el-icon class="el-icon--right"><ArrowRight /></el-icon></el-button>
          </el-button-group>
          <span class="hint">{{ days[0]!.format('YYYY-MM-DD') }} ~ {{ days[6]!.format('YYYY-MM-DD') }}</span>
          <span style="flex: 1" />
          <template v-if="canEdit">
            <el-button icon="Calendar" @click="genVisible = true">{{ t('opd.generate') }}</el-button>
            <el-button type="primary" icon="Plus" @click="formDialog?.open('schedule', undefined, { deptId })">{{ t('opd.addSchedule') }}</el-button>
          </template>
        </template>
        <template v-else-if="tab === 'rooms'">
          <span style="flex: 1" />
          <el-button v-if="canEdit" type="primary" icon="Plus" @click="roomPanel?.open()">{{ t('opd.addRoom') }}</el-button>
        </template>
        <template v-else>
          <span class="hint">{{ t('opd.templateHint') }}</span>
          <span style="flex: 1" />
          <el-button v-if="canEdit" type="primary" icon="Plus" @click="formDialog?.open('template', undefined, { deptId })">{{ t('opd.addTemplate') }}</el-button>
        </template>
      </div>

      <!-- 周视图 -->
      <div v-if="tab === 'week'" v-loading="loading" class="grid-wrap">
        <table class="grid">
          <thead>
            <tr>
              <th class="first">{{ t('opd.deptRow') }}</th>
              <th v-for="d in days" :key="d.format('YYYYMMDD')" :class="{ today: d.format('YYYY-MM-DD') === today() }">
                {{ weekdayLabel(d.day() === 0 ? 7 : d.day()) }}<br /><span class="hint">{{ d.format('MM-DD') }}</span>
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!rows.length"><td colspan="8" class="hint" style="text-align: center; padding: 30px">{{ t('common.noData') }}</td></tr>
            <tr v-for="r in rows" :key="r.key">
              <td class="first">
                <div>{{ deptName(r.deptId) }}</div>
                <div><b>{{ doctorName(r.s) }}</b> <span v-if="r.s.titleCode" class="hint">{{ dictLabel('TITLE', r.s.titleCode) }}</span></div>
              </td>
              <td v-for="d in days" :key="d.format('YYYYMMDD')" :class="{ today: d.format('YYYY-MM-DD') === today() }">
                <div v-for="s in r.cells[d.format('YYYY-MM-DD')] ?? []" :key="s.id" class="chip" :class="{ stopped: s.status === 'STOPPED', past: isPast(s.workDate) }"
                     @click="openDetail(s)">
                  <span>{{ enumLabel('period', s.period) }}</span>
                  <span v-if="s.status === 'STOPPED'">{{ enumLabel('scheduleStatus', 'STOPPED') }}</span>
                  <span v-else class="cnt">{{ t('opd.usedOf', { used: s.used, capacity: s.capacity }) }}</span>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <!-- 周模板 -->
      <RoomPanel v-else-if="tab === 'rooms'" ref="roomPanel" :depts="depts" :dept-id="deptId" :can-edit="canEdit" @changed="loadRooms" />
      <el-table v-else :data="templates" size="small" border>
        <el-table-column :label="t('opd.dept')" width="120"><template #default="{ row }">{{ deptName(row.deptId) }}</template></el-table-column>
        <el-table-column :label="t('opd.doctor')" width="150">
          <template #default="{ row }">{{ doctorName(row) }} <span v-if="row.titleCode" class="hint">{{ dictLabel('TITLE', row.titleCode) }}</span></template>
        </el-table-column>
        <el-table-column :label="t('opd.weekday')" width="70"><template #default="{ row }">{{ weekdayLabel(row.weekday) }}</template></el-table-column>
        <el-table-column :label="t('opd.period')" width="70"><template #default="{ row }">{{ enumLabel('period', row.period) }}</template></el-table-column>
        <el-table-column :label="t('opd.time')" width="110"><template #default="{ row }">{{ hm(row.startTime) }}-{{ hm(row.endTime) }}</template></el-table-column>
        <el-table-column :label="t('opd.room')" width="110"><template #default="{ row }">{{ roomName(row.roomId) }}</template></el-table-column>
        <el-table-column :label="t('opd.slotMinutes')" prop="slotMinutes" width="100" />
        <el-table-column :label="t('opd.slotCapacity')" prop="slotCapacity" width="100" />
        <el-table-column :label="t('opd.clinicType')" width="110"><template #default="{ row }">{{ enumLabel('clinicType', row.clinicType) }}</template></el-table-column>
        <el-table-column :label="t('opd.chargeItem')" prop="chargeItemCode" width="110" />
        <el-table-column :label="t('common.status')" width="70">
          <template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('common.remarks')" prop="remark" min-width="100" />
        <el-table-column v-if="canEdit" :label="t('common.actions')" width="170" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="formDialog?.open('template', row)">{{ t('common.edit') }}</el-button>
            <el-button link @click="toggleTemplate(row)">{{ row.status === 1 ? t('common.disable') : t('common.enable') }}</el-button>
            <el-button link type="danger" @click="deleteTemplate(row)">{{ t('common.delete') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 排班详情 -->
    <el-dialog v-model="detailVisible" :title="detail ? `${deptName(detail.deptId)} · ${doctorName(detail)} · ${detail.workDate} ${enumLabel('period', detail.period)}` : ''" width="760px">
      <template v-if="detail">
        <el-descriptions :column="3" border size="small">
          <el-descriptions-item :label="t('opd.time')">{{ hm(detail.startTime) }}-{{ hm(detail.endTime) }}</el-descriptions-item>
          <el-descriptions-item :label="t('opd.clinicType')">{{ enumLabel('clinicType', detail.clinicType) }}</el-descriptions-item>
          <el-descriptions-item :label="t('opd.fee')">{{ detail.chargeItemName }} ¥{{ money(detail.fee) }}</el-descriptions-item>
          <el-descriptions-item :label="t('common.status')">
            <el-tag :type="detail.status === 'OPEN' ? 'success' : 'danger'" size="small">{{ enumLabel('scheduleStatus', detail.status) }}</el-tag>
            <span v-if="detail.stopReason" class="hint"> {{ detail.stopReason }}</span>
          </el-descriptions-item>
          <el-descriptions-item :label="t('opd.room')">{{ roomName(detail.roomId) || t('opd.noRoom') }}</el-descriptions-item>
          <el-descriptions-item :label="t('opd.slotMinutes')">{{ detail.slotMinutes }}</el-descriptions-item>
          <el-descriptions-item :label="t('opd.slotCapacity')" :span="2">{{ detail.slotCapacity }} · {{ t('opd.usedOf', { used: detail.used, capacity: detail.capacity }) }}</el-descriptions-item>
        </el-descriptions>
        <div class="sub">{{ t('opd.slots') }}</div>
        <div class="slots">
          <el-tag v-for="x in detail.slots" :key="x.id" :type="x.used >= x.capacity ? 'danger' : 'info'" effect="plain">
            {{ hm(x.startTime) }}-{{ hm(x.endTime) }} · {{ x.used }}/{{ x.capacity }}
          </el-tag>
        </div>
        <div class="sub">{{ t('opd.patients') }}</div>
        <el-table :data="detailVisits" size="small" :empty-text="t('opd.noPatients')">
          <el-table-column :label="t('opd.slotTime')" width="110"><template #default="{ row }">{{ slotTime(row) }}</template></el-table-column>
          <el-table-column :label="t('opd.queueNo')" prop="queueNo" width="60" />
          <el-table-column :label="t('opd.patient')" prop="patientName" />
          <el-table-column :label="t('patient.patientNo')" prop="patientNo" width="110" />
          <el-table-column :label="t('common.status')" width="90"><template #default="{ row }">{{ enumLabel('visitStatus', row.status) }}</template></el-table-column>
          <el-table-column :label="t('opd.source')" width="70"><template #default="{ row }">{{ enumLabel('visitSource', row.source) }}</template></el-table-column>
        </el-table>
      </template>
      <template #footer>
        <template v-if="canEdit && detail && !isPast(detail.workDate)">
          <el-button type="danger" plain :disabled="detail.used > 0" @click="remove">{{ t('common.delete') }}</el-button>
          <el-button v-if="detail.status === 'OPEN'" type="warning" @click="stop">{{ t('opd.stop') }}</el-button>
          <el-button v-else type="success" @click="resume">{{ t('opd.resume') }}</el-button>
          <el-button type="primary" @click="formDialog?.open('schedule', detail)">{{ t('common.edit') }}</el-button>
        </template>
        <el-button @click="detailVisible = false">{{ t('common.back') }}</el-button>
      </template>
    </el-dialog>

    <!-- 停诊影响的患者 -->
    <el-dialog v-model="stopVisible" :title="t('opd.stopVisitsTitle')" width="640px">
      <el-alert type="warning" :closable="false" show-icon :title="stopVisits.length ? t('opd.notifyTitle') : t('opd.noPatients')" style="margin-bottom: 10px" />
      <el-table v-if="stopVisits.length" :data="stopVisits" size="small">
        <el-table-column :label="t('opd.slotTime')" width="110"><template #default="{ row }">{{ slotTime(row) }}</template></el-table-column>
        <el-table-column :label="t('opd.patient')" prop="patientName" />
        <el-table-column :label="t('patient.patientNo')" prop="patientNo" width="110" />
        <el-table-column :label="t('common.status')" width="90"><template #default="{ row }">{{ enumLabel('visitStatus', row.status) }}</template></el-table-column>
        <el-table-column :label="t('opd.visitNo')" prop="visitNo" width="130" />
      </el-table>
      <template #footer><el-button type="primary" @click="stopVisible = false">{{ t('common.confirm') }}</el-button></template>
    </el-dialog>

    <el-dialog v-model="genVisible" :title="t('opd.generate')" width="460px">
      <el-form label-width="90px">
        <el-form-item :label="t('opd.generateRange')">
          <el-date-picker v-model="genRange" type="daterange" value-format="YYYY-MM-DD" :clearable="false" />
        </el-form-item>
        <el-form-item :label="t('opd.dept')">{{ deptId ? deptName(deptId) : t('opd.allDepts') }}</el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="genVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" @click="generate">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <ScheduleFormDialog ref="formDialog" @saved="onSaved" />
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.grid-wrap { overflow: auto; }
.grid { width: 100%; border-collapse: collapse; table-layout: fixed; font-size: 13px; }
.grid th, .grid td { border: 1px solid var(--el-border-color-lighter); padding: 6px; vertical-align: top; }
.grid th { background: var(--el-fill-color-light); font-weight: 500; }
.grid .first { width: 150px; text-align: left; }
.grid .today { background: var(--el-color-primary-light-9); }
.chip { display: flex; justify-content: space-between; gap: 6px; padding: 2px 6px; margin-bottom: 4px; border-radius: 4px; cursor: pointer;
  background: var(--el-color-success-light-9); border: 1px solid var(--el-color-success-light-5); }
.chip:hover { border-color: var(--el-color-primary); }
.chip.stopped { background: var(--el-color-danger-light-9); border-color: var(--el-color-danger-light-5); color: var(--el-color-danger); }
.chip.past { opacity: 0.6; }
.cnt { color: var(--el-text-color-secondary); }
.sub { margin: 14px 0 6px; font-weight: 600; }
.slots { display: flex; flex-wrap: wrap; gap: 6px; }
</style>
