<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { execApi, ipdApi } from '@/api'
import type { Admission, Dept, IpExec, IpOrder, PatientExecs } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import { useScanner } from '@/agent/useScanner'
import ScanDialog from './ScanDialog.vue'
import { EXEC_TAG, SCAN_TYPES, TYPE_TAG, useExec } from './useExec'
import { loadFreqs, useOrders } from './useOrders'

/**
 * 医嘱执行（IPD-06 护士）：病区当天的执行记录（含昨天未执行的），按类型筛选。
 * 输液 / 注射扫腕带 + 瓶贴执行，扫码设备故障时填原因手工执行；口服、治疗、嘱托勾选确认；检验打印标本条码后确认采集。
 * 可标记未执行（患者拒绝等，不计费）、撤销执行（冲销费用），打印瓶贴、标本条码和执行单。
 */
const { t } = useI18n()
const { dictLabel, enumLabel, age } = useFormat()
const { ln } = useLocaleName()
const dict = useDictStore()
const auth = useAuthStore()
const { content, usage, groupMark, printLabels, printSheet } = useExec()
const { freqs, itemName } = useOrders()

const KEY = 'his.ipd.ward'
const TABS = ['ALL', 'IV', 'INJ', 'ORAL', 'TREAT', 'LAB', 'TEXT'] as const
type Tab = (typeof TABS)[number]
const TAB_TYPES: Record<Tab, string> = { ALL: '', IV: 'IV', INJ: 'INJ', ORAL: 'ORAL,DRUG', TREAT: 'TREAT', LAB: 'LAB', TEXT: 'TEXT' }

const wards = ref<Dept[]>([])
const wardId = ref('')
const date = ref(dayjs().format('YYYY-MM-DD'))
const status = ref<'PENDING' | 'DONE' | 'ALL'>('PENDING')
const tab = ref<Tab>('ALL')
const data = ref<PatientExecs[]>([])
const loading = ref(false)
const busy = ref('')
const picked = reactive<Record<string, IpExec[]>>({})
const scanOpen = ref(false)
const scanInitial = ref('')
const scanDlg = ref<InstanceType<typeof ScanDialog>>()

async function load() {
  if (!wardId.value) return
  loading.value = true
  try {
    data.value = await execApi.list({ wardId: wardId.value, date: date.value, types: TAB_TYPES[tab.value] || undefined, status: status.value })
    for (const k of Object.keys(picked)) delete picked[k]
  } finally { loading.value = false }
}
watch(wardId, (v) => { localStorage.setItem(KEY, v); load() })
watch([date, status, tab], load)

const selected = computed(() => Object.values(picked).flat())
const admissions = computed(() => new Map<string, Admission>(data.value.map((p) => [p.admission.id, p.admission])))
const total = computed(() => data.value.reduce((s, p) => s + p.execs.length, 0))
const pendingN = computed(() => data.value.reduce((s, p) => s + p.execs.filter((e) => e.status === 'PENDING').length, 0))
const overdue = (e: IpExec) => e.status === 'PENDING' && dayjs(e.planAt).isBefore(dayjs().subtract(30, 'minute'))
const canPick = (e: IpExec) => e.status !== 'CANCELLED'
/** 药品执行的领药状态（1C 第 5 步：未发药不能执行，临时立即医嘱除外）。 */
const DISPENSE_TAG: Record<string, 'danger' | 'warning' | 'success'> = { NONE: 'danger', REQUESTED: 'warning', DISPENSED: 'success' }
const selPending = computed(() => selected.value.filter((e) => e.status === 'PENDING'))
const selDone = computed(() => selected.value.filter((e) => e.status === 'DONE' || e.status === 'SKIPPED'))

async function prompt(msg: string, title: string) {
  const { value } = await ElMessageBox.prompt(msg, title, { inputValidator: (v) => !!v?.trim() || t('ipo.reasonRequired'), type: 'warning' })
  return value.trim()
}

/** 勾选执行；含输液 / 注射时须填写不能扫码的原因。 */
async function done(list = selPending.value) {
  if (!list.length) return
  let reason: string | undefined
  if (list.some((e) => SCAN_TYPES.includes(e.execType))) reason = await prompt(t('ipe.manualPrompt'), t('ipe.manualTitle'))
  busy.value = 'done'
  try {
    const r = await execApi.done(list.map((e) => e.id), reason)
    ElMessage.success(t('ipe.doneN', { n: r.length }))
    load()
  } finally { busy.value = '' }
}
async function skip() {
  if (!selPending.value.length) return
  const reason = await prompt(t('ipe.skipPrompt', { n: selPending.value.length }), t('ipe.skip'))
  busy.value = 'skip'
  try {
    const r = await execApi.skip(selPending.value.map((e) => e.id), reason)
    ElMessage.success(t('ipe.skippedN', { n: r.length }))
    load()
  } finally { busy.value = '' }
}
async function undo() {
  if (!selDone.value.length) return
  const reason = await prompt(t('ipe.undoPrompt', { n: selDone.value.length }), t('ipe.undo'))
  busy.value = 'undo'
  try {
    const r = await execApi.undo(selDone.value.map((e) => e.id), reason)
    ElMessage.success(t('ipe.undoneN', { n: r.length }))
    load()
  } finally { busy.value = '' }
}

/** 打印瓶贴 / 标本条码：勾选的；没勾选时打印当前列表里尚未打印的待执行输液、注射、检验。 */
async function labels() {
  const base = selected.value.length ? selected.value : data.value.flatMap((p) => p.execs).filter((e) => e.status === 'PENDING' && !e.labelPrinted)
  const list = base.filter((e) => e.barcode || e.execType === 'LAB')
  if (!list.length) { ElMessage.info(t('ipe.noLabels')); return }
  busy.value = 'labels'
  try {
    const r = await execApi.labels(list.map((e) => e.id))
    await printLabels(r, admissions.value)
    load()
  } finally { busy.value = '' }
}
async function sheet() {
  if (!total.value) return
  const ward = wards.value.find((w) => w.id === wardId.value)
  await printSheet(t('ipe.sheetTitle', { type: tab.value === 'ALL' ? '' : t(`ipe.tab.${tab.value}`) }).trim(), ward ? ln(ward) : '', date.value, data.value)
}

/** "必要时"医嘱临时执行：取患者有效的、频次没有默认执行时间的长期医嘱。 */
const prnOrders = reactive<Record<string, IpOrder[]>>({})
async function loadPrn(admissionId: string) {
  const list = await ipdApi.orders(admissionId, 'ACTIVE')
  const noTimes = new Set(freqs.value.filter((f) => !f.execTimes).map((f) => f.code))
  prnOrders[admissionId] = list.filter((o) => o.orderType === 'LONG' && ['VERIFIED', 'STOP_PENDING'].includes(o.status)
    && ['DRUG', 'TREAT', 'HERBAL', 'TEXT'].includes(o.category) && !!o.frequency && noTimes.has(o.frequency))
}
async function prn(o: IpOrder) {
  await ElMessageBox.confirm(t('ipe.prnConfirm', { name: itemName(o) }), t('ipe.prn'), { type: 'info' })
  await execApi.prn(o.id)
  ElMessage.success(t('ipe.prnCreated'))
  if (status.value === 'DONE') status.value = 'PENDING'
  else load()
}

function openScan(code = '') { scanInitial.value = code; scanOpen.value = true }
useScanner((code) => { if (scanOpen.value) scanDlg.value?.feed(code); else openScan(code) })

onMounted(async () => {
  dict.load(['GENDER', 'ROUTE', 'SPECIMEN'])
  loadFreqs()
  const all = await ipdApi.wards()
  const scope = auth.me?.scopeDeptIds ?? []
  wards.value = scope.length ? all.filter((w) => scope.includes(w.id!)) : all
  const saved = localStorage.getItem(KEY)
  wardId.value = wards.value.find((w) => w.id === saved)?.id ?? wards.value[0]?.id ?? ''
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="wardId" style="width: 150px" data-test="ward-select">
          <el-option v-for="w in wards" :key="w.id" :value="w.id!" :label="ln(w)" />
        </el-select>
        <el-date-picker v-model="date" type="date" value-format="YYYY-MM-DD" :clearable="false" style="width: 140px" data-test="exec-date" />
        <el-radio-group v-model="status" size="small" data-test="exec-status">
          <el-radio-button value="PENDING">{{ t('ipe.st.PENDING') }}</el-radio-button>
          <el-radio-button value="DONE">{{ t('ipe.st.DONE') }}</el-radio-button>
          <el-radio-button value="ALL">{{ t('ipe.st.ALL') }}</el-radio-button>
        </el-radio-group>
        <span class="hint">{{ t('ipe.summary', { total, pending: pendingN }) }}</span>
        <span class="grow" />
        <el-button type="primary" icon="Aim" data-test="scan-open" @click="openScan()">{{ t('ipe.scanExec') }}</el-button>
        <el-button icon="Printer" :loading="busy === 'labels'" data-test="print-labels" @click="labels">{{ t('ipe.printLabels') }}</el-button>
        <el-button icon="Document" :disabled="!total" data-test="print-sheet" @click="sheet">{{ t('ipe.printSheet') }}</el-button>
        <el-button icon="Refresh" @click="load" />
      </div>
      <div class="toolbar">
        <el-tabs v-model="tab" class="tabs" data-test="exec-tabs">
          <el-tab-pane v-for="k in TABS" :key="k" :name="k" :label="t(`ipe.tab.${k}`)" />
        </el-tabs>
        <span class="grow" />
        <el-button type="success" size="small" :disabled="!selPending.length" :loading="busy === 'done'" data-test="exec-done" @click="done()">
          {{ t('ipe.doneSelected', { n: selPending.length }) }}</el-button>
        <el-button size="small" :disabled="!selPending.length" :loading="busy === 'skip'" data-test="exec-skip" @click="skip">{{ t('ipe.skip') }}</el-button>
        <el-button type="warning" size="small" plain :disabled="!selDone.length" :loading="busy === 'undo'" data-test="exec-undo" @click="undo">{{ t('ipe.undo') }}</el-button>
      </div>
      <div v-loading="loading" class="list">
        <el-empty v-if="!data.length" :description="t('ipe.empty')" />
        <div v-for="p in data" :key="p.admission.id" class="pcard" :data-test="`exec-${p.admission.admissionNo}`">
          <div class="phead">
            <b class="bno">{{ p.admission.bedNo }}</b> <b>{{ p.admission.patientName }}</b>
            <span class="hint">{{ dictLabel('GENDER', p.admission.genderCode) }} {{ age(p.admission.age) }} · {{ p.admission.admissionNo }} · {{ p.admission.diagName }}</span>
            <el-tag v-if="p.admission.allergyStatus === 'HAS'" type="danger" effect="dark" size="small">{{ t('patient.allergy') }}</el-tag>
            <span class="grow" />
            <el-dropdown trigger="click" @visible-change="(v: boolean) => v && loadPrn(p.admission.id)" @command="prn">
              <el-button link type="primary" size="small" data-test="prn-open">{{ t('ipe.prn') }}</el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-for="o in prnOrders[p.admission.id] ?? []" :key="o.id" :command="o">{{ itemName(o) }}</el-dropdown-item>
                  <el-dropdown-item v-if="!(prnOrders[p.admission.id] ?? []).length" disabled>{{ t('ipe.noPrn') }}</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
          <el-table :data="p.execs" size="small" row-key="id" @selection-change="(r: IpExec[]) => (picked[p.admission.id] = r)">
            <el-table-column type="selection" width="36" :selectable="canPick" />
            <el-table-column :label="t('ipe.planAt')" width="96">
              <template #default="{ row }">
                <span :class="{ overdue: overdue(row) }">{{ dayjs(row.planAt).format(dayjs(row.planAt).isSame(date, 'day') ? 'HH:mm' : 'MM-DD HH:mm') }}</span>
              </template>
            </el-table-column>
            <el-table-column :label="t('ipe.type')" width="82">
              <template #default="{ row }"><el-tag :type="TYPE_TAG[row.execType as keyof typeof TYPE_TAG]" size="small">{{ enumLabel('execType', row.execType) }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('ipo.content')" min-width="280">
              <template #default="{ row, $index }">
                <span class="gm">{{ groupMark(p.execs, $index) }}</span>{{ content(row) }}
                <el-tag v-if="row.skinTest" type="danger" size="small" effect="plain">{{ t('clinic.skinTest') }}</el-tag>
                <div class="hint">{{ usage(row) }}</div>
              </template>
            </el-table-column>
            <el-table-column :label="t('ipe.barcode')" width="128">
              <template #default="{ row }">
                <span class="mono">{{ row.barcode }}</span>
                <el-icon v-if="row.labelPrinted" class="printed" :title="t('ipe.labelPrinted')"><Printer /></el-icon>
              </template>
            </el-table-column>
            <el-table-column :label="t('common.status')" min-width="200">
              <template #default="{ row }">
                <el-tag :type="EXEC_TAG[row.status as keyof typeof EXEC_TAG]" size="small">{{ enumLabel('execStatus', row.status) }}</el-tag>
                <span v-if="row.execName" class="hint"> {{ row.execName }} {{ dayjs(row.execAt).format('HH:mm') }}</span>
                <el-tag v-if="row.status === 'DONE' && row.scanned" size="small" type="success" effect="plain">{{ t('ipe.scanned') }}</el-tag>
                <el-tag v-if="row.status === 'PENDING' && ['DRUG', 'HERBAL'].includes(row.category)" size="small" effect="plain"
                  :type="DISPENSE_TAG[row.dispense ?? 'NONE']" data-test="exec-dispense">{{ enumLabel('execDispense', row.dispense ?? 'NONE') }}</el-tag>
                <div v-if="row.manualReason" class="hint">{{ t('ipe.manualReason') }}：{{ row.manualReason }}</div>
                <div v-if="row.skipReason" class="hint">{{ t('ipe.skipReason') }}：{{ row.skipReason }}</div>
                <div v-if="row.status === 'PENDING' && row.undoReason" class="hint">{{ t('ipe.undoReason') }}：{{ row.undoReason }}</div>
              </template>
            </el-table-column>
            <el-table-column width="110" align="right">
              <template #default="{ row }">
                <el-button v-if="row.status === 'PENDING' && !SCAN_TYPES.includes(row.execType)" link type="success" size="small" data-test="exec-one" @click="done([row])">
                  {{ row.execType === 'LAB' ? t('ipe.collect') : t('ipe.execute') }}</el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </div>
    </div>
    <ScanDialog ref="scanDlg" v-model="scanOpen" :initial="scanInitial" @executed="load" />
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 8px; flex-wrap: wrap; }
.tabs { flex: 1; min-width: 420px; }
.tabs :deep(.el-tabs__header) { margin: 0; }
.grow { flex: 1; }
.list { min-height: 120px; }
.pcard { border: 1px solid var(--el-border-color-lighter); border-radius: 8px; padding: 10px; margin-bottom: 12px; }
.phead { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 6px; }
.bno { color: var(--el-color-primary); font-size: 16px; }
.gm { color: var(--el-color-primary); font-weight: 700; margin-right: 2px; }
.mono { font-family: ui-monospace, Menlo, monospace; }
.overdue { color: var(--el-color-danger); font-weight: 600; }
.printed { color: var(--el-color-success); margin-left: 4px; vertical-align: middle; }
</style>
