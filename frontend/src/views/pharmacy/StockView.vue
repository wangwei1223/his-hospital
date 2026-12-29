<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { pharmacyApi, storeApi } from '@/api'
import type { PharmLot, PharmTrace, PharmReconcile, PharmDrugOption, PharmAlerts, StockDocDetail, StockDocVO, StockLogRow, StockRow } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { num } from '@/views/opd/clinic/useClinic'
import { CHANGE_TAG, qtyText, usePharmacies } from './usePharmacy'

/** 药房库存（最小单位）：库存 / 已预占（已签发未发药）/ 可用；入库、盘点、导入、货位与预警线、库存流水与单据。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const router = useRouter()
const { list: pharmacies, current, load: loadPharmacies } = usePharmacies()
const canIn = computed(() => auth.has('pharmacy:stock:in'))
const canCheck = computed(() => auth.has('pharmacy:stock:check'))
const canCheckReview = computed(() => auth.has('pharmacy:check:review'))
const canReq = computed(() => auth.has('pharmacy:req'))

const q = reactive({ keyword: '', low: false, page: 1, size: 20 })
const rows = ref<StockRow[]>([])
const total = ref(0)
const loading = ref(false)
const busy = ref(false)

async function load() {
  if (!current.value) return
  loading.value = true
  try {
    const r = await pharmacyApi.stock({ pharmacyId: current.value, keyword: q.keyword.trim() || undefined, low: q.low, page: q.page, size: q.size })
    rows.value = r.records
    total.value = r.total
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }
const drugLabel = (r: { drugName: string; drugNameEn?: string | null }) => ln({ name: r.drugName, nameEn: r.drugNameEn ?? undefined })

// ---------------------------------------------------------------- 入库
interface InLine { key: number; drugCode: string; drug?: PharmDrugOption; qty: number | null; unitType: 'BASE' | 'PACK'; remark: string; options: PharmDrugOption[] }
let seq = 0
const blankIn = (): InLine => ({ key: ++seq, drugCode: '', qty: null, unitType: 'PACK', remark: '', options: [] })
const sin = reactive({ show: false, supplier: '', remark: '', lines: [] as InLine[] })
function openIn() { Object.assign(sin, { show: true, supplier: '', remark: '', lines: [blankIn()] }) }
async function searchDrug(l: InLine, kw: string) { if (kw?.trim()) l.options = await pharmacyApi.drugs(kw.trim()) }
function pickDrug(l: InLine, code: string) {
  l.drug = l.options.find((o) => o.code === code)
  l.drugCode = code
  if (!l.drug?.packUnit || Number(l.drug.packQty ?? 1) === 1) l.unitType = 'BASE'
  if (sin.lines[sin.lines.length - 1]?.drugCode) sin.lines.push(blankIn())
}
const baseQty = (l: InLine) => (l.qty ?? 0) * (l.unitType === 'PACK' ? Number(l.drug?.packQty ?? 1) : 1)
async function submitIn() {
  const lines = sin.lines.filter((l) => l.drugCode && l.qty)
  if (!lines.length) return ElMessage.warning(t('pharmacy.linesEmpty'))
  busy.value = true
  try {
    const r = await pharmacyApi.stockIn({ pharmacyId: current.value, supplier: sin.supplier || undefined, remark: sin.remark || undefined,
      lines: lines.map((l) => ({ drugCode: l.drugCode, qty: l.qty!, unitType: l.unitType, remark: l.remark || undefined })) })
    ElMessage.success(t('pharmacy.inDone', { no: r.doc.docNo }))
    sin.show = false
    load()
  } finally { busy.value = false }
}

// ---------------------------------------------------------------- 库存预警：过期 / 近效期批次、低于预警线
const al = reactive({ show: false, loading: false, tab: 'expired' as 'expired' | 'near' | 'low', d: undefined as PharmAlerts | undefined })
async function openAlerts() {
  Object.assign(al, { show: true, loading: true })
  try {
    al.d = await storeApi.pharmAlerts(current.value)
    al.tab = al.d.expired.length ? 'expired' : al.d.near.length ? 'near' : al.d.low.length ? 'low' : 'expired'
  } finally { al.loading = false }
}
const alertLots = computed(() => (al.tab === 'expired' ? al.d?.expired : al.d?.near) ?? [])

// ---------------------------------------------------------------- 货位与预警线
const st = reactive({ show: false, row: undefined as StockRow | undefined, location: '', lowLimit: null as number | null })
function openSetting(r: StockRow) { Object.assign(st, { show: true, row: r, location: r.location ?? '', lowLimit: r.lowLimit == null ? null : Number(r.lowLimit) }) }
async function saveSetting() {
  busy.value = true
  try {
    await pharmacyApi.setting(st.row!.id, { location: st.location || null, lowLimit: st.lowLimit })
    ElMessage.success(t('pharmacy.settingSaved'))
    st.show = false
    load()
  } finally { busy.value = false }
}

// ---------------------------------------------------------------- 批次
const lt = reactive({ show: false, title: '', rows: [] as PharmLot[], loading: false })
async function openLots(r: StockRow) {
  Object.assign(lt, { show: true, title: t('pharmacy.lotsOf', { name: drugLabel(r) }), rows: [], loading: true })
  try { lt.rows = await storeApi.pharmLots({ pharmacyId: current.value, drugCode: r.drugCode }) } finally { lt.loading = false }
}

const tr = reactive({ show: false, loading: false, d: undefined as PharmTrace | undefined })
async function openTrace(l: PharmLot) {
  Object.assign(tr, { show: true, loading: true, d: undefined })
  try { tr.d = await storeApi.pharmTrace(l.id) } finally { tr.loading = false }
}
const rc = reactive({ show: false, loading: false, d: undefined as PharmReconcile | undefined })
async function openReconcile() {
  if (!current.value) return
  Object.assign(rc, { show: true, loading: true, d: undefined })
  try { rc.d = await storeApi.pharmReconcile(current.value) } finally { rc.loading = false }
}

// ---------------------------------------------------------------- 流水
const lg = reactive({ show: false, drugCode: '', title: '', changeType: '', range: [] as string[], page: 1, size: 20, total: 0, rows: [] as StockLogRow[] })
function openLedger(r?: StockRow) {
  Object.assign(lg, { show: true, drugCode: r?.drugCode ?? '', title: r ? t('pharmacy.ledgerOf', { name: drugLabel(r) }) : t('pharmacy.ledgerTitle'),
    changeType: '', range: [], page: 1 })
  loadLedger()
}
async function loadLedger() {
  const r = await pharmacyApi.logs({ pharmacyId: current.value, drugCode: lg.drugCode || undefined, changeType: lg.changeType || undefined,
    from: lg.range?.[0], to: lg.range?.[1], page: lg.page, size: lg.size })
  lg.rows = r.records
  lg.total = r.total
}

// ---------------------------------------------------------------- 单据
const dc = reactive({ show: false, docType: '', page: 1, size: 20, total: 0, rows: [] as StockDocVO[], detail: undefined as StockDocDetail | undefined })
function openDocs() { Object.assign(dc, { show: true, docType: '', page: 1, detail: undefined }); loadDocs() }
async function loadDocs() {
  const r = await pharmacyApi.docs({ pharmacyId: current.value, docType: dc.docType || undefined, page: dc.page, size: dc.size })
  dc.rows = r.records
  dc.total = r.total
}
async function openDoc(r: StockDocVO) { dc.detail = await pharmacyApi.doc(r.id) }

onMounted(async () => { await loadPharmacies(); await load() })
watch(current, search)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" :placeholder="t('pharmacy.selectPharmacy')" style="width: 170px" data-test="pharmacy-select">
          <el-option v-for="p in pharmacies" :key="p.id" :value="p.id" :label="ln(p)" />
        </el-select>
        <el-input v-model="q.keyword" :placeholder="t('pharmacy.keyword')" clearable style="width: 220px" data-test="stock-keyword" @keyup.enter="search" @clear="search" />
        <el-checkbox v-model="q.low" data-test="stock-low" @change="search">{{ t('pharmacy.lowOnly') }}</el-checkbox>
        <el-button type="primary" icon="Search" @click="search">{{ t('common.search') }}</el-button>
        <span class="grow" />
        <el-button v-if="canIn" type="primary" plain icon="Plus" data-test="stock-in" @click="openIn">{{ t('pharmacy.stockIn') }}</el-button>
        <el-button v-if="canCheck || canCheckReview" plain data-test="stock-check" @click="router.push('/pharmacy/check')">{{ t('pharmacy.stockCheck') }}</el-button>
        <el-button plain icon="Bell" data-test="stock-alerts" @click="openAlerts">{{ t('pharmacy.alerts') }}</el-button>
        <el-button v-if="canIn" plain icon="Upload" data-test="stock-import" @click="router.push('/pharmacy/import')">{{ t('pharmacy.importBtn') }}</el-button>
        <el-button plain data-test="stock-docs" @click="openDocs">{{ t('pharmacy.docs') }}</el-button>
        <el-button plain data-test="stock-ledger" @click="openLedger()">{{ t('pharmacy.ledger') }}</el-button>
        <el-button plain data-test="stock-reconcile" @click="openReconcile">{{ t('pharmacy.reconcile') }}</el-button>
      </div>
      <el-table v-loading="loading" :data="rows" size="small" border row-key="id" data-test="stock-table">
        <el-table-column :label="t('pharmacy.drug')" min-width="200">
          <template #default="{ row }">{{ drugLabel(row) }} <span class="hint">{{ row.drugCode }}</span><div class="hint">{{ row.spec }}</div></template>
        </el-table-column>
        <el-table-column :label="t('catalog.drugCategory')" width="110"><template #default="{ row }">{{ enumLabel('drugCategory', row.drugCategory) }}</template></el-table-column>
        <el-table-column :label="t('pharmacy.location')" width="90" prop="location" />
        <el-table-column :label="t('pharmacy.onHand')" min-width="130" align="right">
          <template #default="{ row }">{{ qtyText(row.qty, row.unit, row.packQty, row.packUnit) }}</template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.reserved')" width="100" align="right"><template #default="{ row }">{{ num(row.reserved) }}{{ row.unit }}</template></el-table-column>
        <el-table-column :label="t('pharmacy.available')" width="160" align="right">
          <template #default="{ row }">
            <span :class="{ low: row.low || row.available < 0 }" data-test="stock-available">{{ num(row.available) }}{{ row.unit }}</span>
            <el-tag v-if="row.low" size="small" type="danger" style="margin-left: 4px">{{ t('pharmacy.low') }}</el-tag>
            <el-tooltip v-if="Number(row.expired ?? 0) > 0" :content="t('pharmacy.expiredHint', { n: `${num(Number(row.expired))}${row.unit ?? ''}` })">
              <el-tag size="small" type="danger" effect="plain" style="margin-left: 4px" data-test="stock-expired">{{ t('pharmacy.expiredTag') }}</el-tag>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.lowLimit')" width="100" align="right">
          <template #default="{ row }">{{ row.lowLimit == null ? '' : `${num(row.lowLimit)}${row.unit ?? ''}` }}</template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" width="190" fixed="right">
          <template #default="{ row }">
            <el-button v-if="canIn || canCheck" link type="primary" data-test="stock-setting" @click="openSetting(row)">{{ t('pharmacy.setting') }}</el-button>
            <el-button link type="primary" data-test="stock-lots" @click="openLots(row)">{{ t('pharmacy.lots') }}</el-button>
            <el-button link type="primary" data-test="stock-row-ledger" @click="openLedger(row)">{{ t('pharmacy.ledger') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" :total="total" layout="total, sizes, prev, pager, next"
                     style="margin-top: 12px" @current-change="load" @size-change="search" />
    </div>

    <!-- 入库 -->
    <el-dialog v-model="sin.show" :title="t('pharmacy.stockIn')" width="900px" :close-on-click-modal="false" data-test="in-dialog">
      <div class="toolbar">
        <el-input v-model="sin.supplier" :placeholder="t('pharmacy.supplier')" maxlength="100" style="width: 260px" data-test="in-supplier" />
        <el-input v-model="sin.remark" :placeholder="t('pharmacy.remark')" maxlength="200" style="flex: 1" />
      </div>
      <el-table :data="sin.lines" size="small" border row-key="key">
        <el-table-column type="index" width="40" />
        <el-table-column :label="t('pharmacy.drug')" min-width="240">
          <template #default="{ row }">
            <el-select :model-value="row.drugCode || undefined" filterable remote :remote-method="(k: string) => searchDrug(row, k)" size="small" class="w100"
                       :placeholder="t('pharmacy.searchDrug')" data-test="in-drug" @change="(c: string) => pickDrug(row, c)">
              <el-option v-for="o in row.options" :key="o.code" :value="o.code" :label="ln(o)">
                <span>{{ ln(o) }}</span><span class="hint"> {{ o.spec }} · {{ o.code }}</span>
              </el-option>
            </el-select>
            <div v-if="row.drug" class="hint">{{ row.drug.spec }}</div>
          </template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.unitType')" width="170">
          <template #default="{ row }">
            <el-radio-group v-if="row.drug" v-model="row.unitType" size="small">
              <el-radio-button value="PACK" :disabled="!row.drug.packUnit">{{ row.drug.packUnit }}</el-radio-button>
              <el-radio-button value="BASE">{{ row.drug.unit }}</el-radio-button>
            </el-radio-group>
          </template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.inQty')" width="170">
          <template #default="{ row }">
            <el-input-number v-model="row.qty" :min="0" :controls="false" size="small" style="width: 80px" data-test="in-qty" />
            <span v-if="row.drug && row.qty && row.unitType === 'PACK'" class="hint"> {{ t('pharmacy.toBase', { n: num(baseQty(row)), unit: row.drug.unit }) }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.remark')" min-width="120"><template #default="{ row }"><el-input v-model="row.remark" size="small" maxlength="200" /></template></el-table-column>
        <el-table-column width="44">
          <template #default="{ row }"><el-button link type="danger" icon="Delete" @click="sin.lines = sin.lines.filter((x) => x !== row); if (!sin.lines.length) sin.lines.push(blankIn())" /></template>
        </el-table-column>
      </el-table>
      <el-button link type="primary" icon="Plus" style="margin-top: 8px" @click="sin.lines.push(blankIn())">{{ t('pharmacy.addLine') }}</el-button>
      <template #footer>
        <el-button @click="sin.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="busy" data-test="in-submit" @click="submitIn">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <!-- 库存预警 -->
    <el-dialog v-model="al.show" :title="t('pharmacy.alertTitle')" width="900px" data-test="alerts-dialog">
      <el-radio-group v-model="al.tab" class="mb8" data-test="alerts-tab">
        <el-radio-button value="expired">{{ t('store.alert.expired') }} ({{ al.d?.expired.length ?? 0 }})</el-radio-button>
        <el-radio-button value="near">{{ t('store.alert.near') }} ({{ al.d?.near.length ?? 0 }})</el-radio-button>
        <el-radio-button value="low">{{ t('store.alert.low') }} ({{ al.d?.low.length ?? 0 }})</el-radio-button>
      </el-radio-group>
      <el-table v-if="al.tab !== 'low'" v-loading="al.loading" :data="alertLots" size="small" border max-height="460" data-test="alerts-lots">
        <el-table-column :label="t('pharmacy.drug')" min-width="200">
          <template #default="{ row }"><template v-if="row?.id">{{ ln({ name: row.drugName, nameEn: row.drugNameEn }) }} <span class="hint">{{ row.spec }}</span></template></template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.batchNo')" width="130"><template #default="{ row }">{{ row?.id ? (row.batchNo === 'INIT' ? t('pharmacy.initBatch') : row.batchNo) : '' }}</template></el-table-column>
        <el-table-column :label="t('pharmacy.expiryDate')" width="110" prop="expiryDate" />
        <el-table-column :label="t('pharmacy.qty')" width="140" align="right"><template #default="{ row }">{{ row?.id ? qtyText(row.qty, row.unit, row.packQty, row.packUnit) : '' }}</template></el-table-column>
      </el-table>
      <el-table v-else v-loading="al.loading" :data="al.d?.low ?? []" size="small" border max-height="460" data-test="alerts-low">
        <el-table-column :label="t('pharmacy.drug')" min-width="200">
          <template #default="{ row }"><template v-if="row?.id">{{ drugLabel(row) }} <span class="hint">{{ row.spec }}</span></template></template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.location')" width="80" prop="location" />
        <el-table-column :label="t('pharmacy.available')" width="140" align="right"><template #default="{ row }">{{ row?.id ? qtyText(row.available, row.unit, row.packQty, row.packUnit) : '' }}</template></el-table-column>
        <el-table-column :label="t('pharmacy.lowLimit')" width="110" align="right"><template #default="{ row }">{{ row?.id ? `${num(row.lowLimit ?? 0)}${row.unit ?? ''}` : '' }}</template></el-table-column>
      </el-table>
      <template #footer>
        <el-button v-if="canReq" type="primary" plain data-test="alerts-req" @click="router.push('/pharmacy/requisition')">{{ t('pharmacy.goRequisition') }}</el-button>
        <el-button @click="al.show = false">{{ t('common.close') }}</el-button>
      </template>
    </el-dialog>

    <!-- 设置 -->
    <el-dialog v-model="st.show" :title="t('pharmacy.settingTitle', { name: st.row ? drugLabel(st.row) : '' })" width="440px" data-test="setting-dialog">
      <el-form label-width="100px">
        <el-form-item :label="t('pharmacy.location')"><el-input v-model="st.location" maxlength="30" data-test="setting-location" /></el-form-item>
        <el-form-item :label="t('pharmacy.lowLimit')">
          <el-input-number v-model="st.lowLimit" :min="0" :controls="false" style="width: 120px" data-test="setting-low" /> <span class="hint">{{ st.row?.unit }}</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="st.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="busy" data-test="setting-save" @click="saveSetting">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>

    <!-- 流水 -->
    <el-drawer v-model="lg.show" :title="lg.title" size="900px" data-test="ledger-drawer">
      <div class="toolbar">
        <el-select v-model="lg.changeType" clearable :placeholder="t('pharmacy.changeType')" style="width: 130px" @change="lg.page = 1; loadLedger()">
          <el-option v-for="c in ['INIT', 'IN', 'IMPORT', 'CHECK', 'DISPENSE', 'RETURN', 'IP_DISPENSE', 'IP_RETURN']" :key="c" :value="c" :label="enumLabel('stockChange', c)" />
        </el-select>
        <el-date-picker v-model="lg.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="lg.page = 1; loadLedger()" />
      </div>
      <el-table :data="lg.rows" size="small" border data-test="ledger-table">
        <el-table-column :label="t('pharmacy.time')" width="150"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
        <el-table-column v-if="!lg.drugCode" :label="t('pharmacy.drug')" min-width="160" prop="drugName" />
        <el-table-column :label="t('pharmacy.changeType')" width="100">
          <template #default="{ row }"><el-tag size="small" :type="CHANGE_TAG[row.changeType]">{{ enumLabel('stockChange', row.changeType) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.batchNo')" width="110">
          <template #default="{ row }">{{ row.batchNo === 'INIT' ? t('pharmacy.initBatch') : (row.batchNo ?? '') }}</template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.change')" width="90" align="right">
          <template #default="{ row }"><span :class="{ low: row.qtyChange < 0 }">{{ row.qtyChange > 0 ? '+' : '' }}{{ num(row.qtyChange) }}</span></template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.after')" width="100" align="right"><template #default="{ row }">{{ num(row.qtyAfter) }}{{ row.unit }}</template></el-table-column>
        <el-table-column :label="t('pharmacy.ref')" width="130" prop="refNo" />
        <el-table-column :label="t('pharmacy.remark')" min-width="120" prop="remark" show-overflow-tooltip />
        <el-table-column :label="t('pharmacy.operator')" width="90" prop="operatorName" />
      </el-table>
      <el-pagination v-model:current-page="lg.page" :page-size="lg.size" :total="lg.total" layout="total, prev, pager, next" style="margin-top: 8px" @current-change="loadLedger" />
    </el-drawer>

    <!-- 单据 -->
    <el-drawer v-model="dc.show" :title="t('pharmacy.docs')" size="820px" data-test="docs-drawer">
      <div class="toolbar">
        <el-radio-group v-model="dc.docType" size="small" @change="dc.page = 1; loadDocs()">
          <el-radio-button value="">{{ t('common.all') }}</el-radio-button>
          <el-radio-button value="IN">{{ enumLabel('stockDocType', 'IN') }}</el-radio-button>
          <el-radio-button value="CHECK">{{ enumLabel('stockDocType', 'CHECK') }}</el-radio-button>
        </el-radio-group>
      </div>
      <el-table :data="dc.rows" size="small" border highlight-current-row data-test="docs-table" @row-click="openDoc">
        <el-table-column :label="t('pharmacy.docNo')" width="130" prop="docNo" />
        <el-table-column :label="t('pharmacy.docType')" width="90"><template #default="{ row }">{{ enumLabel('stockDocType', row.docType) }}</template></el-table-column>
        <el-table-column :label="t('pharmacy.itemCount')" width="80" align="right" prop="itemCount" />
        <el-table-column :label="t('pharmacy.supplier')" min-width="120" prop="supplier" show-overflow-tooltip />
        <el-table-column :label="t('pharmacy.remark')" min-width="120" prop="remark" show-overflow-tooltip />
        <el-table-column :label="t('pharmacy.operator')" width="90" prop="operatorName" />
        <el-table-column :label="t('pharmacy.time')" width="150"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
      </el-table>
      <el-pagination v-model:current-page="dc.page" :page-size="dc.size" :total="dc.total" layout="total, prev, pager, next" style="margin-top: 8px" @current-change="loadDocs" />
      <template v-if="dc.detail">
        <h4>{{ dc.detail.doc.docNo }} · {{ enumLabel('stockDocType', dc.detail.doc.docType) }}</h4>
        <el-table :data="dc.detail.items" size="small" border data-test="doc-items">
          <el-table-column :label="t('pharmacy.drug')" min-width="180"><template #default="{ row }">{{ row.drugName }} <span class="hint">{{ row.spec }}</span></template></el-table-column>
          <el-table-column v-if="dc.detail.doc.docType === 'CHECK'" :label="t('pharmacy.bookQty')" width="90" align="right"><template #default="{ row }">{{ num(row.bookQty) }}</template></el-table-column>
          <el-table-column v-if="dc.detail.doc.docType === 'CHECK'" :label="t('pharmacy.actualQty')" width="90" align="right"><template #default="{ row }">{{ num(row.actualQty) }}</template></el-table-column>
          <el-table-column :label="dc.detail.doc.docType === 'CHECK' ? t('pharmacy.diff') : t('pharmacy.inQty')" width="100" align="right">
            <template #default="{ row }">{{ num(row.qty) }}{{ row.unit }}</template>
          </el-table-column>
          <el-table-column :label="t('pharmacy.after')" width="100" align="right"><template #default="{ row }">{{ num(row.qtyAfter) }}{{ row.unit }}</template></el-table-column>
          <el-table-column :label="t('pharmacy.remark')" min-width="100" prop="remark" />
        </el-table>
      </template>
    </el-drawer>
    <el-dialog v-model="lt.show" :title="lt.title" width="860px" data-test="lots-dialog">
      <el-table v-loading="lt.loading" :data="lt.rows" size="small" border data-test="lots-table">
        <el-table-column :label="t('pharmacy.batchNo')" width="130">
          <template #default="{ row }">{{ row?.id ? (row.batchNo === 'INIT' ? t('pharmacy.initBatch') : row.batchNo) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.produceDate')" prop="produceDate" width="110" />
        <el-table-column :label="t('store.expiryDate')" width="160">
          <template #default="{ row }">
            <template v-if="row?.id">{{ row.expiryDate ?? '' }}
              <el-tag v-if="row.expiryState === 'NEAR' || row.expiryState === 'EXPIRED'" :type="row.expiryState === 'EXPIRED' ? 'danger' : 'warning'" size="small">
                {{ enumLabel('expiryState', row.expiryState) }}</el-tag>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.onHand')" width="140" align="right">
          <template #default="{ row }">{{ row?.id ? qtyText(row.qty, row.unit, row.packQty, row.packUnit) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.baseCost')" width="110" align="right">
          <template #default="{ row }">{{ row?.id ? Number(row.costPrice).toFixed(4) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.lotSource')" min-width="100">
          <template #default="{ row }">{{ row?.id ? enumLabel('lotSource', row.source) : '' }}</template>
        </el-table-column>
        <el-table-column width="70">
          <template #default="{ row }"><el-button v-if="row?.id" link type="primary" data-test="lot-trace" @click="openTrace(row)">{{ t('pharmacy.trace') }}</el-button></template>
        </el-table-column>
      </el-table>
      <div class="hint-text">{{ t('pharmacy.lotsHint') }}</div>
    </el-dialog>
    <!-- 批号追溯 -->
    <el-dialog v-model="tr.show" width="980px" top="6vh" data-test="trace-dialog"
               :title="tr.d ? t('pharmacy.traceOf', { name: tr.d.lot.drugName, batch: tr.d.lot.batchNo === 'INIT' ? t('pharmacy.initBatch') : tr.d.lot.batchNo }) : t('pharmacy.trace')">
      <div v-loading="tr.loading">
        <div v-if="tr.d" class="trace-sum" data-test="trace-sum">
          <span>{{ t('pharmacy.onHand') }}：<b>{{ num(Number(tr.d.lot.qty)) }}{{ tr.d.lot.unit }}</b></span>
          <span>{{ t('pharmacy.traceDispensed') }}：<b>{{ num(Number(tr.d.dispensed)) }}{{ tr.d.lot.unit }}</b></span>
          <span>{{ t('pharmacy.traceReturned') }}：<b>{{ num(Number(tr.d.returned)) }}{{ tr.d.lot.unit }}</b></span>
          <span>{{ t('pharmacy.tracePatients') }}：<b>{{ tr.d.patientCount }}</b></span>
          <span v-if="tr.d.lot.expiryDate">{{ t('store.expiryDate') }}：{{ tr.d.lot.expiryDate }}</span>
        </div>
        <el-table :data="tr.d?.rows ?? []" size="small" border max-height="460" data-test="trace-table">
          <el-table-column :label="t('pharmacy.time')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.time) : '' }}</template></el-table-column>
          <el-table-column :label="t('pharmacy.changeType')" width="110">
            <template #default="{ row }"><el-tag v-if="row?.id" size="small" :type="CHANGE_TAG[row.changeType]">{{ enumLabel('stockChange', row.changeType) }}</el-tag></template>
          </el-table-column>
          <el-table-column :label="t('pharmacy.change')" width="90" align="right">
            <template #default="{ row }"><span v-if="row?.id" :class="{ low: Number(row.qtyChange) < 0 }">{{ Number(row.qtyChange) > 0 ? '+' : '' }}{{ num(Number(row.qtyChange)) }}</span></template>
          </el-table-column>
          <el-table-column :label="t('pharmacy.lotBalance')" width="90" align="right"><template #default="{ row }">{{ row?.id ? num(Number(row.lotQty)) : '' }}</template></el-table-column>
          <el-table-column :label="t('pharmacy.patient')" min-width="150">
            <template #default="{ row }"><template v-if="row?.patientName">{{ row.patientName }} <span class="muted">{{ row.patientNo }}</span></template></template>
          </el-table-column>
          <el-table-column :label="t('pharmacy.ref')" width="140" prop="refNo" />
          <el-table-column :label="t('pharmacy.remark')" min-width="110" prop="remark" show-overflow-tooltip />
          <el-table-column :label="t('pharmacy.operator')" width="90" prop="operatorName" />
        </el-table>
      </div>
    </el-dialog>

    <!-- 库存对账 -->
    <el-dialog v-model="rc.show" width="900px" top="6vh" :title="t('pharmacy.reconcileTitle')" data-test="reconcile-dialog">
      <div v-loading="rc.loading">
        <template v-if="rc.d">
          <el-alert :type="rc.d.errorCount ? 'error' : 'success'" :closable="false" show-icon data-test="reconcile-result"
                    :title="rc.d.errorCount ? t('pharmacy.reconcileBad', { n: rc.d.errorCount }) : t('pharmacy.reconcileOk')"
                    :description="t('pharmacy.reconcileRules')" />
          <div class="trace-sum">
            <span>{{ t('pharmacy.reconcileDrugs') }}：<b>{{ rc.d.drugCount }}</b></span>
            <span>{{ t('pharmacy.reconcileLots') }}：<b>{{ rc.d.lotCount }}</b>（{{ t('pharmacy.reconcileInitLots', { n: rc.d.initLotCount }) }}）</span>
            <span>{{ t('pharmacy.reconcileCost') }}：<b>{{ Number(rc.d.costAmount).toFixed(2) }}</b></span>
            <span class="muted">{{ t('pharmacy.checkedAt') }} {{ dateTime(rc.d.checkedAt) }}</span>
          </div>
          <el-table v-if="rc.d.issues.length" :data="rc.d.issues" size="small" border max-height="380" data-test="reconcile-issues">
            <el-table-column :label="t('pharmacy.issueKind')" width="150">
              <template #default="{ row }"><el-tag v-if="row" size="small" :type="row.level === 'ERROR' ? 'danger' : 'warning'">{{ enumLabel('reconcileKind', row.kind) }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('pharmacy.drug')" min-width="150" prop="drugName" />
            <el-table-column :label="t('pharmacy.batchNo')" width="110">
              <template #default="{ row }">{{ row?.batchNo === 'INIT' ? t('pharmacy.initBatch') : (row?.batchNo ?? '') }}</template>
            </el-table-column>
            <el-table-column :label="t('store.expiryDate')" width="100" prop="expiryDate" />
            <el-table-column :label="t('pharmacy.bookQty')" width="100" align="right"><template #default="{ row }">{{ row ? `${num(Number(row.expected))}${row.unit ?? ''}` : '' }}</template></el-table-column>
            <el-table-column :label="t('pharmacy.checkQty')" width="100" align="right">
              <template #default="{ row }">{{ row && row.kind !== 'EXPIRED' ? `${num(Number(row.actual))}${row.unit ?? ''}` : '' }}</template>
            </el-table-column>
          </el-table>
        </template>
      </div>
      <template #footer>
        <el-button @click="rc.show = false">{{ t('common.close') }}</el-button>
        <el-button type="primary" :loading="rc.loading" @click="openReconcile">{{ t('pharmacy.recheck') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.grow { flex: 1; }
.w100 { width: 100%; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.low { color: var(--el-color-danger); font-weight: 600; }
.hint-text { margin-top: 8px; color: var(--el-text-color-secondary); font-size: 12px; }
.trace-sum { display: flex; gap: 22px; flex-wrap: wrap; margin: 10px 0; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
