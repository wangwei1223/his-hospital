<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { pharmacyApi, storeApi } from '@/api'
import type { PharmDrugOption, PharmLot, ReqForm, RetForm, StoreReq, StoreReqDetail, StoreVO, StoreXDetail, StoreXDoc } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { num } from '@/views/opd/clinic/useClinic'
import XDocLines from '@/views/store/XDocLines.vue'
import { printXDoc } from '@/views/store/printXDoc'
import { EXPIRY_TAG, REQ_TAG, XDOC_TAG, batchText, money, unitOfLine } from '@/views/store/useStore'
import { usePharmacies } from './usePharmacy'

/** 药房：向药库请领、收货（或拒收）、退库。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('pharmacy:req:edit'))
const canStock = computed(() => auth.has('pharmacy:stock'))
const { list: pharmacies, current, load: loadPharmacies } = usePharmacies()
const stores = ref<StoreVO[]>([])

const tab = ref<'req' | 'recv' | 'ret'>('req')
const todo = ref<Record<string, number | string>>({})
const q = reactive({ status: '', keyword: '', range: [] as string[], page: 1, size: 20 })
const reqRows = ref<StoreReq[]>([])
const docRows = ref<StoreXDoc[]>([])
const total = ref(0)
const loading = ref(false)
const STATUSES = { req: ['DRAFT', 'SUBMITTED', 'PARTIAL', 'DONE', 'CLOSED', 'CANCELLED'], recv: ['REVIEWED', 'RECEIVED', 'REFUSED'],
  ret: ['DRAFT', 'SUBMITTED', 'RECEIVED', 'REFUSED', 'CANCELLED'] }

async function load() {
  if (!current.value) return
  loading.value = true
  try {
    const p = { pharmacyId: current.value, status: q.status || undefined, keyword: q.keyword.trim() || undefined, from: q.range[0], to: q.range[1],
      page: q.page, size: q.size }
    const [r, td] = await Promise.all([
      tab.value === 'req' ? storeApi.pharmReqs(p) : storeApi.pharmDocs({ ...p, docType: tab.value === 'recv' ? 'OUT' : 'RET' }),
      storeApi.pharmTodo(current.value),
    ])
    if (tab.value === 'req') reqRows.value = r.records as StoreReq[]
    else docRows.value = r.records as StoreXDoc[]
    total.value = r.total
    todo.value = td
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }
watch(current, search)
watch(tab, () => { q.status = ''; search() })
const toReceive = computed(() => Number(todo.value.outToReceive ?? 0) || undefined)
/** 退库单提交后等待药库接收，不走审核。 */
const stLabel = (d: { docType?: string; status: string }) => (d.docType === 'RET' && d.status === 'SUBMITTED' ? t('store.awaitReceipt') : enumLabel('storeDocStatus', d.status))
const hasPack = (i?: { packUnit?: string | null; packQty?: number | string | null; unit?: string | null }) =>
  !!i?.packUnit && Number(i.packQty ?? 1) > 1 && i.packUnit !== i.unit
const reasonPrompt = async (key: string) => (await ElMessageBox.prompt(t(key), t('common.confirmTitle'), {
  inputValidator: (v) => !!v?.trim() || t('common.required', { field: t('common.reason') }), inputPlaceholder: t('common.reason') })).value.trim()

// ---------------------------------------------------------------- 请领单
interface ReqEdLine { key: number; drugCode: string; drug?: PharmDrugOption; options: PharmDrugOption[]; unitType: 'PACK' | 'BASE'; qty: number | null; remark: string }
let seq = 0
const blankReq = (): ReqEdLine => ({ key: ++seq, drugCode: '', options: [], unitType: 'PACK', qty: null, remark: '' })
const rq = reactive({ show: false, busy: false, d: undefined as StoreReqDetail | undefined, storeId: '', remark: '', lines: [] as ReqEdLine[] })
const reqEditable = computed(() => canEdit.value && (!rq.d || rq.d.req.status === 'DRAFT'))

async function searchDrug(l: ReqEdLine, kw: string) { if (kw?.trim()) l.options = await pharmacyApi.drugs(kw.trim()) }
function pickDrug(l: ReqEdLine, code: string) {
  if (rq.lines.some((x) => x !== l && x.drugCode === code)) { ElMessage.warning(t('store.duplicateDrug')); return }
  l.drug = l.options.find((o) => o.code === code)
  l.drugCode = code
  l.unitType = hasPack(l.drug) ? 'PACK' : 'BASE'
  if (rq.lines[rq.lines.length - 1]?.drugCode) rq.lines.push(blankReq())
}
async function newReq() {
  if (!stores.value.length) stores.value = await storeApi.pharmStores()
  Object.assign(rq, { show: true, d: undefined, storeId: stores.value[0]?.id ?? '', remark: '', lines: [blankReq()] })
}
async function openReq(id: string) { applyReq(await storeApi.req(id)); rq.show = true }
function applyReq(d: StoreReqDetail) {
  rq.d = d
  rq.storeId = d.req.storeId
  rq.remark = d.req.remark ?? ''
  rq.lines = d.lines.map((l) => {
    const drug: PharmDrugOption = { code: l.drugCode, name: l.drugName, spec: l.spec, unit: l.unit, packUnit: l.packUnit, packQty: l.packQty == null ? null : Number(l.packQty) }
    return { key: ++seq, drugCode: l.drugCode, drug, options: [drug], unitType: l.unitType, qty: Number(l.qty), remark: l.remark ?? '' }
  })
  if (reqEditable.value) rq.lines.push(blankReq())
}
/** 按库存下限补货：低于下限的药品补到下限的 2 倍（按包装取整）。 */
async function fillLow() {
  const r = await pharmacyApi.stock({ pharmacyId: current.value, low: true, page: 1, size: 200 })
  let added = 0
  for (const s of r.records) {
    if (s.lowLimit == null || rq.lines.some((l) => l.drugCode === s.drugCode)) continue
    const need = Number(s.lowLimit) * 2 - Number(s.available)
    if (need <= 0) continue
    const drug: PharmDrugOption = { code: s.drugCode, name: s.drugName, spec: s.spec, unit: s.unit, packUnit: s.packUnit, packQty: s.packQty }
    const pack = hasPack(drug)
    rq.lines.splice(rq.lines.length - 1, 0, { key: ++seq, drugCode: s.drugCode, drug, options: [drug], unitType: pack ? 'PACK' : 'BASE',
      qty: pack ? Math.ceil(need / Number(drug.packQty)) : Math.ceil(need), remark: '' })
    added++
  }
  ElMessage[added ? 'success' : 'info'](t('store.fillLowDone', { n: added }))
}
function reqForm(): ReqForm | undefined {
  if (!rq.storeId) { ElMessage.warning(t('store.pickStore')); return }
  const lines = rq.lines.filter((l) => l.drugCode)
  if (!lines.length) { ElMessage.warning(t('store.linesEmpty')); return }
  for (const l of lines) if (!l.qty) { ElMessage.warning(t('store.lineIncomplete', { name: l.drug?.name ?? l.drugCode })); return }
  return { pharmacyId: current.value, storeId: rq.storeId, remark: rq.remark.trim() || null,
    lines: lines.map((l) => ({ drugCode: l.drugCode, unitType: l.unitType, qty: l.qty!, remark: l.remark || null })) }
}
async function saveReq(thenSubmit = false) {
  const f = reqForm()
  if (!f) return
  rq.busy = true
  try {
    let r = rq.d ? await storeApi.updateReq(rq.d.req.id, f) : await storeApi.createReq(f)
    applyReq(await storeApi.req(r.id))
    if (thenSubmit) {
      r = await storeApi.reqAct(r.id, 'submit')
      ElMessage.success(t('store.reqSubmitted', { no: r.reqNo }))
      applyReq(await storeApi.req(r.id))
    } else ElMessage.success(t('store.draftSaved', { no: r.reqNo }))
    load()
  } finally { rq.busy = false }
}
async function reqAct(a: 'submit' | 'withdraw' | 'cancel') {
  const r0 = rq.d?.req
  if (!r0) return
  const reason = a === 'cancel' ? await reasonPrompt('store.cancelPrompt') : ''
  rq.busy = true
  try {
    const r = a === 'cancel' ? await storeApi.cancelReq(r0.id, reason) : await storeApi.reqAct(r0.id, a)
    ElMessage.success(t(`store.doneX.${a}`, { no: r.reqNo }))
    applyReq(await storeApi.req(r.id))
    load()
  } finally { rq.busy = false }
}

// ---------------------------------------------------------------- 收货 / 退库单查看
const dv = reactive({ show: false, busy: false, d: undefined as StoreXDetail | undefined })
async function openDoc(id: string) { dv.d = await storeApi.outDoc(id); dv.show = true }
async function recv(a: 'receive' | 'refuse') {
  const doc = dv.d?.doc
  if (!doc) return
  let reason = ''
  if (a === 'refuse') reason = await reasonPrompt('store.refusePrompt')
  else await ElMessageBox.confirm(t('store.receiveOutConfirm', { no: doc.docNo, n: doc.itemCount }), t('common.confirmTitle'))
  dv.busy = true
  try {
    dv.d = a === 'receive' ? await storeApi.receiveOut(doc.id) : await storeApi.refuseOut(doc.id, reason)
    ElMessage.success(t(`store.doneX.${a}`, { no: doc.docNo }))
    load()
  } finally { dv.busy = false }
}

// ---------------------------------------------------------------- 退库单编辑
interface RetEdLine { key: number; lotId: string; lot?: PharmLot; options: PharmLot[]; unitType: 'PACK' | 'BASE'; qty: number | null; remark: string }
const blankRet = (): RetEdLine => ({ key: ++seq, lotId: '', options: [], unitType: 'BASE', qty: null, remark: '' })
const rt = reactive({ show: false, busy: false, d: undefined as StoreXDetail | undefined, storeId: '', remark: '', lines: [] as RetEdLine[] })
const retEditable = computed(() => canEdit.value && (!rt.d || rt.d.doc.status === 'DRAFT'))
const lotLabel = (o: PharmLot) => `${o.drugName} ${o.spec ?? ''} · ${batchText(o.batchNo, t('pharmacy.initBatch'))}`
const retBase = (l: RetEdLine) => (l.qty ?? 0) * (l.unitType === 'PACK' ? Number(l.lot?.packQty ?? 1) : 1)

async function searchLot(l: RetEdLine, kw: string) {
  l.options = (await storeApi.pharmLots({ pharmacyId: current.value, keyword: kw?.trim() || undefined })).filter((o) => o.source !== 'INIT')
}
function pickLot(l: RetEdLine, id: string) {
  if (rt.lines.some((x) => x !== l && x.lotId === id)) { ElMessage.warning(t('store.duplicateLot')); return }
  l.lot = l.options.find((o) => o.id === id)
  l.lotId = id
  l.unitType = 'BASE'
  if (rt.lines[rt.lines.length - 1]?.lotId) rt.lines.push(blankRet())
}
async function newRet() {
  if (!stores.value.length) stores.value = await storeApi.pharmStores()
  Object.assign(rt, { show: true, d: undefined, storeId: stores.value[0]?.id ?? '', remark: '', lines: [blankRet()] })
}
function applyRet(d: StoreXDetail) {
  rt.d = d
  rt.storeId = d.doc.storeId
  rt.remark = d.doc.remark ?? ''
  rt.lines = d.lines.map((v) => {
    const lot: PharmLot = { id: v.srcLotId ?? '', drugCode: v.itemCode, drugName: v.itemName, spec: v.spec, unit: v.unit, packUnit: v.packUnit,
      packQty: v.packQty, batchNo: v.batchNo, expiryDate: v.expiryDate, expiryState: v.expiryState, costPrice: v.baseCost, qty: v.lotQty ?? 0, source: 'STORE' }
    return { key: ++seq, lotId: v.srcLotId ?? '', lot, options: [lot], unitType: v.unitType, qty: Number(v.qty), remark: v.remark ?? '' }
  })
  if (retEditable.value) rt.lines.push(blankRet())
}
async function openRet(id: string) {
  const d = await storeApi.outDoc(id)
  if (d.doc.status === 'DRAFT' && canEdit.value) {
    if (!stores.value.length) stores.value = await storeApi.pharmStores()
    applyRet(d)
    rt.show = true
  } else { dv.d = d; dv.show = true }
}
function retForm(): RetForm | undefined {
  if (!rt.storeId) { ElMessage.warning(t('store.pickStore')); return }
  const lines = rt.lines.filter((l) => l.lotId)
  if (!lines.length) { ElMessage.warning(t('store.linesEmpty')); return }
  for (const l of lines) if (!l.qty) { ElMessage.warning(t('store.lineIncomplete', { name: l.lot?.drugName ?? '' })); return }
  return { pharmacyId: current.value, storeId: rt.storeId, remark: rt.remark.trim() || null,
    lines: lines.map((l) => ({ lotId: l.lotId, unitType: l.unitType, qty: l.qty!, remark: l.remark || null })) }
}
async function saveRet(thenSubmit = false) {
  const f = retForm()
  if (!f) return
  rt.busy = true
  try {
    let d = rt.d ? await storeApi.updateRet(rt.d.doc.id, f) : await storeApi.createRet(f)
    applyRet(d)
    if (thenSubmit) {
      d = await storeApi.submitRet(d.doc.id)
      ElMessage.success(t('store.retSubmitted', { no: d.doc.docNo }))
      rt.show = false
      dv.d = d
      dv.show = true
    } else ElMessage.success(t('store.draftSaved', { no: d.doc.docNo }))
    load()
  } finally { rt.busy = false }
}
async function cancelRet() {
  const doc = rt.d?.doc
  if (!doc) return
  const reason = await reasonPrompt('store.cancelPrompt')
  rt.busy = true
  try {
    await storeApi.cancelRet(doc.id, reason)
    ElMessage.success(t('store.doneX.cancel', { no: doc.docNo }))
    rt.show = false
    load()
  } finally { rt.busy = false }
}

onMounted(async () => { await loadPharmacies(); load() })
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" style="width: 140px" data-test="pr-pharmacy">
          <el-option v-for="p in pharmacies" :key="p.id" :value="p.id" :label="ln(p)" />
        </el-select>
        <el-radio-group v-model="tab" data-test="pr-tabs">
          <el-radio-button value="req">{{ t('store.tabMyReq') }}</el-radio-button>
          <el-radio-button value="recv"><el-badge :value="toReceive" :offset="[8, -4]">{{ t('store.tabRecv') }}</el-badge></el-radio-button>
          <el-radio-button value="ret">{{ t('store.tabRetOut') }}</el-radio-button>
        </el-radio-group>
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 120px" data-test="pr-status" @change="search">
          <el-option v-for="s in STATUSES[tab]" :key="s" :value="s" :label="tab === 'req' ? enumLabel('reqStatus', s) : stLabel({ docType: tab === 'ret' ? 'RET' : 'OUT', status: s })" />
        </el-select>
        <el-input v-model="q.keyword" :placeholder="t('store.docKeyword')" clearable style="width: 200px" @keyup.enter="search" />
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="search" />
        <el-button type="primary" @click="search">{{ t('common.search') }}</el-button>
        <span class="flex1" />
        <template v-if="canEdit && current">
          <el-button v-if="tab === 'req'" type="primary" data-test="pr-new-req" @click="newReq">{{ t('store.newReq') }}</el-button>
          <el-button v-if="tab === 'ret'" type="primary" data-test="pr-new-ret" @click="newRet">{{ t('store.newRet') }}</el-button>
        </template>
      </div>
      <el-alert v-if="!pharmacies.length" type="info" :closable="false" :title="t('store.noPharmacy')" />

      <el-table v-if="tab === 'req'" v-loading="loading" :data="reqRows" border stripe data-test="pr-req-table">
        <el-table-column :label="t('store.reqNo')" width="150">
          <template #default="{ row }"><el-link v-if="row?.id" type="primary" data-test="pr-req-open" @click="openReq(row.id)">{{ row.reqNo }}</el-link></template>
        </el-table-column>
        <el-table-column :label="t('store.reqStore')" prop="storeName" min-width="120" />
        <el-table-column :label="t('store.lineCount')" prop="itemCount" width="80" align="right" />
        <el-table-column :label="t('common.status')" width="110">
          <template #default="{ row }"><el-tag v-if="row?.id" :type="REQ_TAG[row.status]" size="small" data-test="pr-req-status">{{ enumLabel('reqStatus', row.status) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('store.reqMaker')" prop="makerName" width="100" />
        <el-table-column :label="t('store.submittedAt')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.submittedAt) : '' }}</template></el-table-column>
        <el-table-column :label="t('common.remarks')" prop="remark" min-width="140" show-overflow-tooltip />
      </el-table>

      <el-table v-else v-loading="loading" :data="docRows" border stripe :data-test="tab === 'recv' ? 'pr-recv-table' : 'pr-ret-table'">
        <el-table-column :label="t('store.docNo')" width="150">
          <template #default="{ row }">
            <el-link v-if="row?.id" type="primary" data-test="pr-doc-open" @click="tab === 'ret' ? openRet(row.id) : openDoc(row.id)">{{ row.docNo }}</el-link>
          </template>
        </el-table-column>
        <el-table-column :label="t(tab === 'recv' ? 'store.fromStore' : 'store.toStore')" prop="storeName" min-width="110" />
        <el-table-column v-if="tab === 'recv'" :label="t('store.reqNo')" prop="reqNo" width="150" />
        <el-table-column :label="t('store.lineCount')" prop="itemCount" width="70" align="right" />
        <el-table-column :label="t('store.costAmount')" width="110" align="right"><template #default="{ row }">{{ row?.id ? money(row.costAmount) : '' }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="120">
          <template #default="{ row }"><el-tag v-if="row?.id" :type="XDOC_TAG[row.status]" size="small" data-test="pr-doc-status">{{ stLabel(row) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('store.maker')" prop="makerName" width="90" />
        <el-table-column :label="t('store.receiver')" prop="receiverName" width="90" />
        <el-table-column :label="t('common.createdAt')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.createdAt) : '' }}</template></el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next"
                     :total="total" :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
    </div>

    <!-- 请领单 编辑 / 查看 -->
    <el-dialog v-model="rq.show" width="1120px" top="5vh" :close-on-click-modal="false" data-test="pr-req-dialog"
               :title="rq.d ? `${t('store.reqDoc')} ${rq.d.req.reqNo}` : t('store.newReq')">
      <div v-if="rq.d" class="doc-meta">
        <el-tag :type="REQ_TAG[rq.d.req.status]" data-test="pr-req-tag">{{ enumLabel('reqStatus', rq.d.req.status) }}</el-tag>
        <span>{{ t('store.reqMaker') }}：{{ rq.d.req.makerName }}</span>
        <span v-if="rq.d.req.submittedAt">{{ t('store.submittedAt') }}：{{ dateTime(rq.d.req.submittedAt) }}</span>
        <span v-if="rq.d.req.closeReason" class="danger">{{ t('store.closeReason') }}：{{ rq.d.req.closeReason }}（{{ rq.d.req.closedName }}）</span>
        <span v-if="rq.d.req.cancelReason" class="danger">{{ t('store.cancelReason') }}：{{ rq.d.req.cancelReason }}</span>
      </div>
      <el-form :disabled="!reqEditable" label-width="90px" class="head-form">
        <el-form-item :label="t('store.reqStore')" required>
          <el-select v-model="rq.storeId" style="width: 160px" data-test="pr-req-store">
            <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="ln(s)" />
            <el-option v-if="rq.d && !stores.some((s) => s.id === rq.storeId)" :value="rq.storeId" :label="rq.d.req.storeName ?? ''" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="rq.remark" maxlength="200" style="width: 320px" /></el-form-item>
        <el-form-item v-if="reqEditable && canStock">
          <el-button data-test="pr-fill-low" @click="fillLow">{{ t('store.fillLow') }}</el-button>
        </el-form-item>
      </el-form>

      <el-table v-if="reqEditable" :data="rq.lines" border size="small" max-height="440" row-key="key" data-test="pr-req-lines">
        <el-table-column type="index" width="40" />
        <el-table-column :label="t('store.drug')" min-width="260">
          <template #default="{ row }">
            <el-select v-if="row?.key" :model-value="row.drugCode" filterable remote :remote-method="(k: string) => searchDrug(row, k)" style="width: 100%"
                       :placeholder="t('store.itemSearch')" data-test="pr-drug" @change="(c: string) => pickDrug(row, c)">
              <el-option v-for="o in row.options" :key="o.code" :value="o.code" :label="`${o.name} ${o.spec ?? ''}`">
                <span>{{ o.name }}</span> <span class="muted">{{ o.spec }}</span>
              </el-option>
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.unit')" width="130">
          <template #default="{ row }">
            <el-select v-if="row?.drug" v-model="row.unitType" style="width: 100%" data-test="pr-unit">
              <el-option v-if="hasPack(row.drug)" value="PACK" :label="`${row.drug.packUnit}（×${num(Number(row.drug.packQty))}）`" />
              <el-option value="BASE" :label="row.drug.unit ?? ''" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.reqQty')" width="110">
          <template #default="{ row }"><el-input-number v-if="row?.drug" v-model="row.qty" :min="0" :controls="false" style="width: 100%" data-test="pr-qty" /></template>
        </el-table-column>
        <el-table-column :label="t('common.remarks')" min-width="140">
          <template #default="{ row }"><el-input v-if="row?.drug" v-model="row.remark" maxlength="100" /></template>
        </el-table-column>
        <el-table-column width="56">
          <template #default="{ row, $index }">
            <el-button v-if="row?.drugCode" link type="danger" @click="rq.lines.splice($index, 1)">{{ t('common.delete') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-table v-else-if="rq.d" :data="rq.d.lines" border size="small" max-height="440" data-test="pr-req-detail">
        <el-table-column label="#" prop="lineNo" width="40" />
        <el-table-column :label="t('store.drug')" min-width="220">
          <template #default="{ row }"><template v-if="row?.id"><div>{{ row.drugName }}</div><div class="muted">{{ row.spec }}</div></template></template>
        </el-table-column>
        <el-table-column :label="t('store.reqQty')" width="110" align="right">
          <template #default="{ row }">{{ row?.id ? `${num(Number(row.qty))}${unitOfLine(row)}` : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.baseQty')" width="90" align="right">
          <template #default="{ row }">{{ row?.id ? `${num(Number(row.baseQty))}${row.unit ?? ''}` : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.issuedQty')" width="90" align="right"><template #default="{ row }">{{ row?.id ? num(Number(row.issuedQty)) : '' }}</template></el-table-column>
        <el-table-column :label="t('store.pendingQty')" width="90" align="right"><template #default="{ row }">{{ row?.id ? num(Number(row.pendingQty)) : '' }}</template></el-table-column>
        <el-table-column :label="t('store.remainingQty')" width="90" align="right"><template #default="{ row }">{{ row?.id ? num(Number(row.remaining)) : '' }}</template></el-table-column>
        <el-table-column :label="t('common.remarks')" prop="remark" min-width="100" show-overflow-tooltip />
      </el-table>
      <template v-if="rq.d?.outDocs.length">
        <h4 class="sub">{{ t('store.outDocsOfReq') }}</h4>
        <div class="out-links">
          <span v-for="o in rq.d.outDocs" :key="o.id">
            <el-link type="primary" @click="openDoc(o.id)">{{ o.docNo }}</el-link>
            <el-tag :type="XDOC_TAG[o.status]" size="small" class="ml4">{{ enumLabel('storeDocStatus', o.status) }}</el-tag>
          </span>
        </div>
      </template>
      <template #footer>
        <el-button @click="rq.show = false">{{ t('common.close') }}</el-button>
        <template v-if="reqEditable">
          <el-button v-if="rq.d" type="danger" plain :loading="rq.busy" data-test="pr-req-cancel" @click="reqAct('cancel')">{{ t('common.void') }}</el-button>
          <el-button :loading="rq.busy" data-test="pr-req-save" @click="saveReq(false)">{{ t('store.saveDraft') }}</el-button>
          <el-button type="primary" :loading="rq.busy" data-test="pr-req-submit" @click="saveReq(true)">{{ t('store.saveSubmit') }}</el-button>
        </template>
        <el-button v-else-if="rq.d?.req.status === 'SUBMITTED' && canEdit && !rq.d.outDocs.some((o) => o.status !== 'CANCELLED')"
                   :loading="rq.busy" data-test="pr-req-withdraw" @click="reqAct('withdraw')">{{ t('store.withdraw') }}</el-button>
      </template>
    </el-dialog>

    <!-- 出库单 / 退库单 查看（收货、拒收） -->
    <el-dialog v-model="dv.show" width="1180px" top="5vh" data-test="pr-doc-dialog" :title="dv.d ? `${t(`store.docTitle.${dv.d.doc.docType}`)} ${dv.d.doc.docNo}` : ''">
      <template v-if="dv.d">
        <div class="doc-meta">
          <el-tag :type="XDOC_TAG[dv.d.doc.status]" data-test="pr-doc-tag">{{ stLabel(dv.d.doc) }}</el-tag>
          <span>{{ t(dv.d.doc.docType === 'OUT' ? 'store.fromStore' : 'store.toStore') }}：{{ dv.d.doc.storeName }}</span>
          <span v-if="dv.d.doc.reqNo">{{ t('store.reqNo') }}：{{ dv.d.doc.reqNo }}</span>
          <span v-if="dv.d.doc.reviewerName">{{ t('store.reviewer') }}：{{ dv.d.doc.reviewerName }} {{ dateTime(dv.d.doc.reviewedAt) }}</span>
          <span v-if="dv.d.doc.receiverName">{{ t('store.receiver') }}：{{ dv.d.doc.receiverName }} {{ dateTime(dv.d.doc.receivedAt) }}</span>
          <span v-if="dv.d.doc.refuseReason" class="danger">{{ t('store.refuseReason') }}：{{ dv.d.doc.refuseReason }}</span>
          <span v-if="dv.d.doc.cancelReason" class="danger">{{ t('store.cancelReason') }}：{{ dv.d.doc.cancelReason }}</span>
        </div>
        <XDocLines :lines="dv.d.lines" />
        <div class="totals"><span>{{ t('store.lineCount') }}：{{ dv.d.lines.length }}</span>
          <span>{{ t('store.costAmount') }}：<b>{{ money(dv.d.doc.costAmount) }}</b></span>
          <span>{{ t('store.retailAmount') }}：<b>{{ money(dv.d.doc.retailAmount) }}</b></span></div>
      </template>
      <template #footer>
        <el-button @click="dv.show = false">{{ t('common.close') }}</el-button>
        <template v-if="dv.d?.doc.docType === 'OUT' && dv.d.doc.status === 'REVIEWED' && canEdit">
          <el-button type="danger" plain :loading="dv.busy" data-test="pr-refuse" @click="recv('refuse')">{{ t('store.refuse') }}</el-button>
          <el-button type="success" :loading="dv.busy" data-test="pr-receive" @click="recv('receive')">{{ t('store.receiveGoods') }}</el-button>
        </template>
        <el-button v-if="dv.d && ['RECEIVED', 'REFUSED', 'SUBMITTED'].includes(dv.d.doc.status)" @click="printXDoc(t, dv.d.doc, dv.d.lines)">{{ t('common.print') }}</el-button>
      </template>
    </el-dialog>

    <!-- 退库单编辑 -->
    <el-dialog v-model="rt.show" width="1120px" top="5vh" :close-on-click-modal="false" data-test="pr-ret-dialog"
               :title="rt.d ? `${t('store.docTitle.RET')} ${rt.d.doc.docNo}` : t('store.newRet')">
      <el-form label-width="90px" class="head-form">
        <el-form-item :label="t('store.toStore')" required>
          <el-select v-model="rt.storeId" style="width: 160px" data-test="pr-ret-store">
            <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="ln(s)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="rt.remark" maxlength="200" style="width: 320px" data-test="pr-ret-remark" /></el-form-item>
      </el-form>
      <el-table :data="rt.lines" border size="small" max-height="440" row-key="key" data-test="pr-ret-lines">
        <el-table-column type="index" width="40" />
        <el-table-column :label="t('store.lot')" min-width="300">
          <template #default="{ row }">
            <el-select v-if="row?.key" :model-value="row.lotId" filterable remote :remote-method="(k: string) => searchLot(row, k)" style="width: 100%"
                       :placeholder="t('store.lotSearch')" data-test="pr-ret-lot" @change="(id: string) => pickLot(row, id)"
                       @visible-change="(v: boolean) => v && !row.options.length && searchLot(row, '')">
              <el-option v-for="o in row.options" :key="o.id" :value="o.id" :label="lotLabel(o)">
                <span>{{ o.drugName }}</span> <span class="muted">{{ o.spec }} · {{ batchText(o.batchNo, t('pharmacy.initBatch')) }} · {{ o.expiryDate ?? '-' }} · {{ num(Number(o.qty)) }}{{ o.unit }}</span>
                <el-tag v-if="o.expiryState === 'EXPIRED' || o.expiryState === 'NEAR'" :type="EXPIRY_TAG[o.expiryState]" size="small" class="ml4">
                  {{ enumLabel('expiryState', o.expiryState) }}</el-tag>
              </el-option>
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.expiryDate')" width="110"><template #default="{ row }">{{ row?.lot?.expiryDate ?? '' }}</template></el-table-column>
        <el-table-column :label="t('store.lotQty')" width="100" align="right">
          <template #default="{ row }">{{ row?.lot ? `${num(Number(row.lot.qty))}${row.lot.unit ?? ''}` : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.unit')" width="120">
          <template #default="{ row }">
            <el-select v-if="row?.lot" v-model="row.unitType" style="width: 100%">
              <el-option v-if="hasPack(row.lot)" value="PACK" :label="`${row.lot.packUnit}（×${num(Number(row.lot.packQty))}）`" />
              <el-option value="BASE" :label="row.lot.unit ?? ''" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.qty')" width="110">
          <template #default="{ row }">
            <el-input-number v-if="row?.lot" v-model="row.qty" :min="0" :controls="false" style="width: 100%"
                             :class="{ over: retBase(row) > Number(row.lot.qty) }" data-test="pr-ret-qty" />
          </template>
        </el-table-column>
        <el-table-column :label="t('common.remarks')" min-width="120">
          <template #default="{ row }"><el-input v-if="row?.lot" v-model="row.remark" maxlength="100" /></template>
        </el-table-column>
        <el-table-column width="56">
          <template #default="{ row, $index }">
            <el-button v-if="row?.lotId" link type="danger" @click="rt.lines.splice($index, 1)">{{ t('common.delete') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="muted mt8">{{ t('store.retHint') }}</div>
      <template #footer>
        <el-button @click="rt.show = false">{{ t('common.close') }}</el-button>
        <el-button v-if="rt.d" type="danger" plain :loading="rt.busy" data-test="pr-ret-cancel" @click="cancelRet">{{ t('common.void') }}</el-button>
        <el-button :loading="rt.busy" data-test="pr-ret-save" @click="saveRet(false)">{{ t('store.saveDraft') }}</el-button>
        <el-button type="primary" :loading="rt.busy" data-test="pr-ret-submit" @click="saveRet(true)">{{ t('store.saveSubmitRet') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.pager { margin-top: 12px; justify-content: flex-end; }
.ml4 { margin-left: 4px; }
.mt8 { margin-top: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.danger { color: var(--el-color-danger); }
.doc-meta { display: flex; gap: 16px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; color: var(--el-text-color-regular); }
.head-form { display: flex; flex-wrap: wrap; }
.head-form :deep(.el-form-item) { margin-right: 12px; margin-bottom: 10px; }
.totals { display: flex; gap: 24px; justify-content: flex-end; margin-top: 10px; }
.sub { margin: 14px 0 6px; font-size: 14px; }
.out-links { display: flex; gap: 18px; flex-wrap: wrap; }
.over :deep(.el-input__wrapper) { box-shadow: 0 0 0 1px var(--el-color-danger) inset; }
</style>
