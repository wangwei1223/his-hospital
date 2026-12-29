<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { emrApi, ipdApi } from '@/api'
import type { Admission, Dept, EmrPendingRow, EmrTimeSummary, IpOrder, IpOrderLog, OrderCategory, RuleAlert } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import { useClinic } from '@/views/opd/clinic/useClinic'
import OrderEditor from './OrderEditor.vue'
import OrderTable from './OrderTable.vue'
import VitalsPanel from './VitalsPanel.vue'
import AssessPanel from './AssessPanel.vue'
import FeePanel from './FeePanel.vue'
import NursingRecords from './NursingRecords.vue'
import ReportDialog from '@/views/exam/ReportDialog.vue'
import { printDocument } from '@/print'
import { useExec } from './useExec'
import { conditionTag, money, useIpd } from './useIpd'
import { CATEGORIES, loadFreqs, useOrders } from './useOrders'

/**
 * 住院医生站（IPD-04）：在院患者列表（可只看自己主管的），长期 / 临时医嘱单，开立、修改、下达（合理用药检查与理由）、
 * 停止、作废、删除草稿、查看操作记录。药师审核与护士校对的结果在状态列显示，退回的医嘱修改后重新下达。
 */
const { t } = useI18n()
const { dictLabel, enumLabel, age, dateTime } = useFormat()
const { ln } = useLocaleName()
const { deptName, staffName, bedLabel } = useIpd()
const { alertText, ALERT_TAG } = useClinic()
const { itemName, logComment, content, usage, short, groupMark } = useOrders()
const dict = useDictStore()
const auth = useAuthStore()

// ---------------------------------------------------------------- 患者列表
const KEY = 'his.ipd.doctor'
const wards = ref<Dept[]>([])
const q = reactive({ wardId: localStorage.getItem(KEY) ?? '', mine: true, keyword: '' })
const patients = ref<Admission[]>([])
const current = ref<Admission>()
const listLoading = ref(false)

async function loadPatients() {
  listLoading.value = true
  try {
    const r = await ipdApi.admissions({ status: 'IN_WARD', wardId: q.wardId || undefined, mine: q.mine || undefined, keyword: q.keyword || undefined, size: 200 })
    patients.value = r.records.sort((a, b) => (a.bedNo ?? '~').localeCompare(b.bedNo ?? '~', undefined, { numeric: true }))
    if (current.value) current.value = patients.value.find((p) => p.id === current.value!.id) ?? current.value
  } finally { listLoading.value = false }
  loadLimits()
}
/** 书写时限（EMR-06）：每个患者超时未完成、即将到期的病历数 */
const limits = ref<Record<string, EmrTimeSummary>>({})
async function loadLimits() {
  if (!auth.has('emr:write') || !patients.value.length) { limits.value = {}; return }
  limits.value = await emrApi.timeSummary(patients.value.map((p) => p.id)).catch(() => ({}))
}
watch(() => [q.wardId, q.mine], () => { localStorage.setItem(KEY, q.wardId); loadPatients() })

function pick(a: Admission) { current.value = a; loadOrders() }

// ---------------------------------------------------------------- 病历文书（EMR-04）
const route = useRoute()
const router = useRouter()
const canEmr = computed(() => auth.has('emr:write'))
const openEmr = (a: Admission, docId?: string) =>
  router.push({ path: '/emr/editor', query: { patientId: a.patientId, admissionId: a.id, from: 'ipd', ...(docId ? { docId } : {}) } })
/** 待我审签：本科室住院医师提交的、须上级医师审签的文书 */
const pending = reactive({ show: false, rows: [] as EmrPendingRow[] })
async function loadPending() { if (canEmr.value) pending.rows = await emrApi.pendingSign().catch(() => []) }
function openPending(r: EmrPendingRow) {
  router.push({ path: '/emr/editor', query: { patientId: r.patientId, admissionId: r.doc.admissionId!, from: 'ipd', docId: r.doc.id } })
}

// ---------------------------------------------------------------- 医嘱
const view = ref<'ACTIVE' | 'ALL'>('ACTIVE')
const tab = ref<'LONG' | 'TEMP'>('LONG')
const orders = ref<IpOrder[]>([])
const loading = ref(false)
const selected = ref<IpOrder[]>([])
const editor = ref<InstanceType<typeof OrderEditor>>()

async function loadOrders() {
  if (!current.value) return
  loading.value = true
  try { orders.value = await ipdApi.orders(current.value.id, view.value) } finally { loading.value = false }
}
watch(view, loadOrders)
async function refreshAll() {
  await loadOrders()
  if (current.value) current.value = (await ipdApi.detail(current.value.id)).admission
}

const list = computed(() => orders.value.filter((o) => o.orderType === tab.value))
const count = (type: string) => orders.value.filter((o) => o.orderType === type && !['STOPPED', 'CANCELLED', 'COMPLETED'].includes(o.status)).length
const drafts = computed(() => orders.value.filter((o) => o.status === 'DRAFT'))
const toSubmit = computed(() => { const s = selected.value.filter((o) => o.status === 'DRAFT'); return s.length ? s : drafts.value })
const rejectedN = computed(() => orders.value.filter((o) => o.status === 'REJECTED').length)

function newOrder(c: OrderCategory = 'DRUG') { editor.value?.open(c) }
function onSaved(saved: IpOrder[], submit: boolean) {
  if (saved[0]) tab.value = saved[0].orderType
  if (submit) doSubmit(saved.map((o) => o.id))
  else loadOrders()
}

// ---------------------------------------------------------------- 下达（合理用药检查）
const busy = ref(false)
const alertDlg = reactive({ show: false, ids: [] as string[], alerts: [] as RuleAlert[], reasons: {} as Record<string, string>, confirmed: false })
const denied = computed(() => alertDlg.alerts.some((a) => a.level === 'DENY'))
const hasWarn = computed(() => alertDlg.alerts.some((a) => a.level === 'WARN'))
const canIssue = computed(() => !denied.value && (!hasWarn.value || alertDlg.confirmed)
  && alertDlg.alerts.every((a) => a.level !== 'BLOCK' || alertDlg.reasons[a.key]?.trim()))
const nameOf = (code: string) => { const o = orders.value.find((x) => x.itemCode === code); return o ? itemName(o) : undefined }

async function doSubmit(ids: string[]) {
  if (!ids.length) return ElMessage.warning(t('ipo.noDraft'))
  busy.value = true
  try {
    const r = await ipdApi.submitOrders(current.value!.id, ids)
    if (r.ok) return submitted(r.orders.length)
    Object.assign(alertDlg, { show: true, ids, alerts: r.alerts, reasons: {}, confirmed: false })
  } finally { busy.value = false; loadOrders() }
}
async function confirmIssue() {
  busy.value = true
  try {
    const reasons = Object.fromEntries(Object.entries(alertDlg.reasons).map(([k, v]) => [k, v.trim()]).filter(([, v]) => v))
    const r = await ipdApi.submitOrders(current.value!.id, alertDlg.ids, reasons, alertDlg.confirmed)
    if (r.ok) { alertDlg.show = false; submitted(r.orders.length) } else alertDlg.alerts = r.alerts
  } finally { busy.value = false; loadOrders() }
}
const submitted = (n: number) => ElMessage.success(t('ipo.submittedN', { n }))

// ---------------------------------------------------------------- 停止 / 作废 / 删除 / 修改
const stopDlg = reactive({ show: false, order: undefined as IpOrder | undefined, stopAt: null as string | null, reason: '' })
function openStop(o: IpOrder) { Object.assign(stopDlg, { show: true, order: o, stopAt: null, reason: '' }) }
async function doStop() {
  busy.value = true
  try {
    const r = await ipdApi.stopOrder(stopDlg.order!.id, { stopAt: stopDlg.stopAt, reason: stopDlg.reason || null })
    stopDlg.show = false
    ElMessage.success(t('ipo.stoppedN', { n: r.length }))
    loadOrders()
  } finally { busy.value = false }
}
async function doCancel(o: IpOrder) {
  const { value } = await ElMessageBox.prompt(t('ipo.cancelPrompt', { name: itemName(o) }), t('ipo.cancel'), {
    inputValidator: (v) => !!v?.trim() || t('ipo.reasonRequired'), confirmButtonText: t('ipo.cancel'), type: 'warning' })
  await ipdApi.cancelOrder(o.id, value.trim())
  ElMessage.success(t('common.operationDone'))
  loadOrders()
}
async function doDelete(o: IpOrder) {
  await ElMessageBox.confirm(t('ipo.deleteConfirm', { name: itemName(o) }), t('common.confirmTitle'), { type: 'warning' })
  await ipdApi.deleteOrder(o.id)
  ElMessage.success(t('common.operationDone'))
  loadOrders()
}
const editable = (o: IpOrder) => o.status === 'DRAFT' || o.status === 'REJECTED'
const cancellable = (o: IpOrder) => ['SUBMITTED', 'REJECTED'].includes(o.status) || (o.status === 'DRAFT' && !!o.submittedAt)
  || (o.status === 'VERIFIED' && o.orderType === 'TEMP')

// ---------------------------------------------------------------- 操作记录
const logDlg = reactive({ show: false, order: undefined as IpOrder | undefined, rows: [] as IpOrderLog[] })
async function openLogs(o: IpOrder) {
  Object.assign(logDlg, { show: true, order: o, rows: [] })
  logDlg.rows = await ipdApi.orderLogs(o.id)
}

// ---------------------------------------------------------------- 体温单 / 护理记录（只读）、医嘱单打印、检查检验报告
const careDlg = reactive({ show: false, tab: 'vitals' as 'vitals' | 'records' | 'assess' })
const feeDlg = ref(false)
const reportDlg = ref<InstanceType<typeof ReportDialog>>()
const { patientScope } = useExec()
function openReport(o: IpOrder) { if (o.examOrderId && current.value) reportDlg.value?.open(o.examOrderId, undefined, current.value.id) }

/** 长期 / 临时医嘱单：已校对生效的医嘱（不含草稿、待校对、退回、作废），按开始时间。 */
async function printSheet(type: 'LONG' | 'TEMP') {
  if (!current.value) return
  const all = (await ipdApi.orders(current.value.id, 'ALL')).filter((o) => o.orderType === type && !!o.verifiedAt && o.status !== 'CANCELLED')
  const rows = all.map((o, i) => {
    const line = `${groupMark(all, i)}${content(o)} ${usage(o)}`.trim()
    return type === 'LONG'
      ? { startAt: short(o.startAt), content: line, doctorName: o.doctorName, nurseName: o.verifiedName ?? '', stopAt: o.status === 'STOPPED' ? short(o.stopAt) : '',
          stopDoctor: o.status === 'STOPPED' ? o.stopName ?? '' : '', stopNurse: o.status === 'STOPPED' ? o.stopVerifiedName ?? '' : '' }
      : { startAt: short(o.startAt), content: line, doctorName: o.doctorName, execTime: short(o.lastExecAt), execName: o.lastExecName ?? '', nurseName: o.verifiedName ?? '' }
  })
  await printDocument(type === 'LONG' ? 'LONG_ORDER_SHEET' : 'TEMP_ORDER_SHEET', { ...patientScope(current.value), sheet: { rows } }, { bizId: current.value.id })
}

onMounted(async () => {
  dict.load(['GENDER', 'ROUTE', 'DIET', 'ILL_STATE', 'DECOCT_METHOD'])
  loadFreqs()
  const all = await ipdApi.wards()
  const scope = auth.me?.scopeDeptIds ?? []
  wards.value = scope.length ? all.filter((w) => scope.includes(w.id!)) : all
  if (q.wardId && !wards.value.some((w) => w.id === q.wardId)) q.wardId = ''
  await loadPatients()
  loadPending()
  // 从病历书写返回：回到原来的患者
  const back = typeof route.query.admissionId === 'string' ? route.query.admissionId : undefined
  if (back) {
    const a = patients.value.find((p) => p.id === back) ?? (await ipdApi.detail(back).then((d) => d.admission).catch(() => undefined))
    if (a) pick(a)
  }
})
</script>

<template>
  <div class="page doc">
    <div class="card side">
      <div class="filters">
        <el-select v-model="q.wardId" clearable :placeholder="t('ipo.allWards')" size="small" style="width: 100%" data-test="ward-select">
          <el-option v-for="w in wards" :key="w.id" :value="w.id!" :label="ln(w)" />
        </el-select>
        <el-input v-model="q.keyword" size="small" clearable :placeholder="t('ipo.patientSearch')" @keyup.enter="loadPatients" @clear="loadPatients" />
        <div class="row">
          <el-switch v-model="q.mine" size="small" :active-text="t('ipo.mine')" data-test="mine" />
          <span class="grow" />
          <span class="hint">{{ t('common.total', { n: patients.length }) }}</span>
        </div>
        <el-button v-if="pending.rows.length" size="small" type="warning" plain data-test="pending-sign" @click="pending.show = true">
          {{ t('emr.pendingSignN', { n: pending.rows.length }) }}
        </el-button>
      </div>
      <div v-loading="listLoading" class="plist" data-test="patient-list">
        <el-empty v-if="!patients.length" :description="t('ipo.noPatients')" :image-size="60" />
        <div v-for="p in patients" :key="p.id" class="pitem" :class="{ on: current?.id === p.id }" :data-test="`patient-${p.admissionNo}`" @click="pick(p)">
          <div class="pl1"><b class="bno">{{ p.bedNo }}</b> <b>{{ p.patientName }}</b>
            <span class="hint">{{ dictLabel('GENDER', p.genderCode) }} {{ age(p.age) }}</span>
            <el-tag v-if="p.allergyStatus === 'HAS'" type="danger" effect="dark" size="small">{{ t('patient.allergy') }}</el-tag>
            <el-tag v-if="p.illState" size="small" effect="dark" :type="p.illState === 'CRITICAL' ? 'danger' : 'warning'">{{ dictLabel('ILL_STATE', p.illState) }}</el-tag></div>
          <div v-if="limits[p.id]?.overdue || limits[p.id]?.soon" class="limits" :data-test="`limits-${p.admissionNo}`">
            <el-tag v-if="limits[p.id]?.overdue" size="small" type="danger" effect="plain">{{ t('emr.tl.overdueN', { n: limits[p.id]?.overdue }) }}</el-tag>
            <el-tag v-if="limits[p.id]?.soon" size="small" type="warning" effect="plain">{{ t('emr.tl.soonN', { n: limits[p.id]?.soon }) }}</el-tag>
          </div>
          <div class="hint ellipsis">{{ p.diagName }}</div>
          <div class="hint">{{ t('ipd.dayN', { n: p.days }) }}<template v-if="p.nursingLevelName"> · {{ ln({ name: p.nursingLevelName, nameEn: p.nursingLevelNameEn ?? undefined }) }}</template></div>
        </div>
      </div>
    </div>

    <div class="card main">
      <el-empty v-if="!current" :description="t('ipo.choosePatient')" />
      <template v-else>
        <div class="phead" data-test="patient-head">
          <b class="pname">{{ current.patientName }}</b>
          <span>{{ dictLabel('GENDER', current.genderCode) }} {{ age(current.age) }}</span>
          <el-tag v-if="current.allergyStatus === 'HAS'" type="danger" effect="dark" size="small">{{ t('patient.allergy') }}</el-tag>
          <el-tag size="small" :type="conditionTag(current.admitCondition)">{{ enumLabel('admitCondition', current.admitCondition) }}</el-tag>
          <span class="hint">{{ current.admissionNo }} · {{ bedLabel(current) }} · {{ deptName(current) }} · {{ t('ipd.dayN', { n: current.days }) }}
            · {{ t('ipd.doctor') }} {{ staffName(current.doctorName, current.doctorNameEn) }}</span>
          <span class="grow" />
          <span class="hint">{{ t('ipd.balance') }} <b :class="{ red: current.lowBalance }">{{ money(current.balance) }}</b></span>
        </div>
        <div class="phead2">
          <span class="hint">{{ t('ipd.diagnosis') }}</span> {{ current.diagName }}
          <span class="hint">{{ t('ipo.nursingLevel') }}</span>
          <b data-test="nursing-level">{{ current.nursingLevelName ? ln({ name: current.nursingLevelName, nameEn: current.nursingLevelNameEn ?? undefined }) : '—' }}</b>
          <span class="hint">{{ t('ipo.diet') }}</span> <b data-test="diet">{{ current.diet ? dictLabel('DIET', current.diet) : '—' }}</b>
          <span class="hint">{{ t('ipo.illState') }}</span>
          <el-tag v-if="current.illState" size="small" effect="dark" :type="current.illState === 'CRITICAL' ? 'danger' : 'warning'" data-test="ill-state">{{ dictLabel('ILL_STATE', current.illState) }}</el-tag>
          <b v-else data-test="ill-state">{{ t('emr.stable') }}</b>
          <span class="hint">{{ t('ipd.admittedAt') }}</span> {{ dateTime(current.wardInAt ?? current.admittedAt).slice(0, 16) }}
        </div>

        <div class="toolbar">
          <el-dropdown split-button type="primary" size="small" data-test="new-order" @click="newOrder()" @command="newOrder">
            {{ t('ipo.newOrder') }}
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item v-for="c in CATEGORIES" :key="c" :command="c">{{ enumLabel('orderCategory', c) }}</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-button size="small" type="success" :disabled="!toSubmit.length" :loading="busy" data-test="submit-orders" @click="doSubmit(toSubmit.map((o) => o.id))">
            {{ t('ipo.submitN', { n: toSubmit.length }) }}
          </el-button>
          <el-alert v-if="rejectedN" type="error" :closable="false" show-icon :title="t('ipo.rejectedHint', { n: rejectedN })" class="inline-alert" />
          <span class="grow" />
          <el-radio-group v-model="view" size="small">
            <el-radio-button value="ACTIVE">{{ t('ipo.viewActive') }}</el-radio-button>
            <el-radio-button value="ALL">{{ t('ipo.viewAll') }}</el-radio-button>
          </el-radio-group>
          <el-button v-if="canEmr" size="small" icon="Document" data-test="open-emr" @click="openEmr(current)">{{ t('emr.ipdDocs') }}</el-button>
          <el-button v-if="canEmr" size="small" icon="Tickets" data-test="open-front-page" @click="router.push(`/emr/front-page/${current.id}`)">{{ t('fp.open') }}</el-button>
          <el-button size="small" icon="DataLine" data-test="open-vitals" @click="careDlg.show = true">{{ t('nur.chartTitle') }}</el-button>
          <el-button v-if="auth.has('ipd:fees')" size="small" icon="Money" data-test="open-fees" @click="feeDlg = true">{{ t('ipc.feesBtn') }}</el-button>
          <el-dropdown size="small" trigger="click" data-test="print-sheet" @command="printSheet">
            <el-button size="small" icon="Printer">{{ t('ipo.printSheet') }}</el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="LONG" data-test="print-long">{{ t('ipo.longSheet') }}</el-dropdown-item>
                <el-dropdown-item command="TEMP" data-test="print-temp">{{ t('ipo.tempSheet') }}</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-button size="small" icon="Refresh" @click="refreshAll" />
        </div>

        <el-tabs v-model="tab">
          <el-tab-pane :label="t('ipo.longTab', { n: count('LONG') })" name="LONG" />
          <el-tab-pane :label="t('ipo.tempTab', { n: count('TEMP') })" name="TEMP" />
        </el-tabs>
        <div v-loading="loading">
          <OrderTable :orders="list" :selectable="(o) => o.status === 'DRAFT'" :show-stop="tab === 'LONG'" show-exec @selection="(r) => (selected = r)" @report="openReport">
            <template #actions="{ row }">
              <el-button v-if="editable(row)" link size="small" type="primary" data-test="edit" @click="editor?.open(row.category, row)">{{ t('common.edit') }}</el-button>
              <el-button v-if="row.status === 'DRAFT' && !row.submittedAt" link size="small" type="danger" @click="doDelete(row)">{{ t('common.delete') }}</el-button>
              <el-button v-if="row.status === 'VERIFIED' && row.orderType === 'LONG'" link size="small" type="warning" data-test="stop" @click="openStop(row)">{{ t('ipo.stop') }}</el-button>
              <el-button v-if="cancellable(row)" link size="small" type="danger" data-test="cancel" @click="doCancel(row)">{{ t('ipo.cancel') }}</el-button>
              <el-button link size="small" @click="openLogs(row)">{{ t('ipo.logs') }}</el-button>
            </template>
          </OrderTable>
        </div>
      </template>
    </div>

    <OrderEditor v-if="current" ref="editor" :admission="current" @saved="onSaved" />

    <!-- 下达前的规则确认 -->
    <el-dialog v-model="alertDlg.show" :title="t('clinic.alertTitle')" width="640px" append-to-body data-test="alert-dlg">
      <p class="hint">{{ t('ipo.alertHint') }}</p>
      <div v-for="a in alertDlg.alerts" :key="a.key" class="alert-row">
        <div class="alert">
          <el-tag :type="ALERT_TAG[a.level]" size="small" effect="dark">{{ enumLabel('alertLevel', a.level) }}</el-tag>
          <span>{{ alertText(a, nameOf) }}</span>
        </div>
        <el-input v-if="a.level === 'BLOCK'" v-model="alertDlg.reasons[a.key]" size="small" maxlength="200" :placeholder="t('clinic.reasonPh')" data-test="reason" />
      </div>
      <el-alert v-if="denied" type="error" :closable="false" :title="t('ipo.denyHint')" show-icon />
      <el-checkbox v-else-if="hasWarn" v-model="alertDlg.confirmed" data-test="confirm-warn">{{ t('ipo.confirmWarnings') }}</el-checkbox>
      <template #footer>
        <el-button @click="alertDlg.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :disabled="!canIssue" :loading="busy" data-test="issue" @click="confirmIssue">{{ t('ipo.submit') }}</el-button>
      </template>
    </el-dialog>

    <!-- 停止 -->
    <el-dialog v-model="stopDlg.show" :title="t('ipo.stopTitle')" width="480px" data-test="stop-dlg">
      <p v-if="stopDlg.order"><b>{{ itemName(stopDlg.order) }}</b><span v-if="stopDlg.order.groupId" class="hint"> {{ t('ipo.groupTogether') }}</span></p>
      <el-form label-width="90px">
        <el-form-item :label="t('ipo.stopAt')">
          <el-date-picker v-model="stopDlg.stopAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" format="YYYY-MM-DD HH:mm" :placeholder="t('ipo.stopNow')" />
        </el-form-item>
        <el-form-item :label="t('common.reason')"><el-input v-model="stopDlg.reason" maxlength="200" data-test="stop-reason" /></el-form-item>
      </el-form>
      <p class="hint">{{ t('ipo.stopHint') }}</p>
      <template #footer>
        <el-button @click="stopDlg.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="warning" :loading="busy" data-test="stop-ok" @click="doStop">{{ t('ipo.stop') }}</el-button>
      </template>
    </el-dialog>

    <!-- 操作记录 -->
    <el-dialog v-model="logDlg.show" :title="t('ipo.logsTitle', { name: logDlg.order ? itemName(logDlg.order) : '' })" width="640px" data-test="log-dlg">
      <el-table :data="logDlg.rows" size="small" border>
        <el-table-column :label="t('ipo.logAt')" width="140"><template #default="{ row }">{{ dateTime(row.at).slice(0, 16) }}</template></el-table-column>
        <el-table-column :label="t('ipo.logAction')" width="150"><template #default="{ row }">{{ enumLabel('ipoLog', row.action) }}</template></el-table-column>
        <el-table-column :label="t('ipo.operator')" width="80" prop="operatorName" />
        <el-table-column :label="t('ipo.logComment')"><template #default="{ row }">{{ logComment(row) }}</template></el-table-column>
      </el-table>
    </el-dialog>

    <!-- 体温单、护理记录（医生只读） -->
    <el-dialog v-model="careDlg.show" :title="current ? `${current.bedNo ?? ''} ${current.patientName}` : ''" width="1080px" top="4vh" data-test="care-dlg">
      <el-tabs v-if="current" v-model="careDlg.tab">
        <el-tab-pane name="vitals" :label="t('nur.chartTitle')"><VitalsPanel v-if="careDlg.show && careDlg.tab === 'vitals'" :admission-id="current.id" /></el-tab-pane>
        <el-tab-pane name="records" :label="t('nur.recordTitle')"><NursingRecords v-if="careDlg.show && careDlg.tab === 'records'" :admission="current" /></el-tab-pane>
        <el-tab-pane name="assess" :label="t('nas.title')"><AssessPanel v-if="careDlg.show && careDlg.tab === 'assess'" :admission="current" /></el-tab-pane>
      </el-tabs>
    </el-dialog>
    <!-- 费用（医生只读） -->
    <el-dialog v-model="feeDlg" :title="current ? `${current.bedNo ?? ''} ${current.patientName} · ${t('ipc.feesBtn')}` : ''" width="1080px" top="4vh" data-test="fee-dlg">
      <FeePanel v-if="feeDlg && current" :admission-id="current.id" />
    </el-dialog>
    <ReportDialog ref="reportDlg" />
    <el-dialog v-model="pending.show" :title="t('emr.pendingSign')" width="720px" data-test="pending-dialog">
      <el-table :data="pending.rows" size="small" max-height="420" @row-click="openPending">
        <el-table-column :label="t('ipd.bed')" width="110"><template #default="{ row }">{{ ln({ name: row.wardName ?? '', nameEn: row.wardNameEn ?? undefined }) }} {{ row.bedNo }}</template></el-table-column>
        <el-table-column prop="patientName" :label="t('patient.name')" width="90" />
        <el-table-column :label="t('emr.docTypeLabel')" min-width="140"><template #default="{ row }">{{ row.doc.title }}</template></el-table-column>
        <el-table-column :label="t('emr.author')" width="90"><template #default="{ row }">{{ row.doc.authorName }}</template></el-table-column>
        <el-table-column :label="t('emr.submittedAt')" width="140"><template #default="{ row }">{{ dateTime(row.doc.submittedAt).slice(0, 16) }}</template></el-table-column>
      </el-table>
      <p class="hint">{{ t('emr.pendingSignHint') }}</p>
    </el-dialog>
  </div>
</template>

<style scoped>
.doc { display: flex; gap: 12px; align-items: flex-start; }
.side { width: 260px; flex-shrink: 0; display: flex; flex-direction: column; max-height: calc(100vh - 120px); }
.main { flex: 1; min-width: 0; }
.filters { display: flex; flex-direction: column; gap: 8px; margin-bottom: 8px; }
.row { display: flex; gap: 8px; align-items: center; }
.plist { overflow: auto; flex: 1; min-height: 100px; }
.pitem { padding: 8px; border-radius: 6px; border: 1px solid var(--el-border-color-lighter); margin-bottom: 6px; cursor: pointer; }
.pitem:hover { background: var(--el-fill-color-light); }
.pitem.on { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.limits { display: flex; gap: 4px; margin-top: 2px; }
.pl1 { display: flex; gap: 6px; align-items: center; flex-wrap: wrap; }
.bno { color: var(--el-color-primary); }
.ellipsis { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.phead { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
.phead2 { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin: 6px 0 10px; font-size: 13px; }
.phead2 .hint { margin-left: 8px; }
.pname { font-size: 18px; }
.grow { flex: 1; }
.red { color: var(--el-color-danger); }
.toolbar { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
.inline-alert { width: auto; padding: 2px 10px; }
.alert { display: flex; gap: 8px; align-items: center; font-size: 13px; margin: 3px 0; }
.alert-row { margin-bottom: 8px; }
</style>
