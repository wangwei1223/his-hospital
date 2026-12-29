<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { storeApi } from '@/api'
import type { StoreReq, StoreReqDetail, StoreXDetail, StoreXDoc } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { num } from '@/views/opd/clinic/useClinic'
import XDocDialog from './XDocDialog.vue'
import XDocLines from './XDocLines.vue'
import { printXDoc } from './printXDoc'
import { REQ_TAG, XDOC_TAG, money, unitOfLine, useStores } from './useStore'

/** 药库：处理药房请领 → 出库（制单 / 审核）→ 药房收货；接收药房退库。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('store:out:edit'))
const canReview = computed(() => auth.has('store:out:review'))
const { list: allStores, current, load: loadStores } = useStores()
const stores = computed(() => allStores.value.filter((s) => s.kinds.includes('DRUG')))
watch(stores, (l) => { if (l.length && !l.some((s) => s.id === current.value)) current.value = l[0]!.id })

const tab = ref<'req' | 'out' | 'ret'>('req')
const todo = ref<Record<string, number | string>>({})
const q = reactive({ status: '', keyword: '', range: [] as string[], page: 1, size: 20 })
const reqRows = ref<StoreReq[]>([])
const docRows = ref<StoreXDoc[]>([])
const total = ref(0)
const loading = ref(false)
const STATUSES = { req: ['SUBMITTED', 'PARTIAL', 'DONE', 'CLOSED'], out: ['DRAFT', 'SUBMITTED', 'REVIEWED', 'RECEIVED', 'REFUSED', 'CANCELLED'],
  ret: ['SUBMITTED', 'RECEIVED', 'REFUSED'] }

async function load() {
  if (!current.value) return
  loading.value = true
  try {
    const p = { storeId: current.value, status: q.status || undefined, keyword: q.keyword.trim() || undefined, from: q.range[0], to: q.range[1],
      page: q.page, size: q.size }
    const [r, td] = await Promise.all([
      tab.value === 'req' ? storeApi.reqs(p) : storeApi.outDocs({ ...p, docType: tab.value === 'out' ? 'OUT' : 'RET' }),
      storeApi.todo(current.value),
    ])
    if (tab.value === 'req') reqRows.value = r.records as StoreReq[]
    else docRows.value = r.records as StoreXDoc[]
    total.value = r.total
    todo.value = td
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }
function quick(status: string) { q.status = status; search() }
watch(current, search)
watch(tab, () => { q.status = ''; search() })
/** 退库单提交后等待药库接收，不走审核。 */
const stLabel = (d: { docType?: string; status: string }) => (d.docType === 'RET' && d.status === 'SUBMITTED' ? t('store.awaitReceipt') : enumLabel('storeDocStatus', d.status))
const badge = (k: string) => Number(todo.value[k] ?? 0) || undefined

// ---------------------------------------------------------------- 请领单
const rq = reactive({ show: false, busy: false, d: undefined as StoreReqDetail | undefined })
const remainingAny = computed(() => rq.d?.lines.some((l) => Number(l.remaining) > 0) ?? false)
async function openReq(id: string) { rq.d = await storeApi.req(id); rq.show = true }
async function issue() {
  if (!rq.d) return
  rq.busy = true
  try {
    const d = await storeApi.issue(rq.d.req.id)
    ElMessage.success(t('store.issued', { no: d.doc.docNo }))
    rq.d = await storeApi.req(rq.d.req.id)
    load()
    xdoc.value?.show(d)
  } finally { rq.busy = false }
}
async function closeReq() {
  if (!rq.d) return
  const r = await ElMessageBox.prompt(t('store.closePrompt'), t('common.confirmTitle'), {
    inputValidator: (v) => !!v?.trim() || t('common.required', { field: t('common.reason') }), inputPlaceholder: t('common.reason') })
  rq.busy = true
  try {
    await storeApi.closeReq(rq.d.req.id, r.value.trim())
    ElMessage.success(t('store.reqClosed', { no: rq.d.req.reqNo }))
    rq.d = await storeApi.req(rq.d.req.id)
    load()
  } finally { rq.busy = false }
}
const reqUnit = (l: { unitType: string; packUnit?: string | null; unit?: string | null }) => unitOfLine(l)

// ---------------------------------------------------------------- 出库单（XDocDialog）/ 退库单
const xdoc = ref<InstanceType<typeof XDocDialog>>()
function changed() { load(); if (rq.show && rq.d) storeApi.req(rq.d.req.id).then((d) => (rq.d = d)) }
function openDoc(row: StoreXDoc) {
  if (row.docType === 'OUT') xdoc.value?.open(row.id)
  else openRet(row.id)
}
const rt = reactive({ show: false, busy: false, d: undefined as StoreXDetail | undefined })
async function openRet(id: string) { rt.d = await storeApi.outDoc(id); rt.show = true }
async function retAct(a: 'receive' | 'refuse') {
  const doc = rt.d?.doc
  if (!doc) return
  let reason = ''
  if (a === 'refuse') {
    const r = await ElMessageBox.prompt(t('store.refusePrompt'), t('common.confirmTitle'), {
      inputValidator: (v) => !!v?.trim() || t('common.required', { field: t('common.reason') }), inputPlaceholder: t('common.reason') })
    reason = r.value.trim()
  } else await ElMessageBox.confirm(t('store.receiveRetConfirm', { no: doc.docNo, n: doc.itemCount, amount: money(doc.costAmount) }), t('common.confirmTitle'))
  rt.busy = true
  try {
    rt.d = a === 'receive' ? await storeApi.receiveRet(doc.id) : await storeApi.refuseRet(doc.id, reason)
    ElMessage.success(t(`store.doneX.${a}`, { no: doc.docNo }))
    load()
  } finally { rt.busy = false }
}

onMounted(async () => { await loadStores(); load() })
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" style="width: 140px" data-test="out-store">
          <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="ln(s)" />
        </el-select>
        <el-radio-group v-model="tab" data-test="out-tabs">
          <el-radio-button value="req"><el-badge :value="badge('reqPending')" :offset="[8, -4]">{{ t('store.tabReq') }}</el-badge></el-radio-button>
          <el-radio-button value="out"><el-badge :value="badge('outSubmitted')" :offset="[8, -4]">{{ t('store.tabOut') }}</el-badge></el-radio-button>
          <el-radio-button value="ret"><el-badge :value="badge('retSubmitted')" :offset="[8, -4]">{{ t('store.tabRetIn') }}</el-badge></el-radio-button>
        </el-radio-group>
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 120px" data-test="out-status" @change="search">
          <el-option v-for="s in STATUSES[tab]" :key="s" :value="s" :label="tab === 'req' ? enumLabel('reqStatus', s) : stLabel({ docType: tab === 'ret' ? 'RET' : 'OUT', status: s })" />
        </el-select>
        <el-input v-model="q.keyword" :placeholder="t('store.docKeyword')" clearable style="width: 200px" @keyup.enter="search" />
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="search" />
        <el-button type="primary" @click="search">{{ t('common.search') }}</el-button>
        <span class="flex1" />
        <el-button v-if="tab === 'out' && canReview && badge('outSubmitted')" data-test="out-pending" @click="quick('SUBMITTED')">{{ t('store.pendingReview') }}</el-button>
        <el-button v-if="tab === 'out' && canEdit && current" type="primary" data-test="out-new" @click="xdoc?.openNew()">{{ t('store.newDoc.OUT') }}</el-button>
      </div>
      <el-alert v-if="!stores.length" type="info" :closable="false" :title="t('store.noStore')" />

      <!-- 请领单 -->
      <el-table v-if="tab === 'req'" v-loading="loading" :data="reqRows" border stripe data-test="req-table">
        <el-table-column :label="t('store.reqNo')" width="150">
          <template #default="{ row }"><el-link v-if="row?.id" type="primary" data-test="req-open" @click="openReq(row.id)">{{ row.reqNo }}</el-link></template>
        </el-table-column>
        <el-table-column :label="t('store.reqPharmacy')" prop="pharmacyName" min-width="130" />
        <el-table-column :label="t('store.lineCount')" prop="itemCount" width="80" align="right" />
        <el-table-column :label="t('common.status')" width="110">
          <template #default="{ row }"><el-tag v-if="row?.id" :type="REQ_TAG[row.status]" size="small" data-test="req-row-status">{{ enumLabel('reqStatus', row.status) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('store.reqMaker')" prop="makerName" width="100" />
        <el-table-column :label="t('store.submittedAt')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.submittedAt) : '' }}</template></el-table-column>
        <el-table-column :label="t('common.remarks')" prop="remark" min-width="140" show-overflow-tooltip />
      </el-table>

      <!-- 出库单 / 退库单 -->
      <el-table v-else v-loading="loading" :data="docRows" border stripe :data-test="tab === 'out' ? 'outdoc-table' : 'retdoc-table'">
        <el-table-column :label="t('store.docNo')" width="150">
          <template #default="{ row }"><el-link v-if="row?.id" type="primary" data-test="doc-open" @click="openDoc(row)">{{ row.docNo }}</el-link></template>
        </el-table-column>
        <el-table-column :label="tab === 'out' ? t('store.targetPharmacy') : t('store.fromPharmacy')" prop="targetDeptName" min-width="120" />
        <el-table-column v-if="tab === 'out'" :label="t('store.reqNo')" prop="reqNo" width="150" />
        <el-table-column :label="t('store.lineCount')" prop="itemCount" width="70" align="right" />
        <el-table-column :label="t('store.costAmount')" width="110" align="right"><template #default="{ row }">{{ row?.id ? money(row.costAmount) : '' }}</template></el-table-column>
        <el-table-column :label="t('store.retailAmount')" width="110" align="right">
          <template #default="{ row }">{{ row?.id && ['REVIEWED', 'RECEIVED', 'REFUSED'].includes(row.status) ? money(row.retailAmount) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="140">
          <template #default="{ row }">
            <template v-if="row?.id">
              <el-tag :type="XDOC_TAG[row.status]" size="small" data-test="doc-row-status">{{ stLabel(row) }}</el-tag>
              <el-tooltip v-if="row.status === 'DRAFT' && row.rejectReason" :content="row.rejectReason">
                <el-tag type="danger" size="small" effect="plain" class="ml4">{{ t('store.rejected') }}</el-tag>
              </el-tooltip>
              <el-tooltip v-if="row.status === 'REFUSED' && row.refuseReason" :content="row.refuseReason">
                <el-icon class="ml4"><InfoFilled /></el-icon>
              </el-tooltip>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.maker')" prop="makerName" width="90" />
        <el-table-column v-if="tab === 'out'" :label="t('store.reviewer')" prop="reviewerName" width="90" />
        <el-table-column :label="t('store.receiver')" prop="receiverName" width="90" />
        <el-table-column :label="t('common.createdAt')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.createdAt) : '' }}</template></el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next"
                     :total="total" :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
    </div>

    <!-- 请领单详情 -->
    <el-dialog v-model="rq.show" width="1180px" top="5vh" data-test="req-dialog" :title="rq.d ? `${t('store.reqDoc')} ${rq.d.req.reqNo}` : ''">
      <template v-if="rq.d">
        <div class="doc-meta">
          <el-tag :type="REQ_TAG[rq.d.req.status]" data-test="req-status">{{ enumLabel('reqStatus', rq.d.req.status) }}</el-tag>
          <span>{{ t('store.reqPharmacy') }}：{{ rq.d.req.pharmacyName }}</span>
          <span>{{ t('store.reqMaker') }}：{{ rq.d.req.makerName }} {{ dateTime(rq.d.req.submittedAt) }}</span>
          <span v-if="rq.d.req.remark">{{ t('common.remarks') }}：{{ rq.d.req.remark }}</span>
          <span v-if="rq.d.req.closeReason" class="danger">{{ t('store.closeReason') }}：{{ rq.d.req.closeReason }}（{{ rq.d.req.closedName }}）</span>
        </div>
        <el-table :data="rq.d.lines" border size="small" max-height="380" data-test="req-lines">
          <el-table-column label="#" prop="lineNo" width="40" />
          <el-table-column :label="t('store.drug')" min-width="200">
            <template #default="{ row }"><template v-if="row?.id"><div>{{ row.drugName }}</div><div class="muted">{{ row.spec }}</div></template></template>
          </el-table-column>
          <el-table-column :label="t('store.reqQty')" width="110" align="right">
            <template #default="{ row }">{{ row?.id ? `${num(Number(row.qty))}${reqUnit(row)}` : '' }}</template>
          </el-table-column>
          <el-table-column :label="t('store.baseQty')" width="90" align="right">
            <template #default="{ row }">{{ row?.id ? `${num(Number(row.baseQty))}${row.unit ?? ''}` : '' }}</template>
          </el-table-column>
          <el-table-column :label="t('store.issuedQty')" width="90" align="right"><template #default="{ row }">{{ row?.id ? num(Number(row.issuedQty)) : '' }}</template></el-table-column>
          <el-table-column :label="t('store.pendingQty')" width="90" align="right"><template #default="{ row }">{{ row?.id ? num(Number(row.pendingQty)) : '' }}</template></el-table-column>
          <el-table-column :label="t('store.remainingQty')" width="90" align="right">
            <template #default="{ row }"><b v-if="row?.id" :class="{ warn: Number(row.remaining) > 0 }">{{ num(Number(row.remaining)) }}</b></template>
          </el-table-column>
          <el-table-column :label="t('store.storeAvail')" width="100" align="right">
            <template #default="{ row }">
              <span v-if="row?.id" :class="{ danger: Number(row.storeQty ?? 0) < Number(row.remaining) }">{{ num(Number(row.storeQty ?? 0)) }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('store.pharmacyAvail')" width="100" align="right"><template #default="{ row }">{{ row?.id ? num(Number(row.pharmacyQty ?? 0)) : '' }}</template></el-table-column>
          <el-table-column :label="t('common.remarks')" prop="remark" min-width="100" show-overflow-tooltip />
        </el-table>
        <div class="muted mt8">{{ t('store.reqQtyHint') }}</div>
        <template v-if="rq.d.outDocs.length">
          <h4 class="sub">{{ t('store.outDocsOfReq') }}</h4>
          <div class="out-links" data-test="req-outdocs">
            <span v-for="o in rq.d.outDocs" :key="o.id">
              <el-link type="primary" @click="xdoc?.open(o.id)">{{ o.docNo }}</el-link>
              <el-tag :type="XDOC_TAG[o.status]" size="small" class="ml4">{{ enumLabel('storeDocStatus', o.status) }}</el-tag>
            </span>
          </div>
        </template>
      </template>
      <template #footer>
        <el-button @click="rq.show = false">{{ t('common.close') }}</el-button>
        <template v-if="rq.d && canEdit && ['SUBMITTED', 'PARTIAL'].includes(rq.d.req.status)">
          <el-button type="warning" plain :loading="rq.busy" data-test="req-close" @click="closeReq">{{ t('store.closeReq') }}</el-button>
          <el-button v-if="remainingAny" type="primary" :loading="rq.busy" data-test="req-issue" @click="issue">{{ t('store.issue') }}</el-button>
        </template>
      </template>
    </el-dialog>

    <!-- 退库单（药房退来） -->
    <el-dialog v-model="rt.show" width="1180px" top="5vh" data-test="ret-dialog" :title="rt.d ? `${t('store.docTitle.RET')} ${rt.d.doc.docNo}` : ''">
      <template v-if="rt.d">
        <div class="doc-meta">
          <el-tag :type="XDOC_TAG[rt.d.doc.status]" data-test="ret-status">{{ stLabel(rt.d.doc) }}</el-tag>
          <span>{{ t('store.fromPharmacy') }}：{{ rt.d.doc.targetDeptName }}</span>
          <span>{{ t('store.maker') }}：{{ rt.d.doc.makerName }} {{ dateTime(rt.d.doc.submittedAt) }}</span>
          <span v-if="rt.d.doc.receiverName">{{ t('store.receiver') }}：{{ rt.d.doc.receiverName }} {{ dateTime(rt.d.doc.receivedAt) }}</span>
          <span v-if="rt.d.doc.remark">{{ t('common.remarks') }}：{{ rt.d.doc.remark }}</span>
          <span v-if="rt.d.doc.refuseReason" class="danger">{{ t('store.refuseReason') }}：{{ rt.d.doc.refuseReason }}</span>
        </div>
        <XDocLines :lines="rt.d.lines" />
        <div class="totals"><span>{{ t('store.costAmount') }}：<b>{{ money(rt.d.doc.costAmount) }}</b></span>
          <span v-if="rt.d.doc.status === 'RECEIVED'">{{ t('store.retailAmount') }}：<b>{{ money(rt.d.doc.retailAmount) }}</b></span></div>
      </template>
      <template #footer>
        <el-button @click="rt.show = false">{{ t('common.close') }}</el-button>
        <template v-if="rt.d?.doc.status === 'SUBMITTED' && canEdit">
          <el-button type="danger" plain :loading="rt.busy" data-test="ret-refuse" @click="retAct('refuse')">{{ t('store.refuse') }}</el-button>
          <el-button type="success" :loading="rt.busy" data-test="ret-receive" @click="retAct('receive')">{{ t('store.receive') }}</el-button>
        </template>
        <el-button v-if="rt.d && ['RECEIVED', 'REFUSED'].includes(rt.d.doc.status)" @click="printXDoc(t, rt.d.doc, rt.d.lines)">{{ t('common.print') }}</el-button>
      </template>
    </el-dialog>

    <XDocDialog v-if="current" ref="xdoc" doc-type="OUT" :store-id="current" kind="DRUG" :can-edit="canEdit" :can-review="canReview" @changed="changed" />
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
.warn { color: var(--el-color-warning-dark-2); }
.doc-meta { display: flex; gap: 16px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; color: var(--el-text-color-regular); }
.totals { display: flex; gap: 24px; justify-content: flex-end; margin-top: 10px; }
.sub { margin: 14px 0 6px; font-size: 14px; }
.out-links { display: flex; gap: 18px; flex-wrap: wrap; }
</style>
