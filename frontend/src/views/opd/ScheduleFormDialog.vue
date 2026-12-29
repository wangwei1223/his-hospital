<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { opdApi, orgApi } from '@/api'
import type { ClinicType, Dept, OpdRoom, OpdSchedule, OpdTemplate, Period, ScheduleForm, Staff } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { hm, today } from './useOpd'

/** 排班 / 周模板表单。kind=template 填星期，kind=schedule 填日期。 */
const emit = defineEmits<{ saved: [] }>()
const { t } = useI18n()
const { enumLabel, dictLabel } = useFormat()
const { ln } = useLocaleName()

const PERIOD_TIMES: Record<Period, [string, string]> = { AM: ['08:00', '12:00'], PM: ['14:00', '17:30'], EVE: ['18:00', '22:00'] }
const CLINIC_TYPES: ClinicType[] = ['GENERAL', 'ASSOCIATE', 'CHIEF', 'EXPERT', 'EMERGENCY']

const visible = ref(false)
const kind = ref<'template' | 'schedule'>('schedule')
const editId = ref<string>()
const locked = ref(false)          // 已有人占号：只能加号、改号别费用
const saving = ref(false)
const depts = ref<Dept[]>([])
const doctors = ref<Staff[]>([])
const rooms = ref<OpdRoom[]>([])
const empty = (): ScheduleForm => ({ deptId: undefined, doctorId: null, weekday: 1, workDate: today(), period: 'AM', startTime: '08:00', endTime: '12:00',
  slotMinutes: 30, slotCapacity: 4, clinicType: '', chargeItemCode: '', remark: '', roomId: null })
const form = reactive<ScheduleForm>(empty())

const title = computed(() => (kind.value === 'template'
  ? t(editId.value ? 'opd.editTemplate' : 'opd.addTemplate')
  : t(editId.value ? 'opd.editSchedule' : 'opd.addSchedule')))

async function loadDepts() {
  if (!depts.value.length) depts.value = (await orgApi.depts({})).filter((d) => d.outpatient === 1)
}

async function open(k: 'template' | 'schedule', row?: OpdTemplate | OpdSchedule, preset?: Partial<ScheduleForm>) {
  kind.value = k
  editId.value = row?.id
  locked.value = !!row && 'used' in row && row.used > 0
  Object.assign(form, empty(), preset ?? {})
  if (row) {
    Object.assign(form, {
      deptId: row.deptId, doctorId: row.doctorId ?? null, period: row.period, startTime: hm(row.startTime), endTime: hm(row.endTime),
      slotMinutes: row.slotMinutes, slotCapacity: row.slotCapacity, clinicType: row.clinicType, chargeItemCode: row.chargeItemCode,
      roomId: row.roomId ?? null,
    })
    if ('weekday' in row) Object.assign(form, { weekday: row.weekday, remark: row.remark ?? '' })
    if ('workDate' in row) form.workDate = row.workDate
  }
  await loadDepts()
  visible.value = true
}

watch(() => form.deptId, async (d, old) => {
  ;[doctors.value, rooms.value] = d ? await Promise.all([orgApi.staffOptions({ staffType: 'DOCTOR', deptId: d }), opdApi.rooms(d, true)]) : [[], []]
  if (old !== undefined && !editId.value) form.doctorId = null
  if (form.roomId && !rooms.value.some((r) => r.id === form.roomId)) form.roomId = null
})

// 新增时按科室 / 医生带出默认号别和诊查费
watch(() => [form.deptId, form.doctorId], async () => {
  if (editId.value || !form.deptId) return
  const d = await opdApi.defaults(form.deptId, form.doctorId)
  form.clinicType = d.clinicType
  form.chargeItemCode = d.chargeItemCode
})

watch(() => form.period, (p) => {
  if (editId.value) return
  ;[form.startTime, form.endTime] = PERIOD_TIMES[p]
})

const slotCount = computed(() => {
  const [sh, sm] = form.startTime.split(':').map(Number)
  const [eh, em] = form.endTime.split(':').map(Number)
  const mins = (eh! * 60 + em!) - (sh! * 60 + sm!)
  return mins > 0 && form.slotMinutes > 0 ? Math.ceil(mins / form.slotMinutes) : 0
})

async function save() {
  if (!form.deptId) { ElMessage.warning(t('common.required', { field: t('opd.dept') })); return }
  saving.value = true
  try {
    const f = { ...form, doctorId: form.doctorId || null, roomId: form.roomId || null, clinicType: form.clinicType || undefined, chargeItemCode: form.chargeItemCode || undefined }
    if (kind.value === 'template') await opdApi.saveTemplate(editId.value, f)
    else if (editId.value) await opdApi.updateSchedule(editId.value, f)
    else await opdApi.createSchedule(f)
    ElMessage.success(t('common.saved'))
    visible.value = false
    emit('saved')
  } finally { saving.value = false }
}

defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" :title="title" width="560px" :close-on-click-modal="false">
    <el-alert v-if="locked" type="warning" :closable="false" show-icon :title="t('opd.structureLocked')" style="margin-bottom: 12px" />
    <el-form label-width="110px">
      <el-form-item :label="t('opd.dept')" required>
        <el-select v-model="form.deptId" filterable :disabled="!!editId && kind === 'schedule'" style="width: 100%">
          <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="ln(d)" />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('opd.doctor')">
        <el-select v-model="form.doctorId" clearable filterable :placeholder="t('opd.deptGeneral')" :disabled="!!editId && kind === 'schedule'" style="width: 100%">
          <el-option v-for="d in doctors" :key="d.id" :value="d.id" :label="`${ln(d)} ${dictLabel('TITLE', d.titleCode)}`" />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('opd.room')">
        <el-select v-model="form.roomId" clearable :placeholder="t('opd.noRoom')" style="width: 200px">
          <el-option v-for="r in rooms" :key="r.id" :value="r.id" :label="ln(r)" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="kind === 'template'" :label="t('opd.weekday')" required>
        <el-radio-group v-model="form.weekday">
          <el-radio-button v-for="w in 7" :key="w" :value="w">{{ enumLabel('weekday', String(w)) }}</el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item v-else :label="t('opd.workDate')" required>
        <el-date-picker v-model="form.workDate" type="date" value-format="YYYY-MM-DD" :disabled="!!editId" :clearable="false" />
      </el-form-item>
      <el-form-item :label="t('opd.period')" required>
        <el-radio-group v-model="form.period" :disabled="!!editId && kind === 'schedule'">
          <el-radio-button v-for="p in ['AM', 'PM', 'EVE'] as Period[]" :key="p" :value="p">{{ enumLabel('period', p) }}</el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item :label="t('opd.time')" required>
        <el-time-select v-model="form.startTime" start="00:00" end="23:30" step="00:30" :disabled="locked" :clearable="false" style="width: 120px" />
        <span style="margin: 0 8px">-</span>
        <el-time-select v-model="form.endTime" start="00:30" end="23:59" step="00:30" :disabled="locked" :clearable="false" style="width: 120px" />
      </el-form-item>
      <el-form-item :label="t('opd.slotMinutes')" required>
        <el-input-number v-model="form.slotMinutes" :min="5" :max="240" :step="5" :disabled="locked" />
      </el-form-item>
      <el-form-item :label="t('opd.slotCapacity')" required>
        <el-input-number v-model="form.slotCapacity" :min="1" :max="200" />
        <span class="hint" style="margin-left: 10px">{{ t('opd.capacityTotal', { n: slotCount * form.slotCapacity }) }}</span>
      </el-form-item>
      <el-form-item :label="t('opd.clinicType')">
        <el-select v-model="form.clinicType" clearable style="width: 200px">
          <el-option v-for="c in CLINIC_TYPES" :key="c" :value="c" :label="enumLabel('clinicType', c)" />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('opd.chargeItem')">
        <el-input v-model="form.chargeItemCode" clearable style="width: 200px" />
        <div class="hint" style="width: 100%">{{ t('opd.defaultHint') }}</div>
      </el-form-item>
      <el-form-item v-if="kind === 'template'" :label="t('common.remarks')">
        <el-input v-model="form.remark" maxlength="200" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
      <el-button type="primary" :loading="saving" @click="save">{{ t('common.save') }}</el-button>
    </template>
  </el-dialog>
</template>
