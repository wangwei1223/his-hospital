<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { deptMaterialApi as api } from '@/api'
import type { DeptOption, DeptReq, DeptReqDetail, DeptReqForm, DeptRetForm, DeptReturnable, StoreItem, StoreVO, StoreXDetail, StoreXDoc } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { num } from '@/views/opd/clinic/useClinic'
import XDocLines from '@/views/store/XDocLines.vue'
import { printXDoc } from '@/views/store/printXDoc'
import { REQ_TAG, XDOC_TAG, batchText, money, unitOfLine } from '@/views/store/useStore'

/** 科室（临床科室 / 病区 / 医技）：向物资库申领耗材、签收（或拒收）领用出库单、按原出库单退库。科室不设二级库存，签收即消耗。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('material:req:edit'))
const depts = ref<DeptOption[]>([])
const current = ref('')
const stores = ref<StoreVO[]>([])

const tab = ref<'req' | 'recv' | 'ret'>('req')
const todo = ref<Record<string, number | string>>({})
const q = reactive({ status: '', keyword: '', range: [] as string[], page: 1, size: 20 })
const reqRows = ref<DeptReq[]>([])
const docRows = ref<StoreXDoc[]>([])
const total = ref(0)
const loading = ref(false)
const STATUSES = { req: ['DRAFT', 'SUBMITTED', 'PARTIAL', 'DONE', 'CLOSED', 'CANCELLED'], recv: ['REVIEWED', 'RECEIVED', 'REFUSED'],
  ret: ['DRAFT', 'SUBMITTED', 'RECEIVED', 'REFUSED', 'CANCELLED'] }

async function load() {
  if (!current.value) return
  loading.value = true
  try {
    const p = { deptId: current.value, status: q.status || undefined, keyword: q.keyword.trim() || undefined, from: q.range?.[0], to: q.range?.[1],
      page: q.page, size: q.size }
    const [r, td] = await Promise.all([
      tab.value === 'req' ? api.deptReqs(p) : api.deptDocs({ ...p, docType: tab.value === 'recv' ? 'DOUT' : 'DRET' }),
      api.deptTodo(current.value),
    ])
    if (tab.value === 'req') reqRows.value = r.records as DeptReq[]
    else docRows.value = r.records as StoreXDoc[]
    total.value = r.total
    todo.value = td
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }
watch(current, search)
watch(tab, () => { q.status = ''; search() })
const toReceive = computed(() => Number(todo.value.toReceive ?? 0) || undefined)
/** 退库单提交后等待物资库接收，不走审核；出库单审核后等待本科室签收。 */
const stLabel = (d: { docType?: string; status: string }) =>
  d.docType === 'DRET' && d.status === 'SUBMITTED' ? t('store.awaitReceipt')
    : d.docType === 'DOUT' && d.status === 'REVIEWED' ? t('material.toSign') : enumLabel('storeDocStatus', d.status)
const hasPack = (i?: { packUnit?: string | null; packQty?: number | string | null; unit?: string | null }) =>
  !!i?.packUnit && Number(i.packQty ?? 1) > 1 && i.packUnit !== i.unit
const reasonPrompt = async (key: string) => (await ElMessageBox.prompt(t(key), t('common.confirmTitle'), {
  inputValidator: (v) => !!v?.trim() || t('common.required', { field: t('common.reason') }), inputPlaceholder: t('common.reason') })).value.trim()
const itemName = (i: { name?: string; itemName?: string; nameEn?: string | null; itemNameEn?: string | null }) =>
  ln({ name: i.name ?? i.itemName ?? '', nameEn: i.nameEn ?? i.itemNameEn })
async function ensureStores() { if (!stores.value.length) stores.value = await api.stores() }

// ---------------------------------------------------------------- 申领单
interface ReqEdLine { key: number; itemCode: string; item?: StoreItem; options: StoreItem[]; unitType: 'PACK' | 'BASE'; qty: number | null; remark: string }
let seq = 0
const blankReq = (): ReqEdLine => ({ key: ++seq, itemCode: '', options: [], unitType: 'BASE', qty: null, remark: '' })
const rq = reactive({ show: false, busy: false, d: undefined as DeptReqDetail | undefined, storeId: '', remark: '', lines: [] as ReqEdLine[] })
const reqEditable = computed(() => canEdit.value && (!rq.d || rq.d.req.status === 'DRAFT'))
const itemLabel = (o: StoreItem) => `${itemName(o)} ${o.spec ?? ''}`

async function searchItem(l: ReqEdLine, kw: string) { l.options = await api.items(kw?.trim() || undefined) }
function pickItem(l: ReqEdLine, code: string) {
  if (rq.lines.some((x) => x !== l && x.itemCode === code)) { ElMessage.warning(t('store.duplicateItem')); return }
  l.item = l.options.find((o) => o.code === code)
  l.itemCode = code
  l.unitType = 'BASE'
  if (rq.lines[rq.lines.length - 1]?.itemCode) rq.lines.push(blankReq())
}
async function newReq() {
  await ensureStores()
  Object.assign(rq, { show: true, d: undefined, storeId: stores.value[0]?.id ?? '', remark: '', lines: [blankReq()] })
}
async function openReq(id: string) { await ensureStores(); applyReq(await api.req(id)); rq.show = true }
function applyReq(d: DeptReqDetail) {
  rq.d = d
  rq.storeId = d.req.storeId
  rq.remark = d.req.remark ?? ''
  rq.lines = d.lines.map((l) => {
    const item: StoreItem = { kind: 'MATERIAL', code: l.itemCode, name: l.itemName, nameEn: l.itemNameEn, spec: l.spec, unit: l.unit, packUnit: l.packUnit,
      packQty: l.packQty, qtyDecimals: 0, status: 1 }
    return { key: ++seq, itemCode: l.itemCode, item, options: [item], unitType: l.unitType, qty: Number(l.qty), remark: l.remark ?? '' }
  })
  if (reqEditable.value) rq.lines.push(blankReq())
}
function reqForm(): DeptReqForm | undefined {
  if (!rq.storeId) { ElMessage.warning(t('store.pickStore')); return }
  const lines = rq.lines.filter((l) => l.itemCode)
  if (!lines.length) { ElMessage.warning(t('store.linesEmpty')); return }
  for (const l of lines) if (!l.qty) { ElMessage.warning(t('store.lineIncomplete', { name: l.item ? itemName(l.item) : l.itemCode })); return }
  return { deptId: current.value, storeId: rq.storeId, remark: rq.remark.trim() || null,
    lines: lines.map((l) => ({ itemCode: l.itemCode, unitType: l.unitType, qty: l.qty!, remark: l.remark || null })) }
}
async function saveReq(thenSubmit = false) {
  const f = reqForm()
  if (!f) return
  rq.busy = true
  try {
    let r = rq.d ? await api.updateReq(rq.d.req.id, f) : await api.createReq(f)
    applyReq(await api.req(r.id))
    if (thenSubmit) {
      r = await api.reqAct(r.id, 'submit')
      ElMessage.success(t('material.reqSubmitted', { no: r.reqNo }))
      applyReq(await api.req(r.id))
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
    const r = a === 'cancel' ? await api.cancelReq(r0.id, reason) : await api.reqAct(r0.id, a)
    ElMessage.success(t(`store.doneX.${a}`, { no: r.reqNo }))
    applyReq(await api.req(r.id))
    load()
  } finally { rq.busy = false }
}

// ---------------------------------------------------------------- 领用出库单 / 退库单查看（签收、拒收）
const dv = reactive({ show: false, busy: false, d: undefined as StoreXDetail | undefined })
async function openDoc(id: string) { dv.d = await api.doc(id); dv.show = true }
async function recv(a: 'receive' | 'refuse') {
  const doc = dv.d?.doc
  if (!doc) return
  let reason = ''
  if (a === 'refuse') reason = await reasonPrompt('material.refusePrompt')
  else await ElMessageBox.confirm(t('material.receiveConfirm', { no: doc.docNo, n: doc.itemCount }), t('common.confirmTitle'))
  dv.busy = true
  try {
    dv.d = a === 'receive' ? await api.receiveOut(doc.id) : await api.refuseOut(doc.id, reason)
    ElMessage.success(t(a === 'receive' ? 'material.signed' : 'store.doneX.refuse', { no: doc.docNo }))
    load()
  } finally { dv.busy = false }
}

// ---------------------------------------------------------------- 退库单编辑（从已签收的领用明细里选）
interface RetEdLine { key: number; srcItemId: string; src?: DeptReturnable; options: DeptReturnable[]; unitType: 'PACK' | 'BASE'; qty: number | null; remark: string }
const blankRet = (): RetEdLine => ({ key: ++seq, srcItemId: '', options: [], unitType: 'BASE', qty: null, remark: '' })
const rt = reactive({ show: false, busy: false, d: undefined as StoreXDetail | undefined, remark: '', lines: [] as RetEdLine[] })
const srcLabel = (o: DeptReturnable) => `${o.itemName} ${o.spec ?? ''} · ${batchText(o.batchNo, t('pharmacy.initBatch'))} · ${o.docNo}`
const retBase = (l: RetEdLine) => (l.qty ?? 0) * (l.unitType === 'PACK' ? Number(l.src?.packQty ?? 1) : 1)
/** 已在本草稿里的数量也算可退（可退数量里已扣掉了草稿占用）。 */
const own = new Map<string, number>()
const retMax = (l: RetEdLine) => Number(l.src?.remaining ?? 0) + (own.get(l.srcItemId) ?? 0)
const retStore = computed(() => rt.lines.find((l) => l.src)?.src?.storeName ?? rt.d?.doc.storeName ?? '')

async function searchSrc(l: RetEdLine, kw: string) {
  const firstStore = rt.lines.find((x) => x !== l && x.src)?.src?.storeId
  l.options = (await api.returnable(current.value, kw?.trim() || undefined)).filter((o) => !firstStore || o.storeId === firstStore)
}
function pickSrc(l: RetEdLine, id: string) {
  if (rt.lines.some((x) => x !== l && x.srcItemId === id)) { ElMessage.warning(t('store.duplicateLot')); return }
  l.src = l.options.find((o) => o.srcItemId === id)
  l.srcItemId = id
  l.unitType = 'BASE'
  l.qty = Number(l.src?.remaining ?? 0) || null
  if (rt.lines[rt.lines.length - 1]?.srcItemId) rt.lines.push(blankRet())
}
function newRet() {
  own.clear()
  Object.assign(rt, { show: true, d: undefined, remark: '', lines: [blankRet()] })
}
function applyRet(d: StoreXDetail) {
  rt.d = d
  rt.remark = d.doc.remark ?? ''
  own.clear()
  rt.lines = d.lines.map((v) => {
    own.set(v.srcItemId ?? '', Number(v.baseQty))
    const src: DeptReturnable = { srcItemId: v.srcItemId ?? '', docId: '', docNo: '', storeId: d.doc.storeId, storeName: d.doc.storeName, itemCode: v.itemCode,
      itemName: v.itemName, spec: v.spec, unit: v.unit, packUnit: v.packUnit, packQty: v.packQty, batchNo: v.batchNo, expiryDate: v.expiryDate,
      baseCost: v.baseCost, issuedQty: 0, returnedQty: 0, pendingQty: 0, remaining: 0 }
    return { key: ++seq, srcItemId: v.srcItemId ?? '', src, options: [src], unitType: v.unitType, qty: Number(v.qty), remark: v.remark ?? '' }
  })
  rt.lines.push(blankRet())
}
async function openRet(id: string) {
  const d = await api.doc(id)
  if (d.doc.status === 'DRAFT' && canEdit.value) { applyRet(d); rt.show = true }
  else { dv.d = d; dv.show = true }
}
function retForm(): DeptRetForm | undefined {
  const lines = rt.lines.filter((l) => l.srcItemId)
  if (!lines.length) { ElMessage.warning(t('store.linesEmpty')); return }
  for (const l of lines) if (!l.qty) { ElMessage.warning(t('store.lineIncomplete', { name: l.src?.itemName ?? '' })); return }
  return { deptId: current.value, remark: rt.remark.trim() || null,
    lines: lines.map((l) => ({ srcItemId: l.srcItemId, unitType: l.unitType, qty: l.qty!, remark: l.remark || null })) }
}
async function saveRet(thenSubmit = false) {
  const f = retForm()
  if (!f) return
  rt.busy = true
  try {
    let d = rt.d ? await api.updateRet(rt.d.doc.id, f) : await api.createRet(f)
    applyRet(d)
    if (thenSubmit) {
      d = await api.submitRet(d.doc.id)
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
    await api.cancelRet(doc.id, reason)
    ElMessage.success(t('store.doneX.cancel', { no: doc.docNo }))
    rt.show = false
    load()
  } finally { rt.busy = false }
}

onMounted(async () => {
  depts.value = await api.myDepts()
  current.value = depts.value[0]?.id ?? ''
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" filterable style="width: 200px" data-test="mr-dept">
          <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="ln(d)" />
        </el-select>
        <el-radio-group v-model="tab" data-test="mr-tabs">
          <el-radio-button value="req">{{ t('material.tabReq') }}</el-radio-button>
          <el-radio-button value="recv"><el-badge :value="toReceive" :offset="[8, -4]">{{ t('material.tabRecv') }}</el-badge></el-radio-button>
          <el-radio-button value="ret">{{ t('material.tabRet') }}</el-radio-button>
        </el-radio-group>
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 120px" data-test="mr-status" @change="search">
          <el-option v-for="s in STATUSES[tab]" :key="s" :value="s" :label="tab === 'req' ? enumLabel('reqStatus', s) : stLabel({ docType: tab === 'ret' ? 'DRET' : 'DOUT', status: s })" />
        </el-select>
        <el-input v-model="q.keyword" :placeholder="t('store.docKeyword')" clearable style="width: 200px" @keyup.enter="search" />
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="search" />
        <el-button type="primary" @click="search">{{ t('common.search') }}</el-button>
        <span class="flex1" />
        <template v-if="canEdit && current">
          <el-button v-if="tab === 'req'" type="primary" data-test="mr-new-req" @click="newReq">{{ t('material.newReq') }}</el-button>
          <el-button v-if="tab === 'ret'" type="primary" data-test="mr-new-ret" @click="newRet">{{ t('material.newRet') }}</el-button>
        </template>
      </div>
      <el-alert v-if="!depts.length" type="info" :closable="false" :title="t('material.noDept')" />

      <el-table v-if="tab === 'req'" v-loading="loading" :data="reqRows" border stripe data-test="mr-req-table">
        <el-table-column :label="t('material.reqNo')" width="150">
          <template #default="{ row }"><el-link v-if="row?.id" type="primary" data-test="mr-req-open" @click="openReq(row.id)">{{ row.reqNo }}</el-link></template>
        </el-table-column>
        <el-table-column :label="t('material.reqStore')" prop="storeName" min-width="120" />
        <el-table-column :label="t('store.lineCount')" prop="itemCount" width="80" align="right" />
        <el-table-column :label="t('common.status')" width="110">
          <template #default="{ row }"><el-tag v-if="row?.id" :type="REQ_TAG[row.status]" size="small" data-test="mr-req-status">{{ enumLabel('reqStatus', row.status) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('material.reqMaker')" prop="makerName" width="100" />
        <el-table-column :label="t('store.submittedAt')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.submittedAt) : '' }}</template></el-table-column>
        <el-table-column :label="t('common.remarks')" prop="remark" min-width="140" show-overflow-tooltip />
      </el-table>

      <el-table v-else v-loading="loading" :data="docRows" border stripe :data-test="tab === 'recv' ? 'mr-recv-table' : 'mr-ret-table'">
        <el-table-column :label="t('store.docNo')" width="150">
          <template #default="{ row }">
            <el-link v-if="row?.id" type="primary" data-test="mr-doc-open" @click="tab === 'ret' ? openRet(row.id) : openDoc(row.id)">{{ row.docNo }}</el-link>
          </template>
        </el-table-column>
        <el-table-column :label="t(tab === 'recv' ? 'store.fromStore' : 'store.toStore')" prop="storeName" min-width="110" />
        <el-table-column v-if="tab === 'recv'" :label="t('material.reqNo')" prop="reqNo" width="150" />
        <el-table-column :label="t('store.lineCount')" prop="itemCount" width="70" align="right" />
        <el-table-column :label="t('store.costAmount')" width="110" align="right"><template #default="{ row }">{{ row?.id ? money(row.costAmount) : '' }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="120">
          <template #default="{ row }"><el-tag v-if="row?.id" :type="XDOC_TAG[row.status]" size="small" data-test="mr-doc-status">{{ stLabel(row) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('store.maker')" prop="makerName" width="90" />
        <el-table-column v-if="tab === 'recv'" :label="t('store.reviewedAt')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.reviewedAt) : '' }}</template></el-table-column>
        <el-table-column :label="t('store.receiver')" prop="receiverName" width="90" />
        <el-table-column :label="t('common.createdAt')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.createdAt) : '' }}</template></el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next"
                     :total="total" :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
    </div>

    <!-- 申领单 编辑 / 查看 -->
    <el-dialog v-model="rq.show" width="1120px" top="5vh" :close-on-click-modal="false" data-test="mr-req-dialog"
               :title="rq.d ? `${t('material.reqDoc')} ${rq.d.req.reqNo}` : t('material.newReq')">
      <div v-if="rq.d" class="doc-meta">
        <el-tag :type="REQ_TAG[rq.d.req.status]" data-test="mr-req-tag">{{ enumLabel('reqStatus', rq.d.req.status) }}</el-tag>
        <span>{{ t('store.reqDept') }}：{{ rq.d.req.deptName }}</span>
        <span>{{ t('material.reqMaker') }}：{{ rq.d.req.makerName }}</span>
        <span v-if="rq.d.req.submittedAt">{{ t('store.submittedAt') }}：{{ dateTime(rq.d.req.submittedAt) }}</span>
        <span v-if="rq.d.req.closeReason" class="danger">{{ t('store.closeReason') }}：{{ rq.d.req.closeReason }}（{{ rq.d.req.closedName }}）</span>
        <span v-if="rq.d.req.cancelReason" class="danger">{{ t('store.cancelReason') }}：{{ rq.d.req.cancelReason }}</span>
      </div>
      <el-form :disabled="!reqEditable" label-width="auto" class="head-form">
        <el-form-item :label="t('material.reqStore')" required>
          <el-select v-model="rq.storeId" style="width: 180px" data-test="mr-req-store">
            <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="ln(s)" />
            <el-option v-if="rq.d && !stores.some((s) => s.id === rq.storeId)" :value="rq.storeId" :label="rq.d.req.storeName ?? ''" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="rq.remark" maxlength="200" style="width: 320px" data-test="mr-req-remark" /></el-form-item>
      </el-form>

      <el-table v-if="reqEditable" :data="rq.lines" border size="small" max-height="440" row-key="key" data-test="mr-req-lines">
        <el-table-column type="index" width="40" />
        <el-table-column :label="t('store.material')" min-width="280">
          <template #default="{ row }">
            <el-select v-if="row?.key" :model-value="row.itemCode" filterable remote :remote-method="(k: string) => searchItem(row, k)" style="width: 100%"
                       :placeholder="t('store.itemSearch')" data-test="mr-item" @change="(c: string) => pickItem(row, c)"
                       @visible-change="(v: boolean) => v && !row.options.length && searchItem(row, '')">
              <el-option v-for="o in row.options" :key="o.code" :value="o.code" :label="itemLabel(o)">
                <span>{{ itemName(o) }}</span> <span class="muted">{{ o.spec }} · {{ o.code }}</span>
              </el-option>
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.unit')" width="130">
          <template #default="{ row }">
            <el-select v-if="row?.item" v-model="row.unitType" style="width: 100%" data-test="mr-unit">
              <el-option v-if="hasPack(row.item)" value="PACK" :label="`${row.item.packUnit}（×${num(Number(row.item.packQty))}）`" />
              <el-option value="BASE" :label="row.item.unit ?? ''" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('material.reqQty')" width="110">
          <template #default="{ row }"><el-input-number v-if="row?.item" v-model="row.qty" :min="0" :controls="false" style="width: 100%" data-test="mr-qty" /></template>
        </el-table-column>
        <el-table-column :label="t('common.remarks')" min-width="140">
          <template #default="{ row }"><el-input v-if="row?.item" v-model="row.remark" maxlength="100" /></template>
        </el-table-column>
        <el-table-column width="56">
          <template #default="{ row, $index }">
            <el-button v-if="row?.itemCode" link type="danger" @click="rq.lines.splice($index, 1)">{{ t('common.delete') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-table v-else-if="rq.d" :data="rq.d.lines" border size="small" max-height="440" data-test="mr-req-detail">
        <el-table-column label="#" prop="lineNo" width="40" />
        <el-table-column :label="t('store.material')" min-width="220">
          <template #default="{ row }"><template v-if="row?.id"><div>{{ itemName(row) }}</div><div class="muted">{{ row.spec }}</div></template></template>
        </el-table-column>
        <el-table-column :label="t('material.reqQty')" width="110" align="right">
          <template #default="{ row }">{{ row?.id ? `${num(Number(row.qty))}${unitOfLine(row)}` : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.baseQty')" width="90" align="right">
          <template #default="{ row }">{{ row?.id ? `${num(Number(row.baseQty))}${row.unit ?? ''}` : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.issuedQty')" width="90" align="right"><template #default="{ row }">{{ row?.id ? num(Number(row.issuedQty)) : '' }}</template></el-table-column>
        <el-table-column :label="t('store.remainingQty')" width="90" align="right"><template #default="{ row }">{{ row?.id ? num(Number(row.remaining)) : '' }}</template></el-table-column>
        <el-table-column :label="t('common.remarks')" prop="remark" min-width="100" show-overflow-tooltip />
      </el-table>
      <template v-if="rq.d?.outDocs.length">
        <h4 class="sub">{{ t('material.outDocsOfReq') }}</h4>
        <div class="out-links" data-test="mr-req-outdocs">
          <span v-for="o in rq.d.outDocs" :key="o.id">
            <el-link type="primary" @click="openDoc(o.id)">{{ o.docNo }}</el-link>
            <el-tag :type="XDOC_TAG[o.status]" size="small" class="ml4">{{ stLabel(o) }}</el-tag>
          </span>
        </div>
      </template>
      <template #footer>
        <el-button @click="rq.show = false">{{ t('common.close') }}</el-button>
        <template v-if="reqEditable">
          <el-button v-if="rq.d" type="danger" plain :loading="rq.busy" data-test="mr-req-cancel" @click="reqAct('cancel')">{{ t('common.void') }}</el-button>
          <el-button :loading="rq.busy" data-test="mr-req-save" @click="saveReq(false)">{{ t('store.saveDraft') }}</el-button>
          <el-button type="primary" :loading="rq.busy" data-test="mr-req-submit" @click="saveReq(true)">{{ t('store.saveSubmit') }}</el-button>
        </template>
        <el-button v-else-if="rq.d?.req.status === 'SUBMITTED' && canEdit && !rq.d.outDocs.length"
                   :loading="rq.busy" data-test="mr-req-withdraw" @click="reqAct('withdraw')">{{ t('store.withdraw') }}</el-button>
      </template>
    </el-dialog>

    <!-- 领用出库单 / 退库单 查看（签收、拒收） -->
    <el-dialog v-model="dv.show" width="1180px" top="5vh" data-test="mr-doc-dialog" :title="dv.d ? `${t(`store.docTitle.${dv.d.doc.docType}`)} ${dv.d.doc.docNo}` : ''">
      <template v-if="dv.d">
        <el-alert v-if="dv.d.doc.docType === 'DOUT' && dv.d.doc.status === 'REVIEWED'" type="info" :closable="false" class="mb8" :title="t('material.signHint')" />
        <div class="doc-meta">
          <el-tag :type="XDOC_TAG[dv.d.doc.status]" data-test="mr-doc-tag">{{ stLabel(dv.d.doc) }}</el-tag>
          <span>{{ t(dv.d.doc.docType === 'DOUT' ? 'store.fromStore' : 'store.toStore') }}：{{ dv.d.doc.storeName }}</span>
          <span v-if="dv.d.doc.reqNo">{{ t('material.reqNo') }}：{{ dv.d.doc.reqNo }}</span>
          <span v-if="dv.d.doc.reviewerName">{{ t('store.reviewer') }}：{{ dv.d.doc.reviewerName }} {{ dateTime(dv.d.doc.reviewedAt) }}</span>
          <span v-if="dv.d.doc.receiverName">{{ t('store.receiver') }}：{{ dv.d.doc.receiverName }} {{ dateTime(dv.d.doc.receivedAt) }}</span>
          <span v-if="dv.d.doc.refuseReason" class="danger">{{ t('store.refuseReason') }}：{{ dv.d.doc.refuseReason }}</span>
          <span v-if="dv.d.doc.cancelReason" class="danger">{{ t('store.cancelReason') }}：{{ dv.d.doc.cancelReason }}</span>
        </div>
        <XDocLines :lines="dv.d.lines" />
        <div class="totals"><span>{{ t('store.lineCount') }}：{{ dv.d.lines.length }}</span>
          <span>{{ t('store.costAmount') }}：<b>{{ money(dv.d.doc.costAmount) }}</b></span></div>
      </template>
      <template #footer>
        <el-button @click="dv.show = false">{{ t('common.close') }}</el-button>
        <template v-if="dv.d?.doc.docType === 'DOUT' && dv.d.doc.status === 'REVIEWED' && canEdit">
          <el-button type="danger" plain :loading="dv.busy" data-test="mr-refuse" @click="recv('refuse')">{{ t('store.refuse') }}</el-button>
          <el-button type="success" :loading="dv.busy" data-test="mr-receive" @click="recv('receive')">{{ t('material.sign') }}</el-button>
        </template>
        <el-button v-if="dv.d && ['RECEIVED', 'REFUSED', 'SUBMITTED'].includes(dv.d.doc.status)" @click="printXDoc(t, dv.d.doc, dv.d.lines)">{{ t('common.print') }}</el-button>
      </template>
    </el-dialog>

    <!-- 退库单编辑 -->
    <el-dialog v-model="rt.show" width="1160px" top="5vh" :close-on-click-modal="false" data-test="mr-ret-dialog"
               :title="rt.d ? `${t('store.docTitle.DRET')} ${rt.d.doc.docNo}` : t('material.newRet')">
      <el-form label-width="auto" class="head-form">
        <el-form-item :label="t('store.toStore')"><span data-test="mr-ret-store">{{ retStore || '-' }}</span></el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="rt.remark" maxlength="200" style="width: 320px" data-test="mr-ret-remark" /></el-form-item>
      </el-form>
      <el-table :data="rt.lines" border size="small" max-height="440" row-key="key" data-test="mr-ret-lines">
        <el-table-column type="index" width="40" />
        <el-table-column :label="t('material.srcLine')" min-width="330">
          <template #default="{ row }">
            <el-select v-if="row?.key" :model-value="row.srcItemId" filterable remote :remote-method="(k: string) => searchSrc(row, k)" style="width: 100%"
                       :placeholder="t('material.srcSearch')" data-test="mr-ret-src" @change="(id: string) => pickSrc(row, id)"
                       @visible-change="(v: boolean) => v && !row.options.length && searchSrc(row, '')">
              <el-option v-for="o in row.options" :key="o.srcItemId" :value="o.srcItemId" :label="srcLabel(o)">
                <span>{{ o.itemName }}</span>
                <span class="muted"> {{ o.spec }} · {{ batchText(o.batchNo, t('pharmacy.initBatch')) }} · {{ o.docNo }} · {{ t('material.canReturn') }} {{ num(Number(o.remaining)) }}{{ o.unit }}</span>
              </el-option>
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.expiryDate')" width="110"><template #default="{ row }">{{ row?.src?.expiryDate ?? '' }}</template></el-table-column>
        <el-table-column :label="t('material.canReturn')" width="100" align="right">
          <template #default="{ row }">{{ row?.src ? `${num(retMax(row))}${row.src.unit ?? ''}` : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.unit')" width="120">
          <template #default="{ row }">
            <el-select v-if="row?.src" v-model="row.unitType" style="width: 100%">
              <el-option v-if="hasPack(row.src)" value="PACK" :label="`${row.src.packUnit}（×${num(Number(row.src.packQty))}）`" />
              <el-option value="BASE" :label="row.src.unit ?? ''" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('material.retQty')" width="110">
          <template #default="{ row }">
            <el-input-number v-if="row?.src" v-model="row.qty" :min="0" :controls="false" style="width: 100%"
                             :class="{ over: retBase(row) > retMax(row) }" data-test="mr-ret-qty" />
          </template>
        </el-table-column>
        <el-table-column :label="t('common.remarks')" min-width="120">
          <template #default="{ row }"><el-input v-if="row?.src" v-model="row.remark" maxlength="100" /></template>
        </el-table-column>
        <el-table-column width="56">
          <template #default="{ row, $index }">
            <el-button v-if="row?.srcItemId" link type="danger" @click="rt.lines.splice($index, 1)">{{ t('common.delete') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="muted mt8">{{ t('material.retHint') }}</div>
      <template #footer>
        <el-button @click="rt.show = false">{{ t('common.close') }}</el-button>
        <el-button v-if="rt.d" type="danger" plain :loading="rt.busy" data-test="mr-ret-cancel" @click="cancelRet">{{ t('common.void') }}</el-button>
        <el-button :loading="rt.busy" data-test="mr-ret-save" @click="saveRet(false)">{{ t('store.saveDraft') }}</el-button>
        <el-button type="primary" :loading="rt.busy" data-test="mr-ret-submit" @click="saveRet(true)">{{ t('store.saveSubmitRet') }}</el-button>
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
.mb8 { margin-bottom: 8px; }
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
