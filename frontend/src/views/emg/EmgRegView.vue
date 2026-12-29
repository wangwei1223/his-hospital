<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { emgApi, orgApi } from '@/api'
import type { EmgBill, EmgOptions, EmgScheduleRow, EmgVisit } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'
import { useDictStore } from '@/stores/dict'
import EmgPatientPicker, { type Picked } from './EmgPatientPicker.vue'
import { printReceipt } from './emgPrint'

/**
 * 应急挂号（EMG-02）：号源来自最近一次同步的主系统排班（主系统已用 + 应急期间已挂计算剩余）。
 * 挂号即收挂号费，生成应急挂号号（YG）与应急收费单号（YJ），独立号段，不与主系统冲突。
 */
const { t } = useI18n()
/** 拼接枚举键；值为空（表格列初始化时 row 为空对象）返回空串，避免缺键告警。 */
const tv = (prefix: string, v?: string | null) => (v ? t(prefix + v) : '')
const { ln } = useLocaleName()
const { dictLabel, dateTime } = useFormat()
const dict = useDictStore()

const opts = ref<EmgOptions>()
const hospital = ref('')
const schedules = ref<EmgScheduleRow[]>([])
const deptFilter = ref('')
const picker = ref<InstanceType<typeof EmgPatientPicker>>()
const patient = ref<Picked | null>(null)
const scheduleId = ref('')
const payMethod = ref('CASH')
const payRef = ref('')
const saving = ref(false)
const last = ref<EmgBill | null>(null)
const visits = ref<EmgVisit[]>([])

const nm = (name?: string | null, nameEn?: string | null) => (name ? ln({ name, nameEn }) : '')
const depts = computed(() => {
  const m = new Map<string, { id: string; name: string }>()
  for (const s of schedules.value) if (!m.has(s.deptId)) m.set(s.deptId, { id: s.deptId, name: nm(s.deptName, s.deptNameEn) })
  return [...m.values()]
})
const shown = computed(() => schedules.value.filter((s) => !deptFilter.value || s.deptId === deptFilter.value))
const selected = computed(() => schedules.value.find((s) => s.id === scheduleId.value))

async function load() {
  schedules.value = await emgApi.schedules()
  visits.value = await emgApi.visits({})
}

onMounted(async () => {
  dict.load(['GENDER', 'TITLE'])
  opts.value = await emgApi.options()
  orgApi.institution().then((i) => { hospital.value = ln(i) }).catch(() => undefined)
  await load()
})

function rowClass({ row }: { row: EmgScheduleRow }) {
  return row.id === scheduleId.value ? 'sel' : row.status !== 'OPEN' || row.remaining <= 0 ? 'off' : ''
}
function pick(row: EmgScheduleRow) {
  if (row.status !== 'OPEN') { ElMessage.warning(t('emg.scheduleStopped')); return }
  scheduleId.value = row.id
}

async function submit() {
  if (!patient.value) { ElMessage.warning(t('emg.patientRequired')); return }
  if (!scheduleId.value) { ElMessage.warning(t('emg.scheduleRequired')); return }
  saving.value = true
  try {
    const b = await emgApi.register({ patient: patient.value.ref, scheduleId: scheduleId.value, payMethod: payMethod.value, payRef: payRef.value.trim() || null })
    last.value = b
    ElMessage.success(t('emg.registered', { visitNo: b.visitNo, billNo: b.billNo }))
    if (selected.value && selected.value.remaining <= 1) ElMessage.warning(t('emg.overbookNote'))
    // 新患者已在应急服务器建档：后续收费引用同一应急患者，避免重复建档
    if (!patient.value.mainPatientId && !patient.value.emgPatientId) picker.value?.setEmgPatient(b.patientId, b.patientName)
    payRef.value = ''
    await load()
  } finally { saving.value = false }
}

function next() {
  picker.value?.clear()
  scheduleId.value = ''
  last.value = null
}
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="sec-title">{{ t('emg.stepPatient') }}</div>
      <EmgPatientPicker ref="picker" @picked="(p) => (patient = p)" />
    </div>
    <div class="card">
      <div class="sec-title">
        {{ t('emg.stepSchedule') }}
        <el-select v-model="deptFilter" clearable :placeholder="t('emg.f.dept')" size="small" style="width: 160px; margin-left: 12px" data-test="emg-reg-dept">
          <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="d.name" />
        </el-select>
        <span class="muted">{{ t('emg.snapshotAt', { at: dateTime(opts?.snapshotAt) || '—' }) }}</span>
      </div>
      <el-table :data="shown" size="small" max-height="300" highlight-current-row :row-class-name="rowClass" data-test="emg-sched" @row-click="pick">
        <el-table-column :label="t('emg.f.dept')" min-width="110"><template #default="{ row }">{{ nm(row.deptName, row.deptNameEn) }}</template></el-table-column>
        <el-table-column :label="t('emg.f.doctor')" width="110"><template #default="{ row }">{{ nm(row.doctorName, row.doctorNameEn) || t('emg.deptClinic') }}</template></el-table-column>
        <el-table-column :label="t('emg.f.title')" width="100"><template #default="{ row }">{{ dictLabel('TITLE', row.titleCode) }}</template></el-table-column>
        <el-table-column :label="t('emg.f.period')" width="120"><template #default="{ row }">{{ row.startTime }}-{{ row.endTime }}</template></el-table-column>
        <el-table-column :label="t('emg.f.regItem')" min-width="120"><template #default="{ row }">{{ nm(row.chargeItemName, row.chargeItemNameEn) }}</template></el-table-column>
        <el-table-column :label="t('emg.f.fee')" width="80" align="right"><template #default="{ row }">{{ Number(row.fee ?? 0).toFixed(2) }}</template></el-table-column>
        <el-table-column :label="t('emg.f.remaining')" width="150">
          <template #default="{ row }">
            <span :class="{ warn: row.remaining <= 0 }">{{ row.remaining }}</span>
            <span class="muted"> / {{ row.capacity }}（{{ t('emg.localUsed', { n: row.localUsed }) }}）</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="80">
          <template #default="{ row }"><el-tag size="small" :type="row.status === 'OPEN' ? 'success' : 'info'">{{ tv('emg.schedStatus.', row.status) }}</el-tag></template>
        </el-table-column>
      </el-table>
    </div>
    <div class="card">
      <el-form inline @submit.prevent="submit">
        <el-form-item :label="t('emg.f.payMethod')">
          <el-radio-group v-model="payMethod" data-test="emg-reg-pay">
            <el-radio-button v-for="m in opts?.payMethods ?? []" :key="m" :value="m">{{ tv('emg.pay.', m) }}</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="payMethod !== 'CASH'" :label="t('emg.f.payRef')"><el-input v-model="payRef" style="width: 180px" maxlength="64" /></el-form-item>
        <el-form-item>
          <span class="amount">{{ t('emg.payable') }}：{{ Number(selected?.fee ?? 0).toFixed(2) }}</span>
          <el-button type="primary" native-type="submit" :loading="saving" :disabled="!patient || !scheduleId" data-test="emg-reg-submit">{{ t('emg.doRegister') }}</el-button>
        </el-form-item>
      </el-form>
      <el-alert v-if="last" type="success" :closable="false" class="done" data-test="emg-reg-done">
        <template #title>{{ t('emg.registered', { visitNo: last.visitNo, billNo: last.billNo }) }}</template>
        <el-button size="small" data-test="emg-reg-print" @click="printReceipt(last!, hospital)">{{ t('common.print') }}</el-button>
        <el-button size="small" type="primary" @click="next">{{ t('emg.nextPatient') }}</el-button>
      </el-alert>
    </div>
    <div class="card">
      <div class="sec-title">{{ t('emg.todayVisits', { n: visits.length }) }}</div>
      <el-table :data="visits" size="small" max-height="260" data-test="emg-visits">
        <el-table-column prop="visitNo" :label="t('emg.f.visitNo')" width="130" />
        <el-table-column prop="patientName" :label="t('emg.f.name')" width="100" />
        <el-table-column :label="t('emg.f.dept')" min-width="120"><template #default="{ row }">{{ nm(row.deptName, row.deptNameEn) }}</template></el-table-column>
        <el-table-column :label="t('emg.f.doctor')" width="110"><template #default="{ row }">{{ nm(row.doctorName, row.doctorNameEn) }}</template></el-table-column>
        <el-table-column :label="t('emg.f.visitAt')" width="170"><template #default="{ row }">{{ dateTime(row.visitAt) }}</template></el-table-column>
      </el-table>
    </div>
  </div>
</template>

<style scoped>
.card + .card { margin-top: 12px; }
.sec-title { font-weight: 600; margin-bottom: 10px; display: flex; align-items: center; gap: 8px; }
.muted { color: #909399; font-weight: normal; font-size: 12px; }
.warn { color: #e6a23c; font-weight: 600; }
.amount { font-size: 16px; font-weight: 600; margin-right: 12px; }
.done { margin-top: 8px; }
:deep(.el-table .sel) { --el-table-tr-bg-color: #ecf5ff; }
:deep(.el-table .off) { color: #c0c4cc; }
</style>
