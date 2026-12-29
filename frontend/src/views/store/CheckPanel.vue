<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { storeApi } from '@/api'
import type { StockCheck, StockCheckDetail, StockCheckLine, StoreKind } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { num } from '@/views/opd/clinic/useClinic'
import { qtyText } from '@/views/pharmacy/usePharmacy'
import { printCheck } from './printCheck'
import { CHECK_TAG, EXPIRY_TAG, batchText, money } from './useStore'

/**
 * 按批次盘点（药库 base=store、药房 base=pharmacy 共用）：生成盘点单（记下账面数）→ 录入实盘数（可多次保存）→ 提交 → 审核。
 * 不冻结库存，审核时按"实盘 − 账面"调整批次。
 */
const props = defineProps<{ base: 'store' | 'pharmacy'; deptId: string; kind: StoreKind; canEdit: boolean; canReview: boolean }>()
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()

// ---------------------------------------------------------------- 列表
const q = reactive({ status: '', range: [] as string[], page: 1, size: 20 })
const rows = ref<StockCheck[]>([])
const total = ref(0)
const loading = ref(false)
async function load() {
  if (!props.deptId) return
  loading.value = true
  try {
    const key = props.base === 'store' ? 'storeId' : 'pharmacyId'
    const r = await storeApi.checks(props.base, { [key]: props.deptId, status: q.status || undefined, from: q.range[0], to: q.range[1], page: q.page, size: q.size })
    rows.value = r.records
    total.value = r.total
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }
watch(() => props.deptId, search, { immediate: true })

// ---------------------------------------------------------------- 新建
const nd = reactive({ show: false, scope: 'ALL' as 'ALL' | 'PART', codes: [] as string[], remark: '', busy: false })
const itemOpts = ref<{ code: string; label: string }[]>([])
async function searchItems(k: string) {
  if (props.base === 'store') {
    const r = await storeApi.summary({ storeId: props.deptId, kind: props.kind, keyword: k || undefined, page: 1, size: 50 })
    itemOpts.value = r.records.map((x) => ({ code: x.itemCode, label: `${ln({ name: x.itemName, nameEn: x.itemNameEn })} ${x.spec ?? ''}` }))
  } else {
    const lots = await storeApi.pharmLots({ pharmacyId: props.deptId, keyword: k || undefined })
    const seen = new Map<string, string>()
    lots.forEach((l) => { if (!seen.has(l.drugCode)) seen.set(l.drugCode, `${ln({ name: l.drugName, nameEn: l.drugNameEn })} ${l.spec ?? ''}`) })
    itemOpts.value = [...seen].slice(0, 50).map(([code, label]) => ({ code, label }))
  }
}
function openNew() { Object.assign(nd, { show: true, scope: 'ALL', codes: [], remark: '', busy: false }); searchItems('') }
async function create() {
  if (nd.scope === 'PART' && !nd.codes.length) return ElMessage.warning(t('store.checkPickItems'))
  nd.busy = true
  try {
    const d = await storeApi.createCheck(props.base, { deptId: props.deptId, itemKind: props.kind, scope: nd.scope,
      itemCodes: nd.scope === 'PART' ? nd.codes : undefined, remark: nd.remark.trim() || null })
    nd.show = false
    ElMessage.success(t('store.checkCreated', { no: d.check.checkNo, n: d.check.itemCount }))
    load()
    show(d)
  } finally { nd.busy = false }
}

// ---------------------------------------------------------------- 明细
const dlg = reactive({ show: false, busy: false, filter: 'ALL' as 'ALL' | 'UNCOUNTED' | 'DIFF', keyword: '', page: 1 })
const cur = ref<StockCheckDetail | null>(null)
/** 未保存的录入：行 id → 实盘数（字符串，空串表示清除）与备注。 */
const edits = reactive<Record<string, { actual: string; remark: string }>>({})
const dirty = computed(() => Object.keys(edits).length > 0)
const editable = computed(() => props.canEdit && cur.value?.check.status === 'DRAFT')
const PAGE = 100

function show(d: StockCheckDetail) {
  cur.value = d
  Object.keys(edits).forEach((k) => delete edits[k])
  Object.assign(dlg, { show: true, busy: false, filter: 'ALL', keyword: '', page: 1 })
}
async function open(id: string) { show(await storeApi.check(props.base, id)) }

const actualOf = (l: StockCheckLine) => (edits[l.id] ? edits[l.id]!.actual : l.actualQty == null ? '' : num(l.actualQty))
const remarkOf = (l: StockCheckLine) => (edits[l.id] ? edits[l.id]!.remark : (l.remark ?? ''))
function diffOf(l: StockCheckLine): number | null {
  const a = actualOf(l)
  return a === '' || isNaN(Number(a)) ? null : Number(a) - Number(l.bookQty)
}
function setActual(l: StockCheckLine, v: string) { edits[l.id] = { actual: v.trim(), remark: remarkOf(l) } }
function setRemark(l: StockCheckLine, v: string) { edits[l.id] = { actual: actualOf(l), remark: v } }

const filtered = computed(() => {
  const k = dlg.keyword.trim().toLowerCase()
  return (cur.value?.lines ?? []).filter((l) => {
    if (dlg.filter === 'UNCOUNTED' && actualOf(l) !== '') return false
    if (dlg.filter === 'DIFF' && !diffOf(l)) return false
    return !k || l.itemCode.toLowerCase().startsWith(k) || l.itemName.toLowerCase().includes(k) || l.batchNo.toLowerCase().includes(k)
      || (l.location ?? '').toLowerCase().includes(k)
  })
})
const pageRows = computed(() => filtered.value.slice((dlg.page - 1) * PAGE, dlg.page * PAGE))
watch(() => [dlg.filter, dlg.keyword], () => { dlg.page = 1 })

async function save(silent = false): Promise<boolean> {
  if (!cur.value || !dirty.value) return true
  const lines = Object.entries(edits).map(([id, e]) => ({ id, actualQty: e.actual === '' ? null : e.actual, remark: e.remark.trim() || null }))
  const bad = lines.find((l) => l.actualQty != null && (isNaN(Number(l.actualQty)) || Number(l.actualQty) < 0))
  if (bad) { ElMessage.warning(t('store.actualInvalid')); return false }
  dlg.busy = true
  try {
    const d = await storeApi.saveCounts(props.base, cur.value.check.id, lines)
    const keep = { filter: dlg.filter, keyword: dlg.keyword, page: dlg.page }
    show(d)
    Object.assign(dlg, keep)
    if (!silent) ElMessage.success(t('common.saved'))
    load()
    return true
  } finally { dlg.busy = false }
}

async function act(a: 'fill-book' | 'submit' | 'withdraw' | 'review' | 'cancel' | 'reject') {
  const c = cur.value?.check
  if (!c) return
  let reason = ''
  if (a === 'cancel' || a === 'reject') {
    const r = await ElMessageBox.prompt(t(a === 'reject' ? 'store.rejectPrompt' : 'store.cancelPrompt'), t('common.confirmTitle'), {
      inputValidator: (v) => !!v?.trim() || t('common.required', { field: t('common.reason') }), inputPlaceholder: t('common.reason') })
    reason = r.value.trim()
  } else if (a === 'review') {
    await ElMessageBox.confirm(t('store.checkReviewConfirm', { n: c.diffCount, gain: money(c.gainCost), loss: money(c.lossCost) }), t('common.confirmTitle'), { type: 'warning' })
  } else if (a === 'fill-book') {
    await ElMessageBox.confirm(t('store.fillBookConfirm', { n: c.itemCount - c.countedCount }), t('common.confirmTitle'))
  }
  if ((a === 'submit' || a === 'fill-book') && !(await save(true))) return
  dlg.busy = true
  try {
    const d = a === 'cancel' || a === 'reject' ? await storeApi.checkReason(props.base, c.id, a, reason) : await storeApi.checkAct(props.base, c.id, a)
    show(d)
    ElMessage.success(t(`store.checkDone.${a === 'fill-book' ? 'fillBook' : a}`))
    load()
  } finally { dlg.busy = false }
}

async function beforeClose(done: () => void) {
  if (dirty.value) {
    try { await ElMessageBox.confirm(t('store.unsavedCounts'), t('common.confirmTitle'), { type: 'warning' }) } catch { return }
  }
  done()
}

const qty = (v: number | string | null | undefined, l: StockCheckLine) => qtyText(v, l.unit, l.packQty, l.packUnit)
const signed = (v: number | null) => (v == null ? '' : v > 0 ? `+${num(v)}` : num(v))

defineExpose({ openNew, open, load })
</script>

<template>
  <div>
    <div class="toolbar">
      <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 120px" data-test="check-status" @change="search">
        <el-option v-for="s in ['DRAFT', 'SUBMITTED', 'REVIEWED', 'CANCELLED']" :key="s" :value="s" :label="enumLabel('checkStatus', s)" />
      </el-select>
      <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="search" />
      <el-button @click="search">{{ t('common.search') }}</el-button>
      <span class="flex1" />
      <slot name="extra" />
      <el-button v-if="canEdit" type="primary" data-test="check-new" @click="openNew">{{ t('store.newCheck') }}</el-button>
    </div>
    <el-table v-loading="loading" :data="rows" border stripe data-test="check-table">
      <el-table-column :label="t('store.checkNo')" width="150">
        <template #default="{ row }"><el-link v-if="row?.id" type="primary" data-test="check-open" @click="open(row.id)">{{ row.checkNo }}</el-link></template>
      </el-table-column>
      <el-table-column v-if="base === 'store'" :label="t('store.itemKind')" width="80">
        <template #default="{ row }">{{ row?.id ? enumLabel('storeKind', row.itemKind) : '' }}</template>
      </el-table-column>
      <el-table-column :label="t('store.checkScope')" width="80"><template #default="{ row }">{{ row?.id ? enumLabel('checkScope', row.scope) : '' }}</template></el-table-column>
      <el-table-column :label="t('store.checkProgress')" width="110" align="right">
        <template #default="{ row }">{{ row?.id ? `${row.countedCount} / ${row.itemCount}` : '' }}</template>
      </el-table-column>
      <el-table-column :label="t('store.diffCount')" prop="diffCount" width="80" align="right" />
      <el-table-column :label="t('store.gainCost')" width="100" align="right"><template #default="{ row }">{{ row?.id ? money(row.gainCost) : '' }}</template></el-table-column>
      <el-table-column :label="t('store.lossCost')" width="100" align="right"><template #default="{ row }">{{ row?.id ? money(row.lossCost) : '' }}</template></el-table-column>
      <el-table-column :label="t('common.status')" width="130">
        <template #default="{ row }">
          <template v-if="row?.id">
            <el-tag :type="CHECK_TAG[row.status]" size="small" data-test="check-row-status">{{ enumLabel('checkStatus', row.status) }}</el-tag>
            <el-tooltip v-if="row.status === 'DRAFT' && row.rejectReason" :content="row.rejectReason">
              <el-tag type="danger" size="small" effect="plain" class="ml4">{{ t('store.rejected') }}</el-tag>
            </el-tooltip>
          </template>
        </template>
      </el-table-column>
      <el-table-column :label="t('common.remarks')" prop="remark" min-width="120" show-overflow-tooltip />
      <el-table-column :label="t('store.checker')" prop="makerName" width="90" />
      <el-table-column :label="t('store.reviewer')" prop="reviewerName" width="90" />
      <el-table-column :label="t('common.createdAt')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.createdAt) : '' }}</template></el-table-column>
    </el-table>
    <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next"
                   :total="total" :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />

    <!-- 新建盘点单 -->
    <el-dialog v-model="nd.show" :title="t('store.newCheck')" width="560px" data-test="check-new-dialog">
      <el-form label-width="auto">
        <el-form-item :label="t('store.checkScope')">
          <el-radio-group v-model="nd.scope" data-test="check-scope">
            <el-radio value="ALL">{{ enumLabel('checkScope', 'ALL') }}</el-radio>
            <el-radio value="PART">{{ enumLabel('checkScope', 'PART') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="nd.scope === 'PART'" :label="t('store.checkItems')">
          <el-select v-model="nd.codes" multiple filterable remote :remote-method="searchItems" style="width: 100%" data-test="check-items"
                     :placeholder="t('store.checkPickItems')">
            <el-option v-for="o in itemOpts" :key="o.code" :value="o.code" :label="o.label" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="nd.remark" maxlength="200" /></el-form-item>
      </el-form>
      <div class="hint">{{ t('store.checkNewHint') }}</div>
      <template #footer>
        <el-button @click="nd.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="nd.busy" data-test="check-create" @click="create">{{ t('store.createCheck') }}</el-button>
      </template>
    </el-dialog>

    <!-- 盘点单明细 -->
    <el-dialog v-model="dlg.show" width="1280px" top="4vh" :before-close="beforeClose" data-test="check-dialog">
      <template #header>
        <span v-if="cur" class="dtitle">
          {{ t('store.checkSheet') }} {{ cur.check.checkNo }} · {{ cur.check.deptName }}
          <el-tag :type="CHECK_TAG[cur.check.status]" size="small" class="ml4" data-test="check-status-tag">{{ enumLabel('checkStatus', cur.check.status) }}</el-tag>
        </span>
      </template>
      <template v-if="cur">
        <el-alert v-if="cur.check.status === 'DRAFT' && cur.check.rejectReason" type="error" :closable="false" class="mb8"
                  :title="t('store.rejectedWith', { reason: cur.check.rejectReason })" />
        <div class="sum" data-test="check-summary">
          <span>{{ t('store.checkScope') }}：<b>{{ enumLabel('checkScope', cur.check.scope) }}</b></span>
          <span>{{ t('store.checkProgress') }}：<b>{{ cur.check.countedCount }} / {{ cur.check.itemCount }}</b></span>
          <span>{{ t('store.diffCount') }}：<b>{{ cur.check.diffCount }}</b></span>
          <span>{{ t('store.gainCost') }}：<b class="gain">{{ money(cur.check.gainCost) }}</b></span>
          <span>{{ t('store.lossCost') }}：<b class="loss">{{ money(cur.check.lossCost) }}</b></span>
          <span>{{ t('store.gainRetail') }}：<b>{{ money(cur.check.gainRetail) }}</b></span>
          <span>{{ t('store.lossRetail') }}：<b>{{ money(cur.check.lossRetail) }}</b></span>
          <span class="muted">{{ t('store.checker') }} {{ cur.check.makerName }} · {{ dateTime(cur.check.createdAt) }}</span>
          <span v-if="cur.check.reviewerName" class="muted">{{ t('store.reviewer') }} {{ cur.check.reviewerName }} · {{ dateTime(cur.check.reviewedAt) }}</span>
        </div>
        <div class="toolbar">
          <el-radio-group v-model="dlg.filter" size="small" data-test="check-filter">
            <el-radio-button value="ALL">{{ t('store.filterAll') }}</el-radio-button>
            <el-radio-button value="UNCOUNTED">{{ t('store.filterUncounted') }}</el-radio-button>
            <el-radio-button value="DIFF">{{ t('store.filterDiff') }}</el-radio-button>
          </el-radio-group>
          <el-input v-model="dlg.keyword" size="small" clearable :placeholder="t('store.checkKeyword')" style="width: 220px" data-test="check-keyword" />
          <span class="flex1" />
          <span v-if="dirty" class="warn">{{ t('store.unsavedHint', { n: Object.keys(edits).length }) }}</span>
        </div>
        <el-table :data="pageRows" border size="small" max-height="56vh" row-key="id" data-test="check-lines">
          <el-table-column prop="lineNo" width="52" align="center" />
          <el-table-column :label="t('store.item')" min-width="200">
            <template #default="{ row }"><template v-if="row?.id"><div>{{ row.itemName }}</div><div class="muted">{{ row.spec }} {{ row.manufacturer }}</div></template></template>
          </el-table-column>
          <el-table-column :label="t('store.batchNo')" width="130">
            <template #default="{ row }">{{ row?.id ? batchText(row.batchNo, t('pharmacy.initBatch')) : '' }}</template>
          </el-table-column>
          <el-table-column :label="t('store.expiryDate')" width="180">
            <template #default="{ row }">
              <template v-if="row?.id && row.expiryDate">{{ row.expiryDate }}
                <el-tag v-if="row.expiryState !== 'OK'" :type="EXPIRY_TAG[row.expiryState]" size="small" effect="plain">{{ enumLabel('expiryState', row.expiryState) }}</el-tag>
              </template>
            </template>
          </el-table-column>
          <el-table-column :label="t('store.location')" prop="location" width="80" />
          <el-table-column :label="t('store.bookQty')" width="120" align="right"><template #default="{ row }">{{ row?.id ? qty(row.bookQty, row) : '' }}</template></el-table-column>
          <el-table-column :label="t('store.actualQty')" width="130" align="right">
            <template #default="{ row }">
              <template v-if="row?.id">
                <el-input v-if="editable" :model-value="actualOf(row)" size="small" inputmode="decimal" data-test="check-actual"
                          :class="{ changed: !!edits[row.id] }" @update:model-value="(v: string) => setActual(row, v)">
                  <template #suffix>{{ row.unit }}</template>
                </el-input>
                <span v-else>{{ row.actualQty == null ? '' : qty(row.actualQty, row) }}</span>
              </template>
            </template>
          </el-table-column>
          <el-table-column :label="t('store.diffQty')" width="90" align="right">
            <template #default="{ row }"><span v-if="row?.id" :class="{ gain: (diffOf(row) ?? 0) > 0, loss: (diffOf(row) ?? 0) < 0 }">{{ signed(diffOf(row)) }}</span></template>
          </el-table-column>
          <el-table-column :label="t('store.diffCostAmount')" width="100" align="right">
            <template #default="{ row }">{{ row?.id && diffOf(row) != null ? money((diffOf(row) ?? 0) * Number(row.costPrice)) : '' }}</template>
          </el-table-column>
          <el-table-column :label="t('common.remarks')" min-width="130">
            <template #default="{ row }">
              <template v-if="row?.id">
                <el-input v-if="editable" :model-value="remarkOf(row)" size="small" maxlength="200" @update:model-value="(v: string) => setRemark(row, v)" />
                <span v-else>{{ row.remark }}</span>
              </template>
            </template>
          </el-table-column>
        </el-table>
        <el-pagination v-if="filtered.length > PAGE" v-model:current-page="dlg.page" class="pager" layout="total, prev, pager, next"
                       :total="filtered.length" :page-size="PAGE" small />
      </template>
      <template #footer>
        <template v-if="cur">
          <el-button icon="Printer" data-test="check-print" @click="printCheck(t, cur.check, cur.lines)">{{ t('store.printCheck') }}</el-button>
          <span class="flex1" />
          <template v-if="editable">
            <el-button type="danger" plain :disabled="dlg.busy" data-test="check-cancel" @click="act('cancel')">{{ t('common.void') }}</el-button>
            <el-button :disabled="dlg.busy" data-test="check-fill-book" @click="act('fill-book')">{{ t('store.fillBook') }}</el-button>
            <el-button :loading="dlg.busy" :disabled="!dirty" data-test="check-save" @click="save()">{{ t('common.save') }}</el-button>
            <el-button type="primary" :loading="dlg.busy" data-test="check-submit" @click="act('submit')">{{ t('store.submitCheck') }}</el-button>
          </template>
          <el-button v-if="canEdit && cur.check.status === 'SUBMITTED' && cur.check.mine" :disabled="dlg.busy" data-test="check-withdraw" @click="act('withdraw')">
            {{ t('store.withdraw') }}</el-button>
          <template v-if="canReview && cur.check.status === 'SUBMITTED' && !cur.check.mine">
            <el-button type="danger" plain :disabled="dlg.busy" data-test="check-reject" @click="act('reject')">{{ t('store.reject') }}</el-button>
            <el-button type="success" :loading="dlg.busy" data-test="check-review" @click="act('review')">{{ t('store.approve') }}</el-button>
          </template>
          <span v-if="canReview && cur.check.status === 'SUBMITTED' && cur.check.mine" class="muted">{{ t('store.selfReviewHint') }}</span>
        </template>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.pager { margin-top: 10px; justify-content: flex-end; }
.ml4 { margin-left: 4px; }
.mb8 { margin-bottom: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.6; }
.warn { color: var(--el-color-warning-dark-2); font-size: 12px; }
.dtitle { font-size: 16px; font-weight: 600; }
.sum { display: flex; flex-wrap: wrap; gap: 6px 18px; margin-bottom: 10px; font-size: 13px; }
.gain { color: var(--el-color-success); }
.loss { color: var(--el-color-danger); }
.changed :deep(.el-input__wrapper) { box-shadow: 0 0 0 1px var(--el-color-warning) inset; }
:deep(.el-dialog__footer) { display: flex; gap: 8px; align-items: center; }
</style>
