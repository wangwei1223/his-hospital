<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { storeApi } from '@/api'
import type { PlanSuggest, StoreItem, StoreKind, StorePlan, StorePlanDetail, StorePlanLine, Supplier } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { printDocument } from '@/print'
import { num } from '@/views/opd/clinic/useClinic'
import { qtyText } from '@/views/pharmacy/usePharmacy'
import { PLAN_TAG, money, price, unitOfLine } from './useStore'

/** 采购计划：制单（可按库存下限生成建议）→ 提交 → 审核 → 入库单引用 → 到齐（或手工关闭）。 */
const props = defineProps<{ storeId: string; kind: StoreKind; canEdit: boolean; canReview: boolean }>()
const emit = defineEmits<{ changed: [] }>()
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()

interface EdLine { key: number; itemCode: string; item?: StoreItem; options: StoreItem[]; unitType: 'PACK' | 'BASE'; qty: number | null
  estPrice: number | null; supplierId: string; remark: string; ref?: Partial<PlanSuggest> }
let seq = 0
const blank = (): EdLine => ({ key: ++seq, itemCode: '', options: [], unitType: 'PACK', qty: null, estPrice: null, supplierId: '', remark: '' })
const ed = reactive({ show: false, busy: false, itemKind: props.kind as StoreKind, remark: '', lines: [] as EdLine[], suppliers: [] as Supplier[] })
const cur = ref<StorePlanDetail | null>(null)
const plan = computed<StorePlan | undefined>(() => cur.value?.plan)
const editable = computed(() => props.canEdit && (!plan.value || plan.value.status === 'DRAFT'))

const hasPack = (i?: { packUnit?: string | null; packQty?: number | string | null; unit?: string | null }) =>
  !!i?.packUnit && Number(i.packQty ?? 1) > 1 && i.packUnit !== i.unit
async function searchItem(l: EdLine, kw: string) { if (kw?.trim()) l.options = await storeApi.items(ed.itemKind, kw.trim()) }
async function searchSupplier(kw: string) { ed.suppliers = await storeApi.supplierOptions(ed.itemKind, kw?.trim() || undefined) }
function pickItem(l: EdLine, code: string) {
  l.item = l.options.find((o) => o.code === code)
  l.itemCode = code
  l.unitType = hasPack(l.item) ? 'PACK' : 'BASE'
  if (ed.lines[ed.lines.length - 1]?.itemCode) ed.lines.push(blank())
}
const lineAmount = (l: EdLine) => (l.qty && l.estPrice != null ? Math.round(l.qty * l.estPrice * 100) / 100 : 0)
const editTotal = computed(() => ed.lines.reduce((s, l) => s + lineAmount(l), 0))
const unitOf = (l: EdLine) => (l.unitType === 'PACK' ? (l.item?.packUnit ?? '') : (l.item?.unit ?? ''))
const refQty = (v: number | string | null | undefined, l: { item?: StoreItem; unit?: string | null; packQty?: number | string | null; packUnit?: string | null }) =>
  v == null ? '' : qtyText(v, l.item?.unit ?? l.unit, l.item?.packQty ?? l.packQty, l.item?.packUnit ?? l.packUnit)

function ensureSupplier(id?: string | null, name?: string | null) {
  if (id && !ed.suppliers.some((s) => s.id === id)) ed.suppliers.push({ id, code: '', name: name ?? '', kind: ed.itemKind, licenseState: 'OK', status: 1, version: 0 })
}

async function openNew(withSuggest = false) {
  cur.value = null
  Object.assign(ed, { show: true, busy: false, itemKind: props.kind, remark: '', lines: [blank()] })
  await searchSupplier('')
  if (withSuggest) await suggest()
}
async function open(id: string) {
  apply(await storeApi.plan(id))
  ed.show = true
  if (editable.value) await searchSupplier('')
}
function apply(d: StorePlanDetail) {
  cur.value = d
  Object.assign(ed, { itemKind: d.plan.itemKind, remark: d.plan.remark ?? '' })
  d.lines.forEach((l) => ensureSupplier(l.supplierId, l.supplierName))
  ed.lines = d.lines.map((v) => {
    const item: StoreItem = { kind: d.plan.itemKind, code: v.itemCode, name: v.itemName, nameEn: v.itemNameEn, spec: v.spec, manufacturer: v.manufacturer,
      unit: v.unit, packUnit: v.packUnit, packQty: v.packQty, qtyDecimals: 4, status: 1 }
    return { key: ++seq, itemCode: v.itemCode, item, options: [item], unitType: v.unitType, qty: Number(v.qty), estPrice: v.estPrice == null ? null : Number(v.estPrice),
      supplierId: v.supplierId ?? '', remark: v.remark ?? '', ref: { stockQty: v.stockQty ?? 0, onOrderQty: v.onOrderQty ?? 0, demandQty: v.demandQty ?? 0,
        lowLimit: v.lowLimit, highLimit: v.highLimit } }
  })
  if (editable.value) ed.lines.push(blank())
}

/** 按库存下限生成建议：已在计划中的品种不重复加入。 */
async function suggest() {
  const rows = await storeApi.suggest(props.storeId, ed.itemKind)
  if (!rows.length) return ElMessage.info(t('store.noSuggest'))
  const have = new Set(ed.lines.filter((l) => l.itemCode).map((l) => l.itemCode))
  const add = rows.filter((r) => !have.has(r.itemCode))
  ed.lines = ed.lines.filter((l) => l.itemCode)
  for (const r of add) {
    ensureSupplier(r.supplierId, r.supplierName)
    const item: StoreItem = { kind: ed.itemKind, code: r.itemCode, name: r.itemName, nameEn: r.itemNameEn, spec: r.spec, manufacturer: r.manufacturer,
      unit: r.unit, packUnit: r.packUnit, packQty: r.packQty, qtyDecimals: 4, status: 1 }
    ed.lines.push({ key: ++seq, itemCode: r.itemCode, item, options: [item], unitType: r.unitType, qty: Number(r.qty),
      estPrice: r.estPrice == null ? null : Number(r.estPrice), supplierId: r.supplierId ?? '', remark: '', ref: r })
  }
  ed.lines.push(blank())
  ElMessage.success(t('store.suggestAdded', { n: add.length, skip: rows.length - add.length }))
}

async function save(thenSubmit = false) {
  const lines = ed.lines.filter((l) => l.itemCode)
  if (!lines.length) return ElMessage.warning(t('store.linesEmpty'))
  const bad = lines.find((l) => !l.qty)
  if (bad) return ElMessage.warning(t('store.lineIncomplete', { name: bad.item?.name ?? bad.itemCode }))
  const f = { storeId: props.storeId, itemKind: ed.itemKind, remark: ed.remark.trim() || null,
    lines: lines.map((l) => ({ itemCode: l.itemCode, unitType: l.unitType, qty: l.qty!, estPrice: l.estPrice, supplierId: l.supplierId || null, remark: l.remark || null })) }
  ed.busy = true
  try {
    let d = plan.value ? await storeApi.updatePlan(plan.value.id, f) : await storeApi.createPlan(f)
    apply(d)
    if (thenSubmit) {
      d = await storeApi.planAct(d.plan.id, 'submit')
      apply(d)
      ElMessage.success(t('store.planDone.submit', { no: d.plan.planNo }))
    } else ElMessage.success(t('store.planSaved', { no: d.plan.planNo }))
    emit('changed')
  } finally { ed.busy = false }
}

async function act(a: 'submit' | 'withdraw' | 'review' | 'cancel' | 'reject' | 'close') {
  const p = plan.value
  if (!p) return
  let reason = ''
  if (a === 'cancel' || a === 'reject' || a === 'close') {
    const msg = a === 'reject' ? 'store.rejectPrompt' : a === 'close' ? 'store.closePlanPrompt' : 'store.cancelPrompt'
    const r = await ElMessageBox.prompt(t(msg), t('common.confirmTitle'), {
      inputValidator: (v) => !!v?.trim() || t('common.required', { field: t('common.reason') }), inputPlaceholder: t('common.reason') })
    reason = r.value.trim()
  } else if (a === 'review') {
    await ElMessageBox.confirm(t('store.planReviewConfirm', { no: p.planNo, n: p.itemCount, amount: money(p.estAmount) }), t('common.confirmTitle'))
  }
  ed.busy = true
  try {
    const d = a === 'cancel' || a === 'reject' || a === 'close' ? await storeApi.planReason(p.id, a, reason) : await storeApi.planAct(p.id, a)
    apply(d)
    ElMessage.success(t(`store.planDone.${a}`, { no: d.plan.planNo }))
    emit('changed')
  } finally { ed.busy = false }
}

const receivedText = (l: StorePlanLine) => qtyText(l.receivedQty, l.unit, l.packQty, l.packUnit)
const fullyIn = (l: StorePlanLine) => Number(l.receivedQty) >= Number(l.baseQty)

async function print() {
  const d = cur.value
  if (!d) return
  await printDocument('STORE_PLAN', {
    doc: { title: t('store.planTitle'), planNo: d.plan.planNo, storeName: d.plan.storeName ?? '', status: enumLabel('planStatus', d.plan.status),
      date: (d.plan.reviewedAt ?? d.plan.createdAt).slice(0, 10), itemCount: d.plan.itemCount, estAmount: money(d.plan.estAmount), remark: d.plan.remark ?? '',
      makerName: d.plan.makerName ?? '', reviewerName: d.plan.reviewerName ?? '' },
    rows: d.lines.map((l) => ({ lineNo: l.lineNo, itemName: l.itemName, spec: l.spec ?? '', manufacturer: l.manufacturer ?? '', unit: unitOfLine(l),
      qty: num(l.qty), estPrice: price(l.estPrice), estAmount: money(l.estAmount), supplierName: l.supplierName ?? '', remark: l.remark ?? '' })),
  }, { bizId: d.plan.id })
}

defineExpose({ openNew, open })
</script>

<template>
  <el-dialog v-model="ed.show" width="1320px" top="4vh" :close-on-click-modal="false" data-test="plan-dialog">
    <template #header>
      <span class="dtitle">{{ plan ? `${t('store.planTitle')} ${plan.planNo}` : t('store.newPlan') }}</span>
      <el-tag v-if="plan" :type="PLAN_TAG[plan.status]" class="ml4" data-test="plan-status-tag">{{ enumLabel('planStatus', plan.status) }}</el-tag>
      <span v-if="plan" class="muted ml8">{{ t('store.maker') }} {{ plan.makerName }} · {{ dateTime(plan.createdAt) }}
        <template v-if="plan.reviewerName"> · {{ t('store.reviewer') }} {{ plan.reviewerName }} {{ dateTime(plan.reviewedAt) }}</template></span>
    </template>
    <el-alert v-if="plan?.status === 'DRAFT' && plan.rejectReason" type="error" :closable="false" class="mb8" :title="t('store.rejectedWith', { reason: plan.rejectReason })" />
    <el-alert v-if="plan?.status === 'CLOSED'" type="info" :closable="false" class="mb8" :title="t('store.planClosedWith', { name: plan.closedName, reason: plan.closeReason })" />
    <div class="toolbar">
      <span>{{ t('common.remarks') }}</span>
      <el-input v-if="editable" v-model="ed.remark" maxlength="200" style="width: 420px" data-test="plan-remark" />
      <span v-else>{{ plan?.remark }}</span>
      <span class="flex1" />
      <el-button v-if="editable" type="primary" plain icon="MagicStick" data-test="plan-suggest" @click="suggest">{{ t('store.suggestBtn') }}</el-button>
    </div>
    <div v-if="editable" class="hint mb8">{{ t('store.suggestHint') }}</div>

    <el-table v-if="editable" :data="ed.lines" border size="small" max-height="52vh" row-key="key" data-test="plan-lines">
      <el-table-column :label="t('store.item')" min-width="230">
        <template #default="{ row }">
          <el-select v-if="row" :model-value="row.itemCode" filterable remote :remote-method="(k: string) => searchItem(row, k)" style="width: 100%"
                     :placeholder="t('store.itemSearch')" data-test="plan-item" @change="(c: string) => pickItem(row, c)">
            <el-option v-for="o in row.options" :key="o.code" :value="o.code" :label="`${o.name} ${o.spec ?? ''}`" />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column :label="t('store.planRef')" min-width="190">
        <template #default="{ row }">
          <div v-if="row?.ref" class="ref" data-test="plan-ref">
            <span>{{ t('store.refStock') }} {{ refQty(row.ref.stockQty, row) }}</span>
            <span v-if="Number(row.ref.onOrderQty)">{{ t('store.refOnOrder') }} {{ refQty(row.ref.onOrderQty, row) }}</span>
            <span v-if="Number(row.ref.demandQty)">{{ t('store.refDemand') }} {{ refQty(row.ref.demandQty, row) }}</span>
            <span v-if="row.ref.lowLimit != null">{{ t('store.refLimit') }} {{ num(row.ref.lowLimit) }}～{{ row.ref.highLimit == null ? '' : num(row.ref.highLimit) }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column :label="t('store.unit')" width="86">
        <template #default="{ row }">
          <el-select v-if="row?.item" v-model="row.unitType" style="width: 100%">
            <el-option v-if="hasPack(row.item)" value="PACK" :label="row.item.packUnit" />
            <el-option value="BASE" :label="row.item.unit" />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column :label="t('store.qty')" width="100">
        <template #default="{ row }"><el-input-number v-if="row" v-model="row.qty" :min="0" :controls="false" style="width: 100%" data-test="plan-qty" /></template>
      </el-table-column>
      <el-table-column :label="t('store.estPrice')" width="110">
        <template #default="{ row }"><el-input-number v-if="row" v-model="row.estPrice" :min="0" :precision="4" :controls="false" style="width: 100%" data-test="plan-price" /></template>
      </el-table-column>
      <el-table-column :label="t('store.estAmount')" width="96" align="right"><template #default="{ row }">{{ row?.itemCode ? money(lineAmount(row)) : '' }}</template></el-table-column>
      <el-table-column :label="t('store.supplier')" min-width="180">
        <template #default="{ row }">
          <el-select v-if="row" v-model="row.supplierId" filterable remote clearable :remote-method="searchSupplier" style="width: 100%" data-test="plan-supplier">
            <el-option v-for="s in ed.suppliers" :key="s.id" :value="s.id" :label="s.name" />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column :label="t('common.remarks')" width="120"><template #default="{ row }"><el-input v-if="row" v-model="row.remark" maxlength="200" /></template></el-table-column>
      <el-table-column width="50">
        <template #default="{ row, $index }">
          <el-button v-if="row?.itemCode" link type="danger" icon="Delete" @click="ed.lines.splice($index, 1)" />
        </template>
      </el-table-column>
    </el-table>

    <el-table v-else-if="cur" :data="cur.lines" border size="small" max-height="52vh" data-test="plan-detail">
      <el-table-column prop="lineNo" width="50" align="center" />
      <el-table-column :label="t('store.item')" min-width="210">
        <template #default="{ row }"><template v-if="row?.id"><div>{{ row.itemName }}</div><div class="muted">{{ row.spec }} {{ row.manufacturer }}</div></template></template>
      </el-table-column>
      <el-table-column :label="t('store.qty')" width="110" align="right"><template #default="{ row }">{{ row?.id ? `${num(row.qty)}${unitOfLine(row)}` : '' }}</template></el-table-column>
      <el-table-column :label="t('store.estPrice')" width="90" align="right"><template #default="{ row }">{{ row?.id ? price(row.estPrice) : '' }}</template></el-table-column>
      <el-table-column :label="t('store.estAmount')" width="96" align="right"><template #default="{ row }">{{ row?.id ? money(row.estAmount) : '' }}</template></el-table-column>
      <el-table-column :label="t('store.supplier')" prop="supplierName" min-width="160" />
      <el-table-column :label="t('store.planRef')" min-width="170">
        <template #default="{ row }">
          <div v-if="row?.id" class="ref">
            <span>{{ t('store.refStock') }} {{ refQty(row.stockQty, row) }}</span>
            <span v-if="row.lowLimit != null">{{ t('store.refLimit') }} {{ num(row.lowLimit) }}～{{ row.highLimit == null ? '' : num(row.highLimit) }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column v-if="plan && ['REVIEWED', 'DONE', 'CLOSED'].includes(plan.status)" :label="t('store.received')" width="130" align="right">
        <template #default="{ row }">
          <template v-if="row?.id">
            <span :class="{ ok: fullyIn(row) }" data-test="plan-received">{{ receivedText(row) }}</span>
            <div v-if="Number(row.inProgressQty)" class="muted">{{ t('store.inProgress') }} {{ qtyText(row.inProgressQty, row.unit, row.packQty, row.packUnit) }}</div>
          </template>
        </template>
      </el-table-column>
      <el-table-column :label="t('common.remarks')" prop="remark" min-width="100" />
    </el-table>

    <div v-if="cur?.inDocs.length" class="docs" data-test="plan-indocs">
      <b>{{ t('store.planInDocs') }}</b>
      <span v-for="d in cur.inDocs" :key="d.id" class="doc">{{ d.docNo }} {{ d.supplierName }} · {{ enumLabel('storeDocStatus', d.status) }}</span>
    </div>
    <div class="totals">
      {{ t('store.lineCount') }} <b>{{ editable ? ed.lines.filter((l) => l.itemCode).length : plan?.itemCount }}</b>
      · {{ t('store.estAmount') }} <b data-test="plan-total">{{ money(editable ? editTotal : plan?.estAmount) }}</b>
    </div>

    <template #footer>
      <el-button v-if="plan" icon="Printer" data-test="plan-print" @click="print">{{ t('common.print') }}</el-button>
      <span class="flex1" />
      <template v-if="editable">
        <el-button v-if="plan" type="danger" plain :loading="ed.busy" data-test="plan-cancel" @click="act('cancel')">{{ t('common.void') }}</el-button>
        <el-button :loading="ed.busy" data-test="plan-save" @click="save(false)">{{ t('store.saveDraft') }}</el-button>
        <el-button type="primary" :loading="ed.busy" data-test="plan-submit" @click="save(true)">{{ t('store.saveSubmit') }}</el-button>
      </template>
      <template v-else-if="plan">
        <el-button v-if="canEdit && plan.status === 'SUBMITTED' && plan.mine" :loading="ed.busy" data-test="plan-withdraw" @click="act('withdraw')">{{ t('store.withdraw') }}</el-button>
        <template v-if="canReview && plan.status === 'SUBMITTED' && !plan.mine">
          <el-button type="danger" plain :loading="ed.busy" data-test="plan-reject" @click="act('reject')">{{ t('store.reject') }}</el-button>
          <el-button type="success" :loading="ed.busy" data-test="plan-review" @click="act('review')">{{ t('store.approve') }}</el-button>
        </template>
        <span v-if="canReview && plan.status === 'SUBMITTED' && plan.mine" class="muted">{{ t('store.selfReviewHint') }}</span>
        <el-button v-if="canEdit && plan.status === 'REVIEWED'" :loading="ed.busy" data-test="plan-close" @click="act('close')">{{ t('store.closePlan') }}</el-button>
      </template>
      <el-button @click="ed.show = false">{{ t('common.close') }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 8px; }
.flex1 { flex: 1; }
.ml4 { margin-left: 6px; }
.ml8 { margin-left: 10px; }
.mb8 { margin-bottom: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.dtitle { font-size: 16px; font-weight: 600; }
.ref { display: flex; flex-wrap: wrap; gap: 0 10px; font-size: 12px; color: var(--el-text-color-secondary); }
.ok { color: var(--el-color-success); font-weight: 600; }
.docs { margin-top: 8px; font-size: 13px; display: flex; flex-wrap: wrap; gap: 4px 14px; }
.totals { margin-top: 8px; text-align: right; }
:deep(.el-dialog__footer) { display: flex; gap: 8px; align-items: center; }
</style>
