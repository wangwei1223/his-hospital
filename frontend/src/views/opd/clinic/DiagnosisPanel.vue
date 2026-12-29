<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { catalogApi, clinicApi } from '@/api'
import type { CatalogRow, ClinicWorkspace, DiagnosisVO } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'

/** 门诊诊断（OPD-06）：ICD-10 诊断库检索，必须有且只有一个主诊断，可标"疑似"。 */
const props = defineProps<{ ws: ClinicWorkspace; editable: boolean }>()
const emit = defineEmits<{ saved: [list: DiagnosisVO[]] }>()
const { t } = useI18n()
const { ln } = useLocaleName()

const list = ref<DiagnosisVO[]>([])
const dirty = ref(false)
const busy = ref(false)
const options = ref<CatalogRow[]>([])
const searching = ref(false)
watch(() => props.ws.diagnoses, (v) => { list.value = v.map((d) => ({ ...d })); dirty.value = false }, { immediate: true })
defineExpose({ dirty })

async function search(q: string) {
  if (!q?.trim()) return
  searching.value = true
  try { options.value = await catalogApi('diagnoses').options({ keyword: q.trim(), limit: 20 }) } finally { searching.value = false }
}
function add(code: string) {
  const d = options.value.find((o) => o.code === code)
  if (!d || list.value.some((x) => x.code === code)) return
  list.value.push({ code: d.code!, name: d.name, nameEn: d.nameEn, main: !list.value.length, suspected: false })
  dirty.value = true
}
function setMain(i: number) { list.value.forEach((d, j) => (d.main = i === j)); dirty.value = true }
function remove(i: number) {
  const [d] = list.value.splice(i, 1)
  if (d?.main && list.value.length) list.value[0]!.main = true
  dirty.value = true
}
function up(i: number) {
  if (i < 1) return
  const [d] = list.value.splice(i, 1)
  list.value.splice(i - 1, 0, d!)
  dirty.value = true
}
async function save() {
  busy.value = true
  try {
    const r = await clinicApi.saveDiagnoses(props.ws.visit.id, list.value.map((d) => ({ code: d.code, main: d.main, suspected: d.suspected })))
    list.value = r.map((d) => ({ ...d }))
    dirty.value = false
    ElMessage.success(t('clinic.diagnosisSaved'))
    emit('saved', r)
  } finally { busy.value = false }
}
</script>

<template>
  <div data-test="diag-panel">
    <div v-if="editable" class="row">
      <el-select :model-value="undefined" filterable remote :remote-method="search" :loading="searching" :placeholder="t('clinic.searchDiagnosis')"
                 style="width: 420px" data-test="diag-search" @change="add">
        <el-option v-for="o in options" :key="o.code" :value="o.code!" :label="ln(o)">
          <span>{{ ln(o) }}</span><span class="muted"> {{ o.externalCode || o.code }}</span>
        </el-option>
      </el-select>
      <el-button type="primary" :disabled="!dirty" :loading="busy" data-test="diag-save" @click="save">{{ t('clinic.saveDiagnoses') }}</el-button>
      <el-tag v-if="dirty" type="warning" size="small">{{ t('emr.unsaved') }}</el-tag>
    </div>
    <el-table :data="list" size="small" style="margin-top: 10px" :empty-text="t('clinic.noDiagnosis')" data-test="diag-list">
      <el-table-column type="index" width="44" />
      <el-table-column :label="t('clinic.diagnoses')" min-width="240">
        <template #default="{ row }">{{ ln(row) }}<span v-if="row.suspected">？</span> <span class="muted">{{ row.code }}</span></template>
      </el-table-column>
      <el-table-column :label="t('clinic.main')" width="90" align="center">
        <template #default="{ row, $index }">
          <el-radio :model-value="row.main" :value="true" :disabled="!editable" data-test="diag-main" @change="setMain($index)">&nbsp;</el-radio>
        </template>
      </el-table-column>
      <el-table-column :label="t('clinic.suspected')" width="90" align="center">
        <template #default="{ row }"><el-checkbox v-model="row.suspected" :disabled="!editable" @change="dirty = true" /></template>
      </el-table-column>
      <el-table-column v-if="editable" width="90">
        <template #default="{ $index }">
          <el-button link icon="Top" :disabled="$index === 0" @click="up($index)" />
          <el-button link type="danger" icon="Delete" @click="remove($index)" />
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.row { display: flex; gap: 8px; align-items: center; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
