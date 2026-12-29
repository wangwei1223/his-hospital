<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { assessApi } from '@/api'
import type { Admission, AssessScaleCode, Assessment, PatientAssess, ScaleState } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useDictStore } from '@/stores/dict'
import { printDocument, printDocuments } from '@/print'
import { useExec } from './useExec'
import AssessDialog from './AssessDialog.vue'
import { ADMISSION_DICTS, ALL_SCALES, MEASURE_DICTS, RISK_SCALES, riskTag, STATE_TAG, useAssess } from './useAssess'

/**
 * 患者护理评估：五个量表的当前状态（最近一次结果、下次评估时间、是否超时）+ 评估记录（可按量表筛选、显示作废）。
 * editable 时可新增、修改（本人 24 小时内）、作废；入院评估单未填时提供"入院评估"一次填写评估单和尚未评估的量表。可打印入院评估单与风险评估单。
 */
const props = defineProps<{ admission: Admission; editable?: boolean }>()
const emit = defineEmits<{ changed: [] }>()
const { t } = useI18n()
const { enumLabel } = useFormat()
const dict = useDictStore()
const as = useAssess()
const { patientScope } = useExec()

const data = ref<PatientAssess>()
const loading = ref(false)
const filter = ref<'' | AssessScaleCode>('')
const showVoided = ref(false)
const dlg = ref<InstanceType<typeof AssessDialog>>()

async function load() {
  loading.value = true
  try {
    await Promise.all([as.loadScales(), dict.load([...ADMISSION_DICTS, ...MEASURE_DICTS])])
    data.value = await assessApi.patient(props.admission.id, showVoided.value)
  } finally { loading.value = false }
}
watch([() => props.admission.id, showVoided], load, { immediate: true })

const states = computed(() => Object.fromEntries((data.value?.scales ?? []).map((s) => [s.scaleCode, s])) as Record<string, ScaleState>)
const items = computed(() => (data.value?.items ?? []).filter((x) => !filter.value || x.scaleCode === filter.value))
const canEdit = computed(() => props.editable && !!data.value?.active)
const admissionDoc = computed(() => data.value?.items.find((x) => x.scaleCode === 'ADMISSION' && x.status === 'NORMAL'))
/** 入院评估单未填时，一起填写的量表：从未评估过（或转入后需重评）的风险量表。 */
const pending = computed(() => RISK_SCALES.filter((c) => !states.value[c]?.lastId || states.value[c]?.reason === 'TRANSFER_IN'))

function assess(code: AssessScaleCode) {
  if (code === 'ADMISSION') {
    if (admissionDoc.value) dlg.value?.open({ mode: 'admission', admission: props.admission, edit: admissionDoc.value, readonly: !(canEdit.value && admissionDoc.value.editable) })
    else dlg.value?.open({ mode: 'initial', admission: props.admission, pending: pending.value })
  } else dlg.value?.open({ mode: 'scale', admission: props.admission, code })
}
function view(a: Assessment, edit = false) {
  dlg.value?.open({ mode: a.scaleCode === 'ADMISSION' ? 'admission' : 'scale', admission: props.admission, code: a.scaleCode, edit: a, readonly: !edit })
}
async function voidIt(a: Assessment) {
  const { value } = await ElMessageBox.prompt(t('nas.voidPrompt'), t('nas.void'), {
    inputValidator: (v) => !!v?.trim() || t('ipo.reasonRequired'), type: 'warning' })
  await assessApi.void(a.id, value.trim())
  ElMessage.success(t('nas.voided'))
  changed()
}
function changed() { load(); emit('changed') }

// ---------------------------------------------------------------- 打印
async function printAdmission() {
  const a = admissionDoc.value
  if (!a) return
  const e = (a.extra ?? {}) as Record<string, any>
  const v = (x: unknown) => (x == null || x === '' ? '' : String(x))
  const bp = e.bpSys ? `${e.bpSys}/${e.bpDia}` : ''
  const vitals = [e.temperature ? `T ${e.temperature}℃` : '', e.pulse ? `P ${e.pulse}` : '', e.respiration ? `R ${e.respiration}` : '', bp ? `BP ${bp}mmHg` : '',
    e.height ? t('nas.form.heightP', { v: e.height }) : '', e.weight ? t('nas.form.weightP', { v: e.weight }) : ''].filter(Boolean).join('  ')
  const latest = (c: AssessScaleCode) => {
    const s = states.value[c]
    return s?.lastId ? `${as.score(s.score)} ${t('nas.pointsUnit')} ${as.levelName(c, s.levelCode)}` : t('nas.notAssessed')
  }
  const allergy = [props.admission.allergyStatus === 'HAS' ? t('patient.allergy') : props.admission.allergyStatus === 'NONE' ? t('nas.form.allergyNone') : '', v(e.allergyNote)]
  const rows = [
    [t('nas.form.admitMode'), as.dictText('NUR_ADMIT_MODE', e.admitMode)],
    [t('nas.form.consciousness'), enumLabel('consciousness', e.consciousness)],
    [t('nas.form.vitals'), vitals],
    [t('nas.form.allergy'), allergy.filter(Boolean).join('；')],
    [t('nas.form.communication'), as.dictText('NUR_COMMUNICATION', e.communication)],
    [t('nas.form.appetite'), as.dictText('NUR_APPETITE', e.appetite)],
    [t('nas.form.sleep'), as.dictText('NUR_SLEEP', e.sleep)],
    [t('nas.form.urine'), as.dictText('NUR_URINE', e.urine)],
    [t('nas.form.stool'), as.dictText('NUR_STOOL', e.stool)],
    [t('nas.form.skin'), [as.dictText('NUR_SKIN', e.skin), v(e.skinNote)].filter(Boolean).join('；')],
    [t('nas.form.tubes'), as.dictText('NUR_TUBE', e.tubes) || t('nas.form.none')],
    [t('nas.form.mood'), as.dictText('NUR_MOOD', e.mood)],
    [t('nas.form.habits'), as.dictText('NUR_HABIT', e.habits) || t('nas.form.none')],
    ...RISK_SCALES.map((c) => [as.scaleName(c), latest(c)]),
    [t('nas.form.education'), as.dictText('NUR_EDU', e.education)],
    [t('nas.form.note'), v(e.note)],
  ].map(([label, value]) => ({ label, value }))
  await printDocument('NURSING_ASSESS', { ...patientScope(props.admission), sheet: { rows, assessAt: as.timeFull(a.assessAt), nurseName: a.nurseName ?? '' } },
    { bizId: props.admission.id })
}
async function printRisk() {
  const all = (await assessApi.patient(props.admission.id, false)).items
  const codes = filter.value && filter.value !== 'ADMISSION' ? [filter.value] : RISK_SCALES.filter((c) => all.some((x) => x.scaleCode === c))
  const docs = codes.map((c) => ({
    ...patientScope(props.admission),
    sheet: { title: as.fullName(c), rows: all.filter((x) => x.scaleCode === c).reverse().map((x) => ({
      assessAt: as.timeFull(x.assessAt), trigger: as.triggerLabel(x.trigger), detail: as.detail(x), score: as.score(x.score),
      level: as.levelName(c, x.levelCode), measures: as.measuresText(x), nextDue: as.timeFull(x.nextDueAt), nurseName: x.nurseName ?? '' })) },
  }))
  if (!docs.length) return ElMessage.info(t('nas.nothingToPrint'))
  await printDocuments('RISK_ASSESS', docs, { bizId: props.admission.id })
}
const hasRisk = computed(() => (data.value?.items ?? []).some((x) => x.scaleCode !== 'ADMISSION' && x.status === 'NORMAL'))
defineExpose({ reload: load })
</script>

<template>
  <div v-loading="loading" class="assess-panel">
    <div class="cards">
      <div v-for="c in ALL_SCALES" :key="c" class="scard" :class="states[c]?.state?.toLowerCase()" :data-test="`as-card-${c}`">
        <div class="sname">{{ as.scaleName(c) }}</div>
        <div class="sval">
          <template v-if="states[c]?.lastId">
            <template v-if="c === 'ADMISSION'"><el-tag type="success" size="small">{{ t('nas.filled') }}</el-tag></template>
            <template v-else>
              <b class="num">{{ as.score(states[c].score) }}</b>
              <el-tag :type="riskTag(states[c].risk)" size="small" effect="dark">{{ as.levelName(c, states[c].levelCode) }}</el-tag>
            </template>
          </template>
          <span v-else class="muted">{{ t('nas.notAssessed') }}</span>
        </div>
        <div class="sdue">
          <template v-if="states[c]?.dueAt">
            <el-tag :type="STATE_TAG[states[c].state]" size="small" :effect="states[c].state === 'OVERDUE' ? 'dark' : 'light'">{{ t(`nas.state.${states[c].state}`) }}</el-tag>
            <span class="muted">{{ t('nas.dueAt', { t: as.time(states[c].dueAt) }) }}</span>
          </template>
          <span v-else-if="states[c]?.lastAt" class="muted">{{ t('nas.lastAt', { t: as.time(states[c].lastAt) }) }}</span>
        </div>
        <el-button v-if="canEdit && (c !== 'ADMISSION' || !admissionDoc)" size="small" :type="states[c]?.state === 'OVERDUE' ? 'danger' : 'primary'" plain
                   :data-test="`as-new-${c}`" @click="assess(c)">{{ c === 'ADMISSION' ? t('nas.initial') : t('nas.newAssess') }}</el-button>
        <el-button v-else-if="c === 'ADMISSION' && admissionDoc" size="small" link type="primary" :data-test="`as-view-${c}`" @click="assess(c)">
          {{ canEdit && admissionDoc.editable ? t('nas.edit') : t('nas.view') }}</el-button>
      </div>
    </div>

    <div class="toolbar">
      <el-select v-model="filter" size="small" class="filter" :placeholder="t('nas.filterAll')" data-test="as-filter">
        <el-option value="" :label="t('nas.filterAll')" />
        <el-option v-for="c in ALL_SCALES" :key="c" :value="c" :label="as.scaleName(c)" />
      </el-select>
      <el-checkbox v-model="showVoided" data-test="as-show-voided">{{ t('nas.showVoided') }}</el-checkbox>
      <span class="grow" />
      <el-button size="small" icon="Printer" :disabled="!admissionDoc" data-test="as-print-adm" @click="printAdmission">{{ t('nas.printAdmission') }}</el-button>
      <el-button size="small" icon="Printer" :disabled="!hasRisk" data-test="as-print-risk" @click="printRisk">{{ t('nas.printRisk') }}</el-button>
    </div>
    <el-table :data="items" size="small" :row-class-name="({ row }: { row: Assessment }) => (row.status === 'VOIDED' ? 'voided' : '')" data-test="as-table">
      <el-table-column :label="t('nas.assessAt')" width="96"><template #default="{ row }">{{ as.time(row?.assessAt) }}</template></el-table-column>
      <el-table-column :label="t('nas.scaleCol')" width="110"><template #default="{ row }">{{ row?.scaleCode ? as.scaleName(row.scaleCode) : '' }}</template></el-table-column>
      <el-table-column :label="t('nas.triggerLabel')" width="96"><template #default="{ row }">{{ as.triggerLabel(row?.trigger) }}</template></el-table-column>
      <el-table-column :label="t('nas.result')" width="200">
        <template #default="{ row }">
          <template v-if="row?.levelCode"><b>{{ as.score(row.score) }}</b>
            <el-tag :type="riskTag(row.risk)" size="small" class="lv">{{ as.levelName(row.scaleCode, row.levelCode) }}</el-tag></template>
        </template>
      </el-table-column>
      <el-table-column :label="t('nas.measures')" min-width="200">
        <template #default="{ row }">
          <div v-if="row?.id" class="wrap">{{ as.measuresText(row) }}</div>
          <div v-if="row?.status === 'VOIDED'" class="void">{{ t('nas.voidedBy', { name: row.voidedName, reason: row.voidReason }) }}</div>
        </template>
      </el-table-column>
      <el-table-column :label="t('nas.nextDue')" width="96"><template #default="{ row }">{{ as.time(row?.nextDueAt) }}</template></el-table-column>
      <el-table-column :label="t('nas.nurse')" prop="nurseName" width="80" />
      <el-table-column width="130" align="right" fixed="right">
        <template #default="{ row }">
          <template v-if="row?.id">
            <el-button link type="primary" size="small" :data-test="`as-row-view-${row.scaleCode}`" @click="view(row)">{{ t('nas.view') }}</el-button>
            <template v-if="canEdit && row.status === 'NORMAL'">
              <el-button v-if="row.editable" link type="primary" size="small" :data-test="`as-row-edit-${row.scaleCode}`" @click="view(row, true)">{{ t('nas.edit') }}</el-button>
              <el-button link type="danger" size="small" :data-test="`as-row-void-${row.scaleCode}`" @click="voidIt(row)">{{ t('nas.void') }}</el-button>
            </template>
          </template>
        </template>
      </el-table-column>
    </el-table>
    <AssessDialog ref="dlg" @saved="changed" />
  </div>
</template>

<style scoped>
.cards { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 8px; margin-bottom: 10px; }
.scard { border: 1px solid var(--el-border-color-lighter); border-radius: 6px; padding: 8px 10px; display: flex; flex-direction: column; gap: 4px; align-items: flex-start; }
.scard.overdue { border-color: var(--el-color-danger-light-5); background: var(--el-color-danger-light-9); }
.scard.due { border-color: var(--el-color-warning-light-5); background: var(--el-color-warning-light-9); }
.sname { font-weight: 600; }
.sval { display: flex; align-items: center; gap: 6px; min-height: 24px; }
.num { font-size: 18px; }
.sdue { display: flex; align-items: center; gap: 4px; flex-wrap: wrap; min-height: 22px; font-size: 12px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 8px; }
.filter { width: 140px; }
.grow { flex: 1; }
.lv { margin-left: 6px; }
.wrap { white-space: normal; }
.void { color: var(--el-color-danger); font-size: 12px; white-space: normal; }
:deep(.voided) { color: var(--el-text-color-placeholder); text-decoration: line-through; }
</style>
