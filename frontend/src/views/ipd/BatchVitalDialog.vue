<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage } from 'element-plus'
import { nursingApi } from '@/api'
import type { Admission, VitalForm } from '@/api/types'
import { slotNow } from './useNursing'

/** 病区批量录入：选一个时间点，在科患者一人一行（已有记录带出来可修改），空行不保存。 */
const props = defineProps<{ wardId: string }>()
const emit = defineEmits<{ saved: [] }>()
const visible = defineModel<boolean>({ required: true })
const { t } = useI18n()

interface Row { admission: Admission; v: VitalForm }
const at = ref(slotNow())
const rows = ref<Row[]>([])
const loading = ref(false)
const saving = ref(false)

async function load() {
  loading.value = true
  try {
    const list = await nursingApi.wardSheet(props.wardId, dayjs(at.value).format('YYYY-MM-DDTHH:mm:ss'))
    rows.value = list.map((r) => ({ admission: r.admission, v: r.vital ? { ...r.vital } : { tempSite: 'AXILLA' } }))
  } finally { loading.value = false }
}
watch(visible, (v) => { if (v) { at.value = slotNow(); load() } })
watch(at, () => visible.value && load())

async function save() {
  saving.value = true
  try {
    const n = await nursingApi.batch(props.wardId, dayjs(at.value).format('YYYY-MM-DDTHH:mm:ss'),
      rows.value.map((r) => ({ admissionId: r.admission.id, vital: r.v })))
    ElMessage.success(t('nur.batchSaved', { n }))
    visible.value = false
    emit('saved')
  } finally { saving.value = false }
}
</script>

<template>
  <el-dialog v-model="visible" :title="t('nur.batchTitle')" width="1040px" top="5vh" data-test="batch-dialog">
    <div class="bar">
      <span>{{ t('nur.measureAt') }}</span>
      <el-date-picker v-model="at" type="datetime" format="YYYY-MM-DD HH:mm" value-format="YYYY-MM-DDTHH:mm:ss" :clearable="false" data-test="batch-at" />
      <span class="hint">{{ t('nur.batchHint') }}</span>
    </div>
    <el-table v-loading="loading" :data="rows" size="small" max-height="520" class="btable">
      <el-table-column :label="t('ipd.bed')" width="56"><template #default="{ row }"><b>{{ row.admission.bedNo }}</b></template></el-table-column>
      <el-table-column :label="t('patient.name')" width="130" show-overflow-tooltip><template #default="{ row }">{{ row.admission.patientName }}</template></el-table-column>
      <el-table-column :label="t('nur.f.temperature')" width="100">
        <template #default="{ row }"><el-input-number v-model="row.v.temperature" :min="34" :max="43" :step="0.1" :precision="1" :controls="false" data-test="b-temp" /></template>
      </el-table-column>
      <el-table-column :label="t('nur.f.pulse')" width="80">
        <template #default="{ row }"><el-input-number v-model="row.v.pulse" :min="20" :max="250" :controls="false" data-test="b-pulse" /></template>
      </el-table-column>
      <el-table-column :label="t('nur.f.respiration')" width="80">
        <template #default="{ row }"><el-input-number v-model="row.v.respiration" :min="5" :max="80" :controls="false" /></template>
      </el-table-column>
      <el-table-column :label="t('nur.f.bp')" width="140">
        <template #default="{ row }"><div class="bp"><el-input-number v-model="row.v.bpSys" :min="30" :max="300" :controls="false" />/<el-input-number v-model="row.v.bpDia" :min="20" :max="200" :controls="false" /></div></template>
      </el-table-column>
      <el-table-column label="SpO2" width="76">
        <template #default="{ row }"><el-input-number v-model="row.v.spo2" :min="50" :max="100" :controls="false" /></template>
      </el-table-column>
      <el-table-column :label="t('nur.f.stool')" width="72">
        <template #default="{ row }"><el-input v-model="row.v.stool" maxlength="10" /></template>
      </el-table-column>
      <el-table-column :label="t('nur.f.intake')" width="84">
        <template #default="{ row }"><el-input-number v-model="row.v.intakeMl" :min="0" :max="20000" :controls="false" /></template>
      </el-table-column>
      <el-table-column :label="t('nur.f.output')" width="84">
        <template #default="{ row }"><el-input-number v-model="row.v.outputMl" :min="0" :max="20000" :controls="false" /></template>
      </el-table-column>
      <el-table-column :label="t('nur.f.weight')" width="84">
        <template #default="{ row }"><el-input-number v-model="row.v.weight" :min="0.5" :max="300" :precision="1" :controls="false" /></template>
      </el-table-column>
    </el-table>
    <template #footer>
      <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
      <el-button type="primary" :loading="saving" :disabled="!rows.length" data-test="batch-save" @click="save">{{ t('common.save') }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.bar { display: flex; gap: 10px; align-items: center; margin-bottom: 10px; }
.btable :deep(.el-input-number) { width: 100%; }
.bp { display: flex; align-items: center; gap: 2px; }
</style>
