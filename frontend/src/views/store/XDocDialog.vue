<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { deptMaterialApi, orgApi, storeApi } from '@/api'
import type { Dept, DeptOption, LotDocForm, StoreKind, StoreLot, StoreXDetail, StoreXDoc, StoreXLine, Supplier } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { num } from '@/views/opd/clinic/useClinic'
import XDocLines from './XDocLines.vue'
import { printXDoc } from './printXDoc'
import { EXPIRY_TAG, LICENSE_TAG, XDOC_TAG, batchText, money } from './useStore'

/** 按批次出库的库房单据：药房出库（OUT）、科室领用出库（DOUT）、退供应商（SRET）、报损（LOSS）。新建、编辑、查看、提交、审核共用。 */
const props = defineProps<{ docType: 'OUT' | 'DOUT' | 'SRET' | 'LOSS'; storeId: string; kind: StoreKind; canEdit: boolean; canReview: boolean }>()
const emit = defineEmits<{ changed: [] }>()
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const dict = useDictStore()

/** 有收货方（药房 / 科室）、只能出可用批次的出库类单据。 */
const isOut = computed(() => props.docType === 'OUT' || props.docType === 'DOUT')
const isDept = computed(() => props.docType === 'DOUT')
const api = {
  get: (id: string) => (isDept.value ? deptMaterialApi.doc(id) : isOut.value ? storeApi.outDoc(id) : storeApi.writeoff(id)),
  create: (f: LotDocForm) => (isDept.value ? deptMaterialApi.createOut(f) : isOut.value ? storeApi.createOut(f) : storeApi.createWriteoff(props.docType, f)),
  update: (id: string, f: LotDocForm) => (isDept.value ? deptMaterialApi.updateOut(id, f) : isOut.value ? storeApi.updateOut(id, f) : storeApi.updateWriteoff(id, f)),
  act: (id: string, a: 'submit' | 'withdraw' | 'review') =>
    (isDept.value ? deptMaterialApi.outAct(id, a) : isOut.value ? storeApi.outAct(id, a) : storeApi.writeoffAct(id, a)),
  reason: (id: string, a: 'cancel' | 'reject', r: string) =>
    (isDept.value ? deptMaterialApi.outReason(id, a, r) : isOut.value ? storeApi.outReason(id, a, r) : storeApi.writeoffReason(id, a, r)),
}

interface EdLine { key: number; stockId: string; lot?: StoreLot; options: StoreLot[]; unitType: 'PACK' | 'BASE'; qty: number | null
  reqItemId?: string | null; remark: string }
let seq = 0
const blankLine = (): EdLine => ({ key: ++seq, stockId: '', options: [], unitType: 'BASE', qty: null, remark: '' })
const ed = reactive({ show: false, busy: false, id: '', doc: undefined as StoreXDoc | undefined, itemKind: props.kind, targetDeptId: '',
  supplierId: '', reasonCode: '', remark: '', lines: [] as EdLine[], detail: [] as StoreXLine[], suppliers: [] as Supplier[] })
const pharmacies = ref<Dept[]>([])
const consumers = ref<DeptOption[]>([])
/** 收货方候选：药房出库选药房，科室领用选临床 / 病区 / 医技科室。 */
const targets = computed<{ id: string; label: string }[]>(() => isDept.value
  ? consumers.value.map((d) => ({ id: d.id, label: `${d.code} ${ln(d)}` }))
  : pharmacies.value.map((p) => ({ id: p.id!, label: ln(p) })))
const editable = computed(() => props.canEdit && (!ed.doc || ed.doc.status === 'DRAFT'))
const fromReq = computed(() => !!ed.doc?.reqId)
const reasons = computed(() => (dict.items.STO_LOSS_REASON ?? []).filter((i) => i.status === 1))
const reasonLabel = (code?: string | null) => { const i = reasons.value.find((r) => r.itemCode === code); return i ? ln(i) : (code ?? '') }
const supplier = computed(() => ed.suppliers.find((s) => s.id === ed.supplierId))

const hasPack = (i?: { packUnit?: string | null; packQty?: number | string | null; unit?: string | null }) =>
  !!i?.packUnit && Number(i.packQty ?? 1) > 1 && i.packUnit !== i.unit
const baseQty = (l: EdLine) => (l.qty ?? 0) * (l.unitType === 'PACK' ? Number(l.lot?.packQty ?? 1) : 1)
const over = (l: EdLine) => !!l.lot && baseQty(l) > Number(l.lot.qty)
const lineCost = (l: EdLine) => (l.lot ? Math.round(baseQty(l) * Number(l.lot.costPrice) * 100) / 100 : 0)
const editTotal = computed(() => ed.lines.reduce((s, l) => s + lineCost(l), 0))
const lotLabel = (o: StoreLot) => `${o.itemName} ${o.spec ?? ''} · ${batchText(o.batchNo, t('pharmacy.initBatch'))}`

async function searchLot(l: EdLine, kw: string) {
  if (props.docType === 'SRET' && !ed.supplierId) { ElMessage.warning(t('store.pickSupplier')); return }
  l.options = await storeApi.lotOptions({ storeId: props.storeId, kind: ed.itemKind, keyword: kw?.trim() || undefined,
    supplierId: props.docType === 'SRET' ? ed.supplierId : undefined, usable: isOut.value })
}
function pickLot(l: EdLine, id: string) {
  l.lot = l.options.find((o) => o.id === id)
  l.stockId = id
  l.unitType = 'BASE'
  if (ed.lines[ed.lines.length - 1]?.stockId) ed.lines.push(blankLine())
}
async function searchSupplier(kw: string) { ed.suppliers = await storeApi.supplierOptions(ed.itemKind, kw?.trim() || undefined) }
function supplierChanged() {   // 换供应商后清掉不属于它的批次
  ed.lines = [blankLine()]
}

async function prepare() {
  if (props.docType === 'OUT' && !pharmacies.value.length) pharmacies.value = await orgApi.depts({ unitType: 'PHARMACY', activeOnly: true })
  if (isDept.value && !consumers.value.length) consumers.value = await deptMaterialApi.consumers()
  if (props.docType === 'LOSS') await dict.load(['STO_LOSS_REASON'])
  if (props.docType === 'SRET' && editable.value) await searchSupplier('')
}
async function openNew() {
  Object.assign(ed, { show: true, id: '', doc: undefined, itemKind: props.kind, targetDeptId: '', supplierId: '', reasonCode: '', remark: '',
    lines: [blankLine()], detail: [] })
  await prepare()
}
async function open(id: string) { show(await api.get(id)) }
async function show(d: StoreXDetail) {
  apply(d)
  ed.show = true
  await prepare()
}
function apply(d: StoreXDetail) {
  const doc = d.doc
  Object.assign(ed, { id: doc.id, doc, itemKind: doc.itemKind, targetDeptId: doc.targetDeptId ?? '', supplierId: doc.supplierId ?? '',
    reasonCode: doc.reasonCode ?? '', remark: doc.remark ?? '', detail: d.lines })
  if (doc.supplierId && !ed.suppliers.some((s) => s.id === doc.supplierId))
    ed.suppliers = [{ id: doc.supplierId, code: '', name: doc.supplierName ?? '', kind: doc.itemKind, licenseState: 'OK', status: 1, version: 0 }]
  ed.lines = d.lines.map((v) => {
    const lot: StoreLot = { id: v.stockId ?? '', itemCode: v.itemCode, itemName: v.itemName, spec: v.spec, manufacturer: v.manufacturer, unit: v.unit,
      packUnit: v.packUnit, packQty: v.packQty, batchNo: v.batchNo, produceDate: v.produceDate, expiryDate: v.expiryDate, expiryState: v.expiryState,
      qty: v.lotQty ?? 0, costPrice: v.baseCost, costAmount: 0 }
    return { key: ++seq, stockId: v.stockId ?? '', lot, options: [lot], unitType: v.unitType, qty: Number(v.qty), reqItemId: v.reqItemId, remark: v.remark ?? '' }
  })
  if (editable.value && !fromReq.value) ed.lines.push(blankLine())
}

function form(): LotDocForm | undefined {
  if (isOut.value && !ed.targetDeptId) { ElMessage.warning(t(isDept.value ? 'store.pickTargetDept' : 'store.pickPharmacy')); return }
  if (props.docType === 'SRET' && !ed.supplierId) { ElMessage.warning(t('store.pickSupplier')); return }
  if (props.docType === 'LOSS' && !ed.reasonCode) { ElMessage.warning(t('store.pickLossReason')); return }
  if (props.docType === 'LOSS' && ed.reasonCode === 'OTHER' && !ed.remark.trim()) { ElMessage.warning(t('store.lossOtherRemark')); return }
  const lines = ed.lines.filter((l) => l.stockId)
  if (!lines.length) { ElMessage.warning(t('store.linesEmpty')); return }
  for (const l of lines) if (!l.qty) { ElMessage.warning(t('store.lineIncomplete', { name: l.lot?.itemName ?? '' })); return }
  return { storeId: props.storeId, itemKind: ed.itemKind, targetDeptId: isOut.value ? ed.targetDeptId : null,
    supplierId: props.docType === 'SRET' ? ed.supplierId : null, reasonCode: props.docType === 'LOSS' ? ed.reasonCode : null,
    remark: ed.remark.trim() || null,
    lines: lines.map((l) => ({ stockId: l.stockId, unitType: l.unitType, qty: l.qty!, reqItemId: l.reqItemId ?? null, remark: l.remark || null })) }
}
async function save(thenSubmit = false) {
  const f = form()
  if (!f) return
  ed.busy = true
  try {
    let d = ed.id ? await api.update(ed.id, f) : await api.create(f)
    if (thenSubmit) {
      apply(d)
      d = await api.act(d.doc.id, 'submit')
      ElMessage.success(t('store.doneX.submit', { no: d.doc.docNo }))
    } else ElMessage.success(t('store.draftSaved', { no: d.doc.docNo }))
    apply(d)
    emit('changed')
  } finally { ed.busy = false }
}
async function act(a: 'submit' | 'withdraw' | 'review' | 'reject' | 'cancel') {
  const doc = ed.doc
  if (!doc) return
  let reason = ''
  if (a === 'reject' || a === 'cancel') {
    const r = await ElMessageBox.prompt(t(a === 'reject' ? 'store.rejectPrompt' : 'store.cancelPrompt'), t('common.confirmTitle'), {
      inputValidator: (v) => !!v?.trim() || t('common.required', { field: t('common.reason') }), inputPlaceholder: t('common.reason') })
    reason = r.value.trim()
  } else if (a === 'review') {
    await ElMessageBox.confirm(t(`store.reviewConfirmX.${props.docType}`, { no: doc.docNo, n: doc.itemCount, amount: money(doc.costAmount) }),
      t('common.confirmTitle'), { type: 'warning' })
  }
  ed.busy = true
  try {
    const d = a === 'reject' || a === 'cancel' ? await api.reason(doc.id, a, reason) : await api.act(doc.id, a)
    ElMessage.success(t(`store.doneX.${a}`, { no: d.doc.docNo }))
    apply(d)
    emit('changed')
  } finally { ed.busy = false }
}
const print = () => ed.doc && printXDoc(t, ed.doc, ed.detail, reasonLabel(ed.doc.reasonCode))

defineExpose({ openNew, open, show })
</script>

<template>
  <el-dialog v-model="ed.show" width="1240px" top="4vh" :close-on-click-modal="false" :data-test="`xdoc-dialog-${docType}`"
             :title="ed.doc ? `${t(`store.docTitle.${docType}`)} ${ed.doc.docNo}` : t(`store.newDoc.${docType}`)">
    <div v-if="ed.doc" class="doc-meta">
      <el-tag :type="XDOC_TAG[ed.doc.status]" data-test="xdoc-status">{{ enumLabel('storeDocStatus', ed.doc.status) }}</el-tag>
      <span v-if="ed.doc.reqNo">{{ t(isDept ? 'material.reqNo' : 'store.reqNo') }}：{{ ed.doc.reqNo }}</span>
      <span>{{ t('store.maker') }}：{{ ed.doc.makerName }}</span>
      <span v-if="ed.doc.submittedAt">{{ t('store.submittedAt') }}：{{ dateTime(ed.doc.submittedAt) }}</span>
      <span v-if="ed.doc.reviewerName">{{ t('store.reviewer') }}：{{ ed.doc.reviewerName }} {{ dateTime(ed.doc.reviewedAt) }}</span>
      <span v-if="ed.doc.receiverName">{{ t('store.receiver') }}：{{ ed.doc.receiverName }} {{ dateTime(ed.doc.receivedAt) }}</span>
      <span v-if="ed.doc.refuseReason" class="danger">{{ t('store.refuseReason') }}：{{ ed.doc.refuseReason }}</span>
      <span v-if="ed.doc.cancelReason" class="danger">{{ t('store.cancelReason') }}：{{ ed.doc.cancelReason }}</span>
    </div>
    <el-alert v-if="ed.doc?.status === 'DRAFT' && ed.doc.rejectReason" type="error" :closable="false" class="mb8"
              :title="t('store.rejectedWith', { reason: ed.doc.rejectReason })" />
    <el-alert v-if="ed.doc?.status === 'SUBMITTED' && canReview && ed.doc.mine" type="info" :closable="false" class="mb8" :title="t('store.selfReviewHint')" />
    <el-alert v-if="isOut && ed.doc?.status === 'REVIEWED'" type="info" :closable="false" class="mb8"
              :title="t(isDept ? 'store.awaitDeptReceive' : 'store.awaitReceive')" />

    <el-form :disabled="!editable" label-width="auto" class="head-form">
      <el-form-item v-if="isOut" :label="t(isDept ? 'store.targetDept' : 'store.targetPharmacy')" required>
        <el-select v-model="ed.targetDeptId" :disabled="fromReq" filterable :style="{ width: isDept ? '240px' : '200px' }" data-test="xdoc-target">
          <el-option v-for="p in targets" :key="p.id" :value="p.id" :label="p.label" />
          <el-option v-if="ed.doc?.targetDeptId && !targets.some((p) => p.id === ed.doc!.targetDeptId)" :value="ed.doc.targetDeptId" :label="ed.doc.targetDeptName ?? ''" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="docType === 'SRET'" :label="t('store.supplier')" required>
        <el-select v-model="ed.supplierId" filterable remote :remote-method="searchSupplier" style="width: 300px" data-test="xdoc-supplier" @change="supplierChanged">
          <el-option v-for="s in ed.suppliers" :key="s.id" :value="s.id" :label="s.name">
            <span>{{ s.code }} {{ s.name }}</span>
            <el-tag v-if="s.licenseState !== 'OK'" :type="LICENSE_TAG[s.licenseState]" size="small" class="ml4">{{ enumLabel('licenseState', s.licenseState) }}</el-tag>
          </el-option>
        </el-select>
        <span v-if="editable && supplier" class="muted ml8">{{ t('store.sretLotHint') }}</span>
      </el-form-item>
      <el-form-item v-if="docType === 'LOSS'" :label="t('store.lossReason')" required>
        <el-select v-model="ed.reasonCode" style="width: 160px" data-test="xdoc-reason">
          <el-option v-for="r in reasons" :key="r.itemCode" :value="r.itemCode" :label="ln(r)" />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('common.remarks')" :required="docType === 'LOSS' && ed.reasonCode === 'OTHER'">
        <el-input v-model="ed.remark" maxlength="200" style="width: 300px" data-test="xdoc-remark" />
      </el-form-item>
    </el-form>

    <!-- 编辑态 -->
    <el-table v-if="editable" :data="ed.lines" border size="small" max-height="460" row-key="key" data-test="xdoc-edit-lines">
      <el-table-column type="index" width="40" />
      <el-table-column :label="t('store.lot')" min-width="280">
        <template #default="{ row }">
          <template v-if="row?.key">
            <span v-if="fromReq">{{ row.lot ? lotLabel(row.lot) : '' }}</span>
            <el-select v-else :model-value="row.stockId" filterable remote :remote-method="(k: string) => searchLot(row, k)" style="width: 100%"
                       :placeholder="t('store.lotSearch')" data-test="xdoc-lot" @change="(id: string) => pickLot(row, id)"
                       @visible-change="(v: boolean) => v && !row.options.length && searchLot(row, '')">
              <el-option v-for="o in row.options" :key="o.id" :value="o.id" :label="lotLabel(o)">
                <span>{{ o.itemName }}</span> <span class="muted">{{ o.spec }}</span>
                <span class="muted"> · {{ batchText(o.batchNo, t('pharmacy.initBatch')) }} · {{ o.expiryDate ?? '-' }} · {{ num(Number(o.qty)) }}{{ o.unit }}</span>
                <el-tag v-if="o.expiryState === 'EXPIRED' || o.expiryState === 'NEAR'" :type="EXPIRY_TAG[o.expiryState]" size="small" class="ml4">
                  {{ enumLabel('expiryState', o.expiryState) }}</el-tag>
              </el-option>
            </el-select>
          </template>
        </template>
      </el-table-column>
      <el-table-column :label="t('store.expiryDate')" width="180">
        <template #default="{ row }">
          <template v-if="row?.lot">{{ row.lot.expiryDate ?? '' }}
            <el-tag v-if="row.lot.expiryState === 'NEAR' || row.lot.expiryState === 'EXPIRED'" :type="EXPIRY_TAG[row.lot.expiryState]" size="small">
              {{ enumLabel('expiryState', row.lot.expiryState) }}</el-tag>
          </template>
        </template>
      </el-table-column>
      <el-table-column :label="t('store.lotQty')" width="100" align="right">
        <template #default="{ row }">{{ row?.lot ? `${num(Number(row.lot.qty))}${row.lot.unit ?? ''}` : '' }}</template>
      </el-table-column>
      <el-table-column :label="t('store.unit')" width="140">
        <template #default="{ row }">
          <el-select v-if="row?.lot" v-model="row.unitType" style="width: 100%" data-test="xdoc-unit">
            <el-option v-if="hasPack(row.lot)" value="PACK" :label="`${row.lot.packUnit}（×${num(Number(row.lot.packQty))}）`" />
            <el-option value="BASE" :label="row.lot.unit ?? ''" />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column :label="t('store.qty')" width="110">
        <template #default="{ row }">
          <el-input-number v-if="row?.lot" v-model="row.qty" :min="0" :controls="false" style="width: 100%" :class="{ over: over(row) }" data-test="xdoc-qty" />
        </template>
      </el-table-column>
      <el-table-column :label="t('store.costAmount')" width="100" align="right">
        <template #default="{ row }">{{ row?.lot ? money(lineCost(row)) : '' }}</template>
      </el-table-column>
      <el-table-column :label="t('common.remarks')" min-width="120">
        <template #default="{ row }"><el-input v-if="row?.lot" v-model="row.remark" maxlength="100" /></template>
      </el-table-column>
      <el-table-column width="56">
        <template #default="{ row, $index }">
          <el-button v-if="row?.stockId" link type="danger" @click="ed.lines.splice($index, 1)">{{ t('common.delete') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <div v-if="editable && ed.lines.some(over)" class="warn-list" data-test="xdoc-over">⚠ {{ t('store.overLot') }}</div>
    <div v-if="editable && fromReq" class="muted mt8">{{ t(isDept ? 'material.fromReqHint' : 'store.fromReqHint') }}</div>

    <!-- 查看态 -->
    <XDocLines v-else-if="!editable" :lines="ed.detail" />

    <div class="totals" data-test="xdoc-totals">
      <span>{{ t('store.lineCount') }}：{{ editable ? ed.lines.filter((l) => l.stockId).length : ed.detail.length }}</span>
      <span>{{ t('store.costAmount') }}：<b>{{ money(editable ? editTotal : ed.doc?.costAmount) }}</b></span>
      <template v-if="ed.doc && !editable">
        <span>{{ t('store.retailAmount') }}：<b>{{ money(ed.doc.retailAmount) }}</b></span>
        <span v-if="ed.doc.status === 'SUBMITTED'" class="muted">{{ t('store.retailPreview') }}</span>
      </template>
    </div>

    <template #footer>
      <el-button @click="ed.show = false">{{ t('common.close') }}</el-button>
      <template v-if="editable">
        <el-button v-if="ed.doc" type="danger" plain :loading="ed.busy" data-test="xdoc-cancel" @click="act('cancel')">{{ t('common.void') }}</el-button>
        <el-button :loading="ed.busy" data-test="xdoc-save" @click="save(false)">{{ t('store.saveDraft') }}</el-button>
        <el-button type="primary" :loading="ed.busy" data-test="xdoc-submit" @click="save(true)">{{ t('store.saveSubmit') }}</el-button>
      </template>
      <template v-else-if="ed.doc">
        <el-button v-if="ed.doc.status === 'SUBMITTED' && ed.doc.mine && canEdit" :loading="ed.busy" data-test="xdoc-withdraw" @click="act('withdraw')">
          {{ t('store.withdraw') }}</el-button>
        <template v-if="ed.doc.status === 'SUBMITTED' && canReview && !ed.doc.mine">
          <el-button type="danger" plain :loading="ed.busy" data-test="xdoc-reject" @click="act('reject')">{{ t('store.reject') }}</el-button>
          <el-button type="success" :loading="ed.busy" data-test="xdoc-review" @click="act('review')">{{ t('store.approve') }}</el-button>
        </template>
        <el-button v-if="['REVIEWED', 'RECEIVED', 'REFUSED'].includes(ed.doc.status)" data-test="xdoc-print" @click="print">{{ t('common.print') }}</el-button>
      </template>
    </template>
  </el-dialog>
</template>

<style scoped>
.ml4 { margin-left: 4px; }
.ml8 { margin-left: 8px; }
.mb8 { margin-bottom: 8px; }
.mt8 { margin-top: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.danger { color: var(--el-color-danger); }
.doc-meta { display: flex; gap: 16px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; color: var(--el-text-color-regular); }
.head-form { display: flex; flex-wrap: wrap; }
.head-form :deep(.el-form-item) { margin-right: 12px; margin-bottom: 10px; }
.totals { display: flex; gap: 24px; justify-content: flex-end; margin-top: 10px; }
.warn-list { margin-top: 8px; color: var(--el-color-warning-dark-2); font-size: 13px; }
.over :deep(.el-input__wrapper) { box-shadow: 0 0 0 1px var(--el-color-danger) inset; }
</style>
