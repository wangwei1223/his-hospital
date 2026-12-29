<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { storeApi } from '@/api'
import type { StoreDoc, StoreDocDetail, StoreDocLine, StoreInForm, StoreItem, StorePlan, StorePlanDetail, Supplier } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { printDocument } from '@/print'
import { num } from '@/views/opd/clinic/useClinic'
import { DOC_TAG, EXPIRY_TAG, LICENSE_TAG, money, price, useStores } from './useStore'

/** 采购入库：制单（草稿）→ 提交 → 审核（审核人不能是制单人，审核后入批次库存）；审核可退回，草稿可作废。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('store:in:edit'))
const canReview = computed(() => auth.has('store:in:review'))
const { list: stores, current, kind, kinds, load: loadStores } = useStores()

const q = reactive({ status: '', keyword: '', range: [] as string[], page: 1, size: 20 })
const rows = ref<StoreDoc[]>([])
const total = ref(0)
const loading = ref(false)
const pending = ref<Record<string, number | string>>({})
const pendingHere = computed(() => Number(pending.value[current.value] ?? 0))

async function load() {
  if (!current.value) return
  loading.value = true
  try {
    const [r, p] = await Promise.all([
      storeApi.inDocs({ storeId: current.value, status: q.status || undefined, keyword: q.keyword.trim() || undefined,
        from: q.range[0], to: q.range[1], page: q.page, size: q.size }),
      storeApi.inPending(),
    ])
    rows.value = r.records
    total.value = r.total
    pending.value = p
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }
watch(current, search)

// ---------------------------------------------------------------- 编辑 / 查看
interface EdLine { key: number; itemCode: string; item?: StoreItem; options: StoreItem[]; unitType: 'PACK' | 'BASE'; qty: number | null
  costPrice: number | null; batchNo: string; produceDate: string | null; expiryDate: string | null; remark: string; vo?: StoreDocLine }
let seq = 0
const blankLine = (): EdLine => ({ key: ++seq, itemCode: '', options: [], unitType: 'PACK', qty: null, costPrice: null, batchNo: '',
  produceDate: null, expiryDate: null, remark: '' })
const ed = reactive({ show: false, busy: false, id: '', doc: undefined as StoreDoc | undefined, itemKind: kind.value,
  supplierId: '', invoiceNo: '', invoiceDate: null as string | null, remark: '', lines: [] as EdLine[], detail: [] as StoreDocLine[],
  suppliers: [] as Supplier[], planId: '', planNo: '', plans: [] as StorePlan[] })
const editable = computed(() => canEdit.value && (!ed.doc || ed.doc.status === 'DRAFT'))
const supplier = computed(() => ed.suppliers.find((s) => s.id === ed.supplierId))

async function searchSupplier(kw: string) { ed.suppliers = await storeApi.supplierOptions(ed.itemKind, kw?.trim() || undefined) }
async function searchItem(l: EdLine, kw: string) { if (kw?.trim()) l.options = await storeApi.items(ed.itemKind, kw.trim()) }
const hasPack = (i?: { packUnit?: string | null; packQty?: number | string | null; unit?: string | null }) =>
  !!i?.packUnit && Number(i.packQty ?? 1) > 1 && i.packUnit !== i.unit
function pickItem(l: EdLine, code: string) {
  l.item = l.options.find((o) => o.code === code)
  l.itemCode = code
  l.unitType = hasPack(l.item) ? 'PACK' : 'BASE'
  if (ed.lines[ed.lines.length - 1]?.itemCode) ed.lines.push(blankLine())
}
const lineAmount = (l: EdLine) => (l.qty && l.costPrice != null ? Math.round(l.qty * l.costPrice * 100) / 100 : 0)
const editTotal = computed(() => ed.lines.reduce((s, l) => s + lineAmount(l), 0))
const unitOf = (l: { unitType: string; item?: StoreItem; packUnit?: string | null; unit?: string | null }) =>
  l.unitType === 'PACK' ? (l.item?.packUnit ?? l.packUnit ?? '') : (l.item?.unit ?? l.unit ?? '')
const noFuture = (d: Date) => d.getTime() > Date.now()
const noPast = (d: Date) => d.getTime() <= Date.now()

async function openNew() {
  Object.assign(ed, { show: true, id: '', doc: undefined, itemKind: kind.value, supplierId: '', invoiceNo: '', invoiceDate: null, remark: '',
    lines: [blankLine()], detail: [], planId: '', planNo: '' })
  await Promise.all([searchSupplier(''), loadPlans()])
}
async function openDoc(id: string) {
  const d = await storeApi.inDoc(id)
  apply(d)
  ed.show = true
  if (editable.value) await Promise.all([searchSupplier(''), loadPlans()])
}
function apply(d: StoreDocDetail) {
  const doc = d.doc
  Object.assign(ed, { id: doc.id, doc, itemKind: doc.itemKind, supplierId: doc.supplierId ?? '', invoiceNo: doc.invoiceNo ?? '',
    invoiceDate: doc.invoiceDate ?? null, remark: doc.remark ?? '', detail: d.lines, planId: doc.planId ?? '', planNo: doc.planNo ?? '' })
  if (doc.supplierId && !ed.suppliers.some((s) => s.id === doc.supplierId))
    ed.suppliers = [{ id: doc.supplierId, code: '', name: doc.supplierName ?? '', kind: doc.itemKind, licenseState: 'OK', status: 1, version: 0 }]
  ed.lines = d.lines.map((v) => {
    const item: StoreItem = { kind: doc.itemKind, code: v.itemCode, name: v.itemName, spec: v.spec, manufacturer: v.manufacturer, unit: v.unit,
      packUnit: v.packUnit, packQty: v.packQty, qtyDecimals: 4, status: 1 }
    return { key: ++seq, itemCode: v.itemCode, item, options: [item], unitType: v.unitType, qty: Number(v.qty), costPrice: Number(v.costPrice),
      batchNo: v.batchNo === '-' ? '' : v.batchNo, produceDate: v.produceDate ?? null, expiryDate: v.expiryDate ?? null, remark: v.remark ?? '', vo: v }
  })
  if (editable.value) ed.lines.push(blankLine())
}

function form(): StoreInForm | undefined {
  if (!ed.supplierId) { ElMessage.warning(t('store.pickSupplier')); return }
  const lines = ed.lines.filter((l) => l.itemCode)
  if (!lines.length) { ElMessage.warning(t('store.linesEmpty')); return }
  for (const l of lines) {
    if (!l.qty || l.costPrice == null) { ElMessage.warning(t('store.lineIncomplete', { name: l.item?.name ?? l.itemCode })); return }
  }
  return { storeId: current.value, itemKind: ed.itemKind, supplierId: ed.supplierId, invoiceNo: ed.invoiceNo || null, invoiceDate: ed.invoiceDate,
    remark: ed.remark || null, planId: ed.planId || null, lines: lines.map((l) => ({ itemCode: l.itemCode, unitType: l.unitType, qty: l.qty!, costPrice: l.costPrice!,
      batchNo: l.batchNo.trim() || null, produceDate: l.produceDate, expiryDate: l.expiryDate, remark: l.remark || null })) }
}
async function save(thenSubmit = false) {
  const f = form()
  if (!f) return
  ed.busy = true
  try {
    let d = ed.id ? await storeApi.updateIn(ed.id, f) : await storeApi.createIn(f)
    if (thenSubmit) {
      apply(d)   // 提交失败时也停在已保存的草稿上
      d = await storeApi.submitIn(d.doc.id)
      ElMessage.success(t('store.submitted', { no: d.doc.docNo }))
    } else ElMessage.success(t('store.draftSaved', { no: d.doc.docNo }))
    apply(d)
    load()
  } finally { ed.busy = false }
}
async function act(kindOf: 'submit' | 'withdraw' | 'review' | 'reject' | 'cancel') {
  const doc = ed.doc
  if (!doc) return
  let reason = ''
  if (kindOf === 'reject' || kindOf === 'cancel') {
    const r = await ElMessageBox.prompt(t(kindOf === 'reject' ? 'store.rejectPrompt' : 'store.cancelPrompt'), t('common.confirmTitle'), {
      inputValidator: (v) => !!v?.trim() || t('common.required', { field: t('common.reason') }), inputPlaceholder: t('common.reason') })
    reason = r.value.trim()
  } else if (kindOf === 'review') {
    await ElMessageBox.confirm(t('store.reviewConfirm', { no: doc.docNo, n: doc.itemCount, amount: money(doc.costAmount) }), t('common.confirmTitle'), { type: 'warning' })
  }
  ed.busy = true
  try {
    const d = kindOf === 'submit' ? await storeApi.submitIn(doc.id) : kindOf === 'withdraw' ? await storeApi.withdrawIn(doc.id)
      : kindOf === 'review' ? await storeApi.reviewIn(doc.id) : kindOf === 'reject' ? await storeApi.rejectIn(doc.id, reason)
      : await storeApi.cancelIn(doc.id, reason)
    ElMessage.success(t(`store.done.${kindOf}`, { no: d.doc.docNo }))
    apply(d)
    load()
  } finally { ed.busy = false }
}

// ---------------------------------------------------------------- 引用已审核的采购计划
async function loadPlans() {
  const r = await storeApi.plans({ storeId: current.value, kind: ed.itemKind, status: 'REVIEWED', page: 1, size: 100 })
  ed.plans = r.records
  if (ed.planId && !ed.plans.some((p) => p.id === ed.planId)) ed.plans.unshift({ id: ed.planId, planNo: ed.planNo } as StorePlan)
}
/** 选计划：按计划未到货数量带入明细（只带该供应商的行和未指定供应商的行；未选供应商时取计划中最常用的那家）。 */
async function pickPlan(id: string) {
  ed.planId = id || ''
  if (!id) { ed.planNo = ''; return }
  const d: StorePlanDetail = await storeApi.plan(id)
  ed.planNo = d.plan.planNo
  const left = d.lines.map((l) => ({ l, base: Number(l.baseQty) - Number(l.receivedQty) - Number(l.inProgressQty) })).filter((x) => x.base > 0)
  if (!left.length) return ElMessage.info(t('store.planNothingLeft'))
  if (!ed.supplierId) {
    const cnt = new Map<string, number>()
    left.forEach((x) => { if (x.l.supplierId) cnt.set(x.l.supplierId, (cnt.get(x.l.supplierId) ?? 0) + 1) })
    const top = [...cnt].sort((a, b) => b[1] - a[1])[0]?.[0]
    if (top) {
      const ln0 = left.find((x) => x.l.supplierId === top)!.l
      if (!ed.suppliers.some((s) => s.id === top))
        ed.suppliers.push({ id: top, code: '', name: ln0.supplierName ?? '', kind: ed.itemKind, licenseState: 'OK', status: 1, version: 0 })
      ed.supplierId = top
    }
  }
  const have = new Set(ed.lines.filter((l) => l.itemCode).map((l) => l.itemCode))
  const pick = left.filter((x) => (!x.l.supplierId || x.l.supplierId === ed.supplierId) && !have.has(x.l.itemCode))
  ed.lines = ed.lines.filter((l) => l.itemCode)
  for (const { l, base } of pick) {
    const pack = Number(l.packQty ?? 1)
    const usePack = l.unitType === 'PACK' && pack > 1 && Number.isInteger(base / pack)
    const item: StoreItem = { kind: ed.itemKind, code: l.itemCode, name: l.itemName, nameEn: l.itemNameEn, spec: l.spec, manufacturer: l.manufacturer,
      unit: l.unit, packUnit: l.packUnit, packQty: l.packQty, qtyDecimals: 4, status: 1 }
    ed.lines.push({ ...blankLine(), itemCode: l.itemCode, item, options: [item], unitType: usePack ? 'PACK' : 'BASE', qty: usePack ? base / pack : base,
      costPrice: l.estPrice == null ? null : l.unitType === 'PACK' && !usePack ? Math.round(Number(l.estPrice) / pack * 10000) / 10000 : Number(l.estPrice) })
  }
  ed.lines.push(blankLine())
  const skipped = left.length - pick.length
  ElMessage.success(t('store.planLinesAdded', { n: pick.length, skip: skipped }))
}

async function print() {
  const d = ed.doc
  if (!d) return
  const cost = Number(d.costAmount), retail = Number(d.retailAmount)
  await printDocument('STORE_IN', {
    doc: { docNo: d.docNo, storeName: d.storeName ?? '', supplierName: d.supplierName ?? '', invoiceNo: d.invoiceNo ?? '', invoiceDate: d.invoiceDate ?? '',
      reviewedAt: d.reviewedAt ? dateTime(d.reviewedAt).slice(0, 10) : '', itemCount: d.itemCount, costAmount: money(cost), retailAmount: money(retail),
      diffAmount: money(retail - cost), makerName: d.makerName ?? '', reviewerName: d.reviewerName ?? '' },
    rows: ed.detail.map((l) => ({ lineNo: l.lineNo, itemName: l.itemName, spec: l.spec ?? '', manufacturer: l.manufacturer ?? '', unit: unitOf(l),
      qty: num(Number(l.qty)), batchNo: l.batchNo, expiryDate: l.expiryDate ?? '', costPrice: price(l.costPrice), costAmount: money(l.costAmount),
      retailPrice: price(l.retailPrice), retailAmount: money(l.retailAmount) })),
  }, { bizId: d.id })
}

onMounted(async () => { await loadStores(); load() })
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" style="width: 140px" data-test="in-store">
          <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="ln(s)" />
        </el-select>
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 130px" data-test="in-status" @change="search">
          <el-option v-for="s in ['DRAFT', 'SUBMITTED', 'REVIEWED', 'CANCELLED']" :key="s" :value="s" :label="enumLabel('storeDocStatus', s)" />
        </el-select>
        <el-input v-model="q.keyword" :placeholder="t('store.inKeyword')" clearable style="width: 220px" @keyup.enter="search" />
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="search" />
        <el-button type="primary" @click="search">{{ t('common.search') }}</el-button>
        <el-badge v-if="pendingHere" :value="pendingHere" class="ml8">
          <el-button data-test="in-pending" @click="q.status = 'SUBMITTED'; search()">{{ t('store.pendingReview') }}</el-button>
        </el-badge>
        <span class="flex1" />
        <template v-if="canEdit && kinds.length">
          <el-select v-if="kinds.length > 1" v-model="kind" style="width: 100px">
            <el-option v-for="k in kinds" :key="k" :value="k" :label="enumLabel('storeKind', k)" />
          </el-select>
          <el-button type="primary" data-test="in-new" @click="openNew">{{ t('store.newIn') }}</el-button>
        </template>
      </div>
      <el-alert v-if="!stores.length" type="info" :closable="false" :title="t('store.noStore')" />
      <el-table v-loading="loading" :data="rows" border stripe data-test="in-table">
        <el-table-column :label="t('store.docNo')" width="140">
          <template #default="{ row }"><template v-if="row?.id"><el-link type="primary" data-test="in-open" @click="openDoc(row.id)">{{ row.docNo }}</el-link>
            <div v-if="row.planNo" class="muted">{{ t('store.planShort') }} {{ row.planNo }}</div></template></template>
        </el-table-column>
        <el-table-column :label="t('store.itemKind')" width="80">
          <template #default="{ row }">{{ row?.id ? enumLabel('storeKind', row.itemKind) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.supplier')" prop="supplierName" min-width="170" />
        <el-table-column :label="t('store.invoiceNo')" prop="invoiceNo" width="130" />
        <el-table-column :label="t('store.lineCount')" prop="itemCount" width="70" align="right" />
        <el-table-column :label="t('store.costAmount')" width="110" align="right">
          <template #default="{ row }">{{ row?.id ? money(row.costAmount) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.retailAmount')" width="110" align="right">
          <template #default="{ row }">{{ row?.id && row.status === 'REVIEWED' ? money(row.retailAmount) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="140">
          <template #default="{ row }">
            <template v-if="row?.id">
              <el-tag :type="DOC_TAG[row.status]" size="small" data-test="in-row-status">{{ enumLabel('storeDocStatus', row.status) }}</el-tag>
              <el-tooltip v-if="row.status === 'DRAFT' && row.rejectReason" :content="row.rejectReason">
                <el-tag type="danger" size="small" effect="plain" class="ml4">{{ t('store.rejected') }}</el-tag>
              </el-tooltip>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.maker')" prop="makerName" width="90" />
        <el-table-column :label="t('store.reviewer')" prop="reviewerName" width="90" />
        <el-table-column :label="t('common.createdAt')" width="150">
          <template #default="{ row }">{{ row?.id ? dateTime(row.createdAt) : '' }}</template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next"
                     :total="total" :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
    </div>

    <el-dialog v-model="ed.show" width="1280px" top="4vh" :close-on-click-modal="false" data-test="in-dialog"
               :title="ed.doc ? `${t('store.inDoc')} ${ed.doc.docNo}` : t('store.newIn')">
      <div v-if="ed.doc" class="doc-meta">
        <el-tag :type="DOC_TAG[ed.doc.status]" data-test="in-status-tag">{{ enumLabel('storeDocStatus', ed.doc.status) }}</el-tag>
        <span>{{ t('store.maker') }}：{{ ed.doc.makerName }}</span>
        <span v-if="ed.doc.submittedAt">{{ t('store.submittedAt') }}：{{ dateTime(ed.doc.submittedAt) }}</span>
        <span v-if="ed.doc.reviewerName">{{ t('store.reviewer') }}：{{ ed.doc.reviewerName }} {{ dateTime(ed.doc.reviewedAt) }}</span>
        <span v-if="ed.doc.cancelReason" class="danger">{{ t('store.cancelReason') }}：{{ ed.doc.cancelReason }}</span>
      </div>
      <el-alert v-if="ed.doc?.status === 'DRAFT' && ed.doc.rejectReason" type="error" :closable="false" class="mb8" data-test="in-reject-reason"
                :title="t('store.rejectedWith', { reason: ed.doc.rejectReason })" />
      <el-alert v-if="ed.doc?.status === 'SUBMITTED' && canReview && ed.doc.mine" type="info" :closable="false" class="mb8" :title="t('store.selfReviewHint')" />

      <el-form :disabled="!editable" label-width="110px" class="head-form">
        <el-form-item :label="t('store.fromPlan')">
          <el-select v-if="editable" :model-value="ed.planId" clearable filterable style="width: 200px" :placeholder="t('store.fromPlanPh')" data-test="in-plan"
                     @change="pickPlan">
            <el-option v-for="p in ed.plans" :key="p.id" :value="p.id" :label="p.planNo">
              <span>{{ p.planNo }}</span><span class="muted ml4">{{ p.itemCount }} · {{ money(p.estAmount) }}</span>
            </el-option>
          </el-select>
          <span v-else data-test="in-plan-no">{{ ed.planNo || '—' }}</span>
        </el-form-item>
        <el-form-item :label="t('store.supplier')" required>
          <el-select v-model="ed.supplierId" filterable remote :remote-method="searchSupplier" style="width: 300px" data-test="in-supplier">
            <el-option v-for="s in ed.suppliers" :key="s.id" :value="s.id" :label="s.name">
              <span>{{ s.code }} {{ s.name }}</span>
              <el-tag v-if="s.licenseState !== 'OK'" :type="LICENSE_TAG[s.licenseState]" size="small" class="ml4">{{ enumLabel('licenseState', s.licenseState) }}</el-tag>
            </el-option>
          </el-select>
          <el-tag v-if="editable && supplier && supplier.licenseState !== 'OK'" :type="LICENSE_TAG[supplier.licenseState]" class="ml4" data-test="in-supplier-license">
            {{ t('store.licenseWarn', { state: enumLabel('licenseState', supplier.licenseState), date: supplier.licenseExpiry ?? '-' }) }}</el-tag>
        </el-form-item>
        <el-form-item :label="t('store.invoiceNo')"><el-input v-model="ed.invoiceNo" maxlength="50" style="width: 180px" data-test="in-invoice" /></el-form-item>
        <el-form-item :label="t('store.invoiceDate')">
          <el-date-picker v-model="ed.invoiceDate" type="date" value-format="YYYY-MM-DD" :disabled-date="noFuture" style="width: 150px" /></el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="ed.remark" maxlength="200" style="width: 260px" /></el-form-item>
      </el-form>

      <!-- 编辑态 -->
      <el-table v-if="editable" :data="ed.lines" border size="small" max-height="460" row-key="key" data-test="in-lines">
        <el-table-column type="index" width="40" />
        <el-table-column :label="t('store.item')" min-width="250">
          <template #default="{ row }">
            <el-select v-if="row" :model-value="row.itemCode" filterable remote :remote-method="(k: string) => searchItem(row, k)" style="width: 100%"
                       :placeholder="t('store.itemSearch')" data-test="in-item" @change="(c: string) => pickItem(row, c)">
              <el-option v-for="o in row.options" :key="o.code" :value="o.code" :label="`${o.name} ${o.spec ?? ''}`">
                <span>{{ o.name }}</span> <span class="muted">{{ o.spec }} {{ o.manufacturer }}</span>
              </el-option>
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.unit')" width="130">
          <template #default="{ row }">
            <el-select v-if="row?.item" v-model="row.unitType" style="width: 100%" data-test="in-unit">
              <el-option v-if="hasPack(row.item)" value="PACK" :label="`${row.item.packUnit}（×${num(Number(row.item.packQty))}）`" />
              <el-option value="BASE" :label="row.item.unit ?? ''" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.qty')" width="110">
          <template #default="{ row }"><el-input-number v-if="row" v-model="row.qty" :min="0" :controls="false" style="width: 100%" data-test="in-qty" /></template>
        </el-table-column>
        <el-table-column :label="t('store.costPrice')" width="110">
          <template #default="{ row }"><el-input-number v-if="row" v-model="row.costPrice" :min="0" :precision="4" :controls="false" style="width: 100%" data-test="in-cost" /></template>
        </el-table-column>
        <el-table-column :label="t('store.batchNo')" width="130">
          <template #default="{ row }"><el-input v-if="row" v-model="row.batchNo" maxlength="40" data-test="in-batch" /></template>
        </el-table-column>
        <el-table-column :label="t('store.produceDate')" width="140">
          <template #default="{ row }"><el-date-picker v-if="row" v-model="row.produceDate" type="date" value-format="YYYY-MM-DD" :disabled-date="noFuture" style="width: 100%" /></template>
        </el-table-column>
        <el-table-column :label="t('store.expiryDate')" width="140">
          <template #default="{ row }"><el-date-picker v-if="row" v-model="row.expiryDate" type="date" value-format="YYYY-MM-DD" :disabled-date="noPast" style="width: 100%" data-test="in-expiry" /></template>
        </el-table-column>
        <el-table-column :label="t('store.costAmount')" width="100" align="right">
          <template #default="{ row }">{{ row?.itemCode ? money(lineAmount(row)) : '' }}</template>
        </el-table-column>
        <el-table-column width="56">
          <template #default="{ row, $index }">
            <el-button v-if="row?.itemCode" link type="danger" @click="ed.lines.splice($index, 1)">{{ t('common.delete') }}</el-button>
          </template>
        </el-table-column>
      </el-table>

      <!-- 查看态 -->
      <el-table v-else :data="ed.detail" border size="small" max-height="460" data-test="in-detail">
        <el-table-column :label="'#'" prop="lineNo" width="40" />
        <el-table-column :label="t('store.item')" min-width="220">
          <template #default="{ row }">
            <template v-if="row?.id"><div>{{ row.itemName }}</div><div class="muted">{{ row.spec }} {{ row.manufacturer }}</div></template>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.qty')" width="110" align="right">
          <template #default="{ row }">{{ row?.id ? `${num(Number(row.qty))}${unitOf(row)}` : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.baseQty')" width="100" align="right">
          <template #default="{ row }">{{ row?.id ? `${num(Number(row.baseQty))}${row.unit ?? ''}` : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.batchNo')" prop="batchNo" width="120" />
        <el-table-column :label="t('store.expiryDate')" width="150">
          <template #default="{ row }">
            <template v-if="row?.id">
              {{ row.expiryDate ?? '' }}
              <el-tag v-if="row.expiryState === 'NEAR' || row.expiryState === 'EXPIRED'" :type="EXPIRY_TAG[row.expiryState]" size="small" data-test="in-near">
                {{ enumLabel('expiryState', row.expiryState) }}</el-tag>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.costPrice')" width="100" align="right">
          <template #default="{ row }">{{ row?.id ? price(row.costPrice) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.costAmount')" width="100" align="right">
          <template #default="{ row }">{{ row?.id ? money(row.costAmount) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.retailPrice')" width="100" align="right">
          <template #default="{ row }">{{ row?.id ? price(row.retailPrice) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.retailAmount')" width="100" align="right">
          <template #default="{ row }">{{ row?.id ? money(row.retailAmount) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.warnings')" width="140">
          <template #default="{ row }">
            <template v-if="row?.id">
              <el-tag v-if="row.noPrice" type="warning" size="small" data-test="in-noprice">{{ t('store.noPrice') }}</el-tag>
              <el-tag v-if="row.priceAbove" type="danger" size="small" data-test="in-above">{{ t('store.priceAbove') }}</el-tag>
            </template>
          </template>
        </el-table-column>
      </el-table>

      <!-- 编辑态里已保存过的行也提示近效期 / 进价高于零售价 -->
      <div v-if="editable && ed.detail.some((l) => l.priceAbove || l.noPrice || l.expiryState === 'NEAR')" class="warn-list" data-test="in-warns">
        <div v-for="l in ed.detail.filter((x) => x.priceAbove || x.noPrice || x.expiryState === 'NEAR')" :key="l.id">
          ⚠ {{ l.itemName }}（{{ l.batchNo }}）：
          <span v-if="l.expiryState === 'NEAR'">{{ t('store.nearExpiryOn', { date: l.expiryDate }) }} </span>
          <span v-if="l.priceAbove">{{ t('store.priceAboveDetail', { cost: price(l.baseCost, 6), retail: price(l.retailPrice) }) }} </span>
          <span v-if="l.noPrice">{{ t('store.noPrice') }}</span>
        </div>
      </div>

      <div class="totals" data-test="in-totals">
        <span>{{ t('store.lineCount') }}：{{ editable ? ed.lines.filter((l) => l.itemCode).length : ed.detail.length }}</span>
        <span>{{ t('store.costAmount') }}：<b>{{ money(editable ? editTotal : ed.doc?.costAmount) }}</b></span>
        <template v-if="ed.doc && !editable">
          <span>{{ t('store.retailAmount') }}：<b>{{ money(ed.doc.retailAmount) }}</b></span>
          <span>{{ t('store.diffAmount') }}：<b>{{ money(Number(ed.doc.retailAmount) - Number(ed.doc.costAmount)) }}</b></span>
          <span v-if="ed.doc.status !== 'REVIEWED'" class="muted">{{ t('store.retailPreview') }}</span>
        </template>
      </div>

      <template #footer>
        <el-button @click="ed.show = false">{{ t('common.close') }}</el-button>
        <template v-if="editable">
          <el-button v-if="ed.doc" type="danger" plain :loading="ed.busy" data-test="in-cancel" @click="act('cancel')">{{ t('common.void') }}</el-button>
          <el-button :loading="ed.busy" data-test="in-save" @click="save(false)">{{ t('store.saveDraft') }}</el-button>
          <el-button type="primary" :loading="ed.busy" data-test="in-submit" @click="save(true)">{{ t('store.saveSubmit') }}</el-button>
        </template>
        <template v-else-if="ed.doc">
          <el-button v-if="ed.doc.status === 'SUBMITTED' && ed.doc.mine && canEdit" :loading="ed.busy" data-test="in-withdraw" @click="act('withdraw')">
            {{ t('store.withdraw') }}</el-button>
          <template v-if="ed.doc.status === 'SUBMITTED' && canReview && !ed.doc.mine">
            <el-button type="danger" plain :loading="ed.busy" data-test="in-reject" @click="act('reject')">{{ t('store.reject') }}</el-button>
            <el-button type="success" :loading="ed.busy" data-test="in-review" @click="act('review')">{{ t('store.approve') }}</el-button>
          </template>
          <el-button v-if="ed.doc.status === 'REVIEWED'" data-test="in-print" @click="print">{{ t('common.print') }}</el-button>
        </template>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.pager { margin-top: 12px; justify-content: flex-end; }
.ml4 { margin-left: 4px; }
.ml8 { margin-left: 8px; }
.mb8 { margin-bottom: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.danger { color: var(--el-color-danger); }
.doc-meta { display: flex; gap: 16px; align-items: center; margin-bottom: 10px; color: var(--el-text-color-regular); }
.head-form { display: flex; flex-wrap: wrap; }
.head-form :deep(.el-form-item) { margin-right: 12px; margin-bottom: 10px; }
.totals { display: flex; gap: 24px; justify-content: flex-end; margin-top: 10px; }
.warn-list { margin-top: 8px; color: var(--el-color-warning-dark-2); font-size: 13px; line-height: 1.7; }
</style>
