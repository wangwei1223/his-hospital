<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { nursingApi } from '@/api'
import type { Admission, NursingRecord, NursingRecordForm } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { printDocument } from '@/print'
import { useExec } from './useExec'

/** 一般护理记录单：按时间记录病情观察与护理措施。记录人 24 小时内可修改，作废须填原因；打印不含作废记录。 */
const props = defineProps<{ admission: Admission; editable?: boolean }>()
const { t } = useI18n()
const { enumLabel } = useFormat()
const { patientScope } = useExec()

const CONSCIOUSNESS = ['CLEAR', 'DROWSY', 'CONFUSED', 'STUPOR', 'COMA']
const list = ref<NursingRecord[]>([])
const showVoided = ref(false)
const loading = ref(false)
async function load() {
  loading.value = true
  try { list.value = await nursingApi.records(props.admission.id, showVoided.value) } finally { loading.value = false }
}
watch([() => props.admission.id, showVoided], load, { immediate: true })

const dlg = ref(false)
const editing = ref<NursingRecord | null>(null)
const form = reactive<NursingRecordForm>({})
const saving = ref(false)
function open(r?: NursingRecord) {
  editing.value = r ?? null
  for (const k of Object.keys(form)) delete (form as Record<string, unknown>)[k]
  Object.assign(form, r ? { ...r } : { recordAt: dayjs().second(0).format('YYYY-MM-DDTHH:mm:ss'), consciousness: 'CLEAR', content: '' })
  dlg.value = true
}
async function save() {
  saving.value = true
  try {
    if (editing.value) await nursingApi.updateRecord(editing.value.id, form)
    else await nursingApi.createRecord(props.admission.id, form)
    ElMessage.success(t('common.saved'))
    dlg.value = false
    load()
  } finally { saving.value = false }
}
async function voidIt(r: NursingRecord) {
  const { value } = await ElMessageBox.prompt(t('nur.voidPrompt'), t('nur.void'), {
    inputValidator: (v) => !!v?.trim() || t('ipo.reasonRequired'), type: 'warning' })
  await nursingApi.voidRecord(r.id, value.trim())
  ElMessage.success(t('nur.voided'))
  load()
}

async function print() {
  const rows = (showVoided.value ? await nursingApi.records(props.admission.id, false) : list.value).map((r) => ({
    recordAt: dayjs(r.recordAt).format('MM-DD HH:mm'), temperature: r.temperature ?? '', pulse: r.pulse ?? '', respiration: r.respiration ?? '',
    bp: r.bpSys ? `${r.bpSys}/${r.bpDia}` : '', spo2: r.spo2 ?? '', consciousness: enumLabel('consciousness', r.consciousness),
    intake: r.intakeMl ?? '', output: r.outputMl ?? '', content: r.content, nurseName: r.nurseName ?? '',
  }))
  await printDocument('NURSING_RECORD', { ...patientScope(props.admission), sheet: { rows } }, { bizId: props.admission.id })
}
defineExpose({ reload: load })
</script>

<template>
  <div v-loading="loading">
    <div class="toolbar">
      <el-checkbox v-model="showVoided" data-test="show-voided">{{ t('nur.showVoided') }}</el-checkbox>
      <span class="grow" />
      <el-button v-if="editable" type="primary" size="small" icon="Plus" data-test="record-add" @click="open()">{{ t('nur.addRecord') }}</el-button>
      <el-button size="small" icon="Printer" :disabled="!list.length" data-test="record-print" @click="print">{{ t('common.print') }}</el-button>
    </div>
    <el-table :data="list" size="small" :row-class-name="({ row }: { row: NursingRecord }) => (row.status === 'VOIDED' ? 'voided' : '')" data-test="record-table">
      <el-table-column :label="t('nur.recordAt')" width="110"><template #default="{ row }">{{ dayjs(row.recordAt).format('MM-DD HH:mm') }}</template></el-table-column>
      <el-table-column :label="t('nur.vitalsShort')" width="160">
        <template #default="{ row }">
          <span class="hint">{{ [row.temperature ? `T ${row.temperature}` : '', row.pulse ? `P ${row.pulse}` : '', row.respiration ? `R ${row.respiration}` : '',
            row.bpSys ? `BP ${row.bpSys}/${row.bpDia}` : '', row.spo2 ? `SpO2 ${row.spo2}` : ''].filter(Boolean).join(' ') }}</span>
        </template>
      </el-table-column>
      <el-table-column :label="t('nur.f.consciousness')" width="90"><template #default="{ row }">{{ enumLabel('consciousness', row.consciousness) }}</template></el-table-column>
      <el-table-column :label="t('nur.io')" width="90">
        <template #default="{ row }"><span class="hint">{{ [row.intakeMl != null ? `↓${row.intakeMl}` : '', row.outputMl != null ? `↑${row.outputMl}` : ''].filter(Boolean).join(' ') }}</span></template>
      </el-table-column>
      <el-table-column :label="t('nur.f.content')" min-width="260">
        <template #default="{ row }">
          <span class="content">{{ row.content }}</span>
          <div v-if="row.status === 'VOIDED'" class="void">{{ t('nur.voidedBy', { name: row.voidedName, reason: row.voidReason }) }}</div>
        </template>
      </el-table-column>
      <el-table-column :label="t('nur.nurse')" prop="nurseName" width="80" />
      <el-table-column v-if="editable" width="120" align="right" fixed="right">
        <template #default="{ row }">
          <template v-if="row.status === 'NORMAL'">
            <el-button v-if="row.editable" link type="primary" size="small" data-test="record-edit" @click="open(row)">{{ t('common.edit') }}</el-button>
            <el-button link type="danger" size="small" data-test="record-void" @click="voidIt(row)">{{ t('nur.void') }}</el-button>
          </template>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dlg" :title="editing ? t('nur.editRecord') : t('nur.addRecord')" width="640px" data-test="record-dialog">
      <el-form label-width="96px" size="small" class="rform">
        <el-form-item :label="t('nur.recordAt')" required>
          <el-date-picker v-model="form.recordAt" type="datetime" format="YYYY-MM-DD HH:mm" value-format="YYYY-MM-DDTHH:mm:ss" :clearable="false" />
        </el-form-item>
        <el-row :gutter="8">
          <el-col :span="8"><el-form-item :label="t('nur.f.temperature')">
            <el-input-number v-model="form.temperature" :min="34" :max="43" :step="0.1" :precision="1" :controls="false" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('nur.f.pulse')"><el-input-number v-model="form.pulse" :min="20" :max="250" :controls="false" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('nur.f.respiration')"><el-input-number v-model="form.respiration" :min="5" :max="80" :controls="false" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('nur.f.bp')">
            <div class="bp"><el-input-number v-model="form.bpSys" :min="30" :max="300" :controls="false" />/<el-input-number v-model="form.bpDia" :min="20" :max="200" :controls="false" /></div>
          </el-form-item></el-col>
          <el-col :span="8"><el-form-item label="SpO2 (%)"><el-input-number v-model="form.spo2" :min="50" :max="100" :controls="false" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('nur.f.consciousness')">
            <el-select v-model="form.consciousness" clearable><el-option v-for="c in CONSCIOUSNESS" :key="c" :value="c" :label="enumLabel('consciousness', c)" /></el-select>
          </el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('nur.f.intake')"><el-input-number v-model="form.intakeMl" :min="0" :max="20000" :controls="false" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('nur.f.output')"><el-input-number v-model="form.outputMl" :min="0" :max="20000" :controls="false" /></el-form-item></el-col>
        </el-row>
        <el-form-item :label="t('nur.f.content')" required>
          <el-input v-model="form.content" type="textarea" :rows="5" maxlength="2000" show-word-limit data-test="record-content" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dlg = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="saving" data-test="record-save" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 8px; }
.grow { flex: 1; }
.content { white-space: pre-wrap; }
.void { color: var(--el-color-danger); font-size: 12px; }
:deep(.voided) { color: var(--el-text-color-placeholder); text-decoration: line-through; }
.rform :deep(.el-input-number) { width: 100%; }
.bp { display: flex; align-items: center; gap: 2px; }
</style>
