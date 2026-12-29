<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { nursingApi } from '@/api'
import type { Vital, VitalChartData, VitalForm } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { buildDocument, printHtml } from '@/print/engine'
import VitalChart from './VitalChart.vue'
import { slotNow } from './useNursing'

/** 体温单：按周翻页查看曲线，护士录入 / 修改 / 删除测量记录（editable），打印 A4。 */
const props = defineProps<{ admissionId: string; editable?: boolean }>()
const { t } = useI18n()
const { enumLabel } = useFormat()

const data = ref<VitalChartData | null>(null)
const from = ref<string | undefined>()
const loading = ref(false)
const svg = ref<SVGSVGElement | null>(null)
const showList = ref(false)

async function load() {
  loading.value = true
  try {
    data.value = await nursingApi.chart(props.admissionId, from.value, from.value ? dayjs(from.value).add(6, 'day').format('YYYY-MM-DD') : undefined)
    from.value = data.value.from
  } finally { loading.value = false }
}
watch(() => props.admissionId, () => { from.value = undefined; load() }, { immediate: true })

const startDay = computed(() => (data.value ? dayjs(data.value.admission.wardInAt ?? data.value.admission.admittedAt).format('YYYY-MM-DD') : ''))
const weekNo = computed(() => (data.value ? Math.floor(dayjs(data.value.from).diff(startDay.value, 'day') / 7) + 1 : 1))
function week(n: number) { from.value = dayjs(from.value).add(n * 7, 'day').format('YYYY-MM-DD'); load() }
function current() { from.value = dayjs(startDay.value).add(Math.floor(dayjs().diff(startDay.value, 'day') / 7) * 7, 'day').format('YYYY-MM-DD'); load() }

// ---------------------------------------------------------------- 录入
const SITES = ['AXILLA', 'ORAL', 'RECTAL', 'EAR']
const EVENTS = ['ADMIT', 'TRANSFER_IN', 'SURGERY', 'DELIVERY', 'DISCHARGE', 'DEATH', 'OUT', 'REFUSED']
const dlg = ref(false)
const editing = ref<Vital | null>(null)
const form = reactive<VitalForm>({})
const saving = ref(false)
function open(v?: Vital) {
  editing.value = v ?? null
  for (const k of Object.keys(form)) delete (form as Record<string, unknown>)[k]
  Object.assign(form, v ? { ...v } : { measureAt: slotNow(), tempSite: 'AXILLA' })
  dlg.value = true
}
async function save() {
  saving.value = true
  try {
    const f: VitalForm = { ...form, measureAt: dayjs(form.measureAt).format('YYYY-MM-DDTHH:mm:ss') }
    if (editing.value) await nursingApi.updateVital(editing.value.id, f)
    else await nursingApi.createVital(props.admissionId, f)
    ElMessage.success(t('common.saved'))
    dlg.value = false
    load()
  } finally { saving.value = false }
}
async function remove(v: Vital) {
  await ElMessageBox.confirm(t('nur.deleteVitalConfirm', { at: dayjs(v.measureAt).format('MM-DD HH:mm') }), t('common.delete'), { type: 'warning' })
  await nursingApi.deleteVital(v.id)
  ElMessage.success(t('common.deleted'))
  load()
}

async function print() {
  if (!svg.value || !data.value) return
  const el = svg.value.cloneNode(true) as SVGSVGElement
  el.setAttribute('style', 'width:100%;height:auto;display:block')
  const page = `<div class="page" style="width:210mm;height:297mm;padding:10mm 8mm;box-sizing:border-box">
<div style="text-align:center;font-size:18px;font-weight:700;margin-bottom:4mm">${t('nur.chartTitle')}</div>${el.outerHTML}</div>`
  await printHtml(buildDocument(page, { w: 210, h: 297 }, t('nur.chartTitle')))
}
defineExpose({ reload: load, open })
</script>

<template>
  <div v-loading="loading" class="vitals">
    <div class="toolbar">
      <el-button-group>
        <el-button size="small" icon="ArrowLeft" :disabled="weekNo <= 1" data-test="week-prev" @click="week(-1)" />
        <el-button size="small" @click="current">{{ t('nur.weekN', { n: weekNo }) }}</el-button>
        <el-button size="small" icon="ArrowRight" data-test="week-next" @click="week(1)" />
      </el-button-group>
      <span v-if="data" class="hint">{{ data.from }} ~ {{ data.to }}</span>
      <span class="grow" />
      <el-button v-if="editable" type="primary" size="small" icon="Plus" data-test="vital-add" @click="open()">{{ t('nur.addVital') }}</el-button>
      <el-button size="small" :type="showList ? 'primary' : 'default'" plain data-test="vital-list" @click="showList = !showList">{{ t('nur.measureList') }}</el-button>
      <el-button size="small" icon="Printer" data-test="vital-print" @click="print">{{ t('common.print') }}</el-button>
    </div>
    <el-table v-if="showList && data" :data="data.vitals" size="small" max-height="260" class="mlist" data-test="vital-table">
      <el-table-column :label="t('nur.measureAt')" width="120"><template #default="{ row }">{{ dayjs(row.measureAt).format('MM-DD HH:mm') }}</template></el-table-column>
      <el-table-column :label="t('nur.chart.tempAxis')" width="110">
        <template #default="{ row }">{{ row.temperature ?? '' }}<span v-if="row.temperature" class="hint"> {{ enumLabel('tempSite', row.tempSite) }}</span>
          <span v-if="row.tempRetest" class="retest"> → {{ row.tempRetest }}</span></template>
      </el-table-column>
      <el-table-column :label="t('nur.f.pulse')" prop="pulse" width="60" />
      <el-table-column :label="t('nur.f.respiration')" prop="respiration" width="60" />
      <el-table-column :label="t('nur.chart.bp')" width="80"><template #default="{ row }">{{ row.bpSys ? `${row.bpSys}/${row.bpDia}` : '' }}</template></el-table-column>
      <el-table-column label="SpO2" prop="spo2" width="60" />
      <el-table-column :label="t('nur.f.event')" width="90"><template #default="{ row }">{{ enumLabel('vitalEvent', row.event) }}</template></el-table-column>
      <el-table-column :label="t('nur.f.other')" min-width="160">
        <template #default="{ row }">
          <span class="hint">{{ [row.intakeMl != null ? `${t('nur.chart.intake')} ${row.intakeMl}` : '', row.outputMl != null ? `${t('nur.chart.output')} ${row.outputMl}` : '',
            row.stool ? `${t('nur.chart.stool')} ${row.stool}` : '', row.weight ? `${t('nur.chart.weight')} ${row.weight}` : '', row.remark ?? ''].filter(Boolean).join(' · ') }}</span>
        </template>
      </el-table-column>
      <el-table-column :label="t('nur.recorder')" prop="recorderName" width="80" />
      <el-table-column v-if="editable" width="100" align="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="open(row)">{{ t('common.edit') }}</el-button>
          <el-button link type="danger" size="small" @click="remove(row)">{{ t('common.delete') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <div class="chart-wrap">
      <VitalChart v-if="data" v-model:el="svg" :admission="data.admission" :from="data.from" :vitals="data.vitals" />
    </div>

    <el-dialog v-model="dlg" :title="editing ? t('nur.editVital') : t('nur.addVital')" width="640px" data-test="vital-dialog">
      <el-form label-width="96px" size="small" class="vform">
        <el-form-item :label="t('nur.measureAt')" required>
          <el-date-picker v-model="form.measureAt" type="datetime" format="YYYY-MM-DD HH:mm" value-format="YYYY-MM-DDTHH:mm:ss" :clearable="false" data-test="vf-at" />
        </el-form-item>
        <el-row :gutter="8">
          <el-col :span="12"><el-form-item :label="t('nur.f.temperature')">
            <el-input-number v-model="form.temperature" :min="34" :max="43" :step="0.1" :precision="1" controls-position="right" data-test="vf-temp" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('nur.f.tempSite')">
            <el-select v-model="form.tempSite"><el-option v-for="s in SITES" :key="s" :value="s" :label="enumLabel('tempSite', s)" /></el-select>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('nur.f.tempRetest')">
            <el-input-number v-model="form.tempRetest" :min="34" :max="43" :step="0.1" :precision="1" controls-position="right" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('nur.f.pulse')">
            <el-input-number v-model="form.pulse" :min="20" :max="250" controls-position="right" data-test="vf-pulse" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('nur.f.heartRate')">
            <el-input-number v-model="form.heartRate" :min="20" :max="250" controls-position="right" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('nur.f.respiration')">
            <el-input-number v-model="form.respiration" :min="5" :max="80" controls-position="right" data-test="vf-resp" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('nur.f.bp')">
            <div class="bp"><el-input-number v-model="form.bpSys" :min="30" :max="300" :controls="false" data-test="vf-bps" /> /
              <el-input-number v-model="form.bpDia" :min="20" :max="200" :controls="false" data-test="vf-bpd" /></div>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="SpO2 (%)">
            <el-input-number v-model="form.spo2" :min="50" :max="100" controls-position="right" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('nur.f.painScore')">
            <el-input-number v-model="form.painScore" :min="0" :max="10" controls-position="right" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('nur.f.stool')">
            <el-input v-model="form.stool" maxlength="10" :placeholder="t('nur.stoolPh')" />
          </el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('nur.f.intake')">
            <el-input-number v-model="form.intakeMl" :min="0" :max="20000" :controls="false" />
          </el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('nur.f.output')">
            <el-input-number v-model="form.outputMl" :min="0" :max="20000" :controls="false" />
          </el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('nur.f.urine')">
            <el-input-number v-model="form.urineMl" :min="0" :max="20000" :controls="false" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('nur.f.weight')">
            <el-input-number v-model="form.weight" :min="0.5" :max="300" :step="0.1" :precision="1" :controls="false" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('nur.f.height')">
            <el-input-number v-model="form.height" :min="20" :max="250" :step="0.5" :precision="1" :controls="false" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('nur.f.event')">
            <el-select v-model="form.event" clearable><el-option v-for="e in EVENTS" :key="e" :value="e" :label="enumLabel('vitalEvent', e)" /></el-select>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('common.remarks')"><el-input v-model="form.remark" maxlength="200" /></el-form-item></el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="dlg = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="saving" data-test="vf-save" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 8px; flex-wrap: wrap; }
.grow { flex: 1; }
.mlist { margin-bottom: 8px; }
.chart-wrap { border: 1px solid var(--el-border-color-lighter); padding: 6px; background: #fff; max-width: 1000px; }
.bp { display: flex; align-items: center; gap: 4px; }
.bp :deep(.el-input-number) { width: 70px; }
.vform :deep(.el-input-number) { width: 130px; }
.retest { color: var(--el-color-danger); }
</style>
