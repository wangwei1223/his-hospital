<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { storeApi } from '@/api'
import type { StoreLog, StoreLot, StoreReconcile, StoreSummary, StoreTrace } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { num } from '@/views/opd/clinic/useClinic'
import { qtyText } from '@/views/pharmacy/usePharmacy'
import { EXPIRY_TAG, STORE_CHANGE_TAG, XDOC_TAG, batchText, money, price, useStores } from './useStore'

/** 库房库存：按品种汇总 / 批次明细（近效期筛选）/ 库存流水。数量按最小单位，能整除时附带包装数。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const { list: stores, current, kind, kinds, load: loadStores } = useStores()
const tab = ref<'summary' | 'lots' | 'logs'>('summary')
const itemLabel = (r: { itemName: string; itemNameEn?: string | null }) => ln({ name: r.itemName, nameEn: r.itemNameEn ?? undefined })

const sq = reactive({ keyword: '', page: 1, size: 20, total: 0, rows: [] as StoreSummary[], loading: false })
const lq = reactive({ keyword: '', itemCode: '', itemName: '', expiry: '', empty: false, page: 1, size: 20, total: 0, rows: [] as StoreLot[], loading: false })
const gq = reactive({ itemCode: '', itemName: '', changeType: '', range: [] as string[], page: 1, size: 20, total: 0, rows: [] as StoreLog[], loading: false })

async function loadSummary() {
  if (!current.value) return
  sq.loading = true
  try {
    const r = await storeApi.summary({ storeId: current.value, kind: kind.value, keyword: sq.keyword.trim() || undefined, page: sq.page, size: sq.size })
    sq.rows = r.records; sq.total = r.total
  } finally { sq.loading = false }
}
async function loadLots() {
  if (!current.value) return
  lq.loading = true
  try {
    const r = await storeApi.lots({ storeId: current.value, kind: kind.value, keyword: lq.keyword.trim() || undefined, itemCode: lq.itemCode || undefined,
      expiry: lq.expiry || undefined, empty: lq.empty, page: lq.page, size: lq.size })
    lq.rows = r.records; lq.total = r.total
  } finally { lq.loading = false }
}
async function loadLogs() {
  if (!current.value) return
  gq.loading = true
  try {
    const r = await storeApi.logs({ storeId: current.value, kind: kind.value, itemCode: gq.itemCode || undefined, changeType: gq.changeType || undefined,
      from: gq.range[0], to: gq.range[1], page: gq.page, size: gq.size })
    gq.rows = r.records; gq.total = r.total
  } finally { gq.loading = false }
}
function reload() {
  if (tab.value === 'summary') { sq.page = 1; loadSummary() }
  else if (tab.value === 'lots') { lq.page = 1; loadLots() }
  else { gq.page = 1; loadLogs() }
}
function showLots(r: StoreSummary) { Object.assign(lq, { itemCode: r.itemCode, itemName: itemLabel(r), keyword: '', page: 1 }); tab.value = 'lots' }
function showLogs(r: { itemCode: string; itemName: string; itemNameEn?: string | null }) {
  Object.assign(gq, { itemCode: r.itemCode, itemName: itemLabel(r), page: 1 }); tab.value = 'logs'
}
watch([current, kind], () => { lq.itemCode = ''; gq.itemCode = ''; reload() })
watch(tab, reload)

onMounted(async () => { await loadStores(); reload() })

// ---------------------------------------------------------------- 批号追溯 / 库存对账
const tr = reactive({ show: false, loading: false, d: undefined as StoreTrace | undefined })
async function openTrace(l: StoreLot) {
  Object.assign(tr, { show: true, loading: true, d: undefined })
  try { tr.d = await storeApi.trace(l.id) } finally { tr.loading = false }
}
const rc = reactive({ show: false, loading: false, d: undefined as StoreReconcile | undefined })
async function openReconcile() {
  Object.assign(rc, { show: true, loading: true, d: undefined })
  try { rc.d = await storeApi.reconcile(current.value, kind.value) } finally { rc.loading = false }
}
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" style="width: 140px" data-test="st-store">
          <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="ln(s)" />
        </el-select>
        <el-radio-group v-if="kinds.length > 1" v-model="kind">
          <el-radio-button v-for="k in kinds" :key="k" :value="k">{{ enumLabel('storeKind', k) }}</el-radio-button>
        </el-radio-group>
        <span class="flex1" />
        <el-button v-if="current" plain data-test="st-reconcile" @click="openReconcile">{{ t('store.reconcile') }}</el-button>
      </div>
      <el-alert v-if="!stores.length" type="info" :closable="false" :title="t('store.noStore')" />
      <el-tabs v-model="tab">
        <el-tab-pane :label="t('store.tabSummary')" name="summary">
          <div class="toolbar">
            <el-input v-model="sq.keyword" :placeholder="t('store.itemKeyword')" clearable style="width: 220px" @keyup.enter="reload" />
            <el-button type="primary" @click="reload">{{ t('common.search') }}</el-button>
          </div>
          <el-table v-loading="sq.loading" :data="sq.rows" border stripe data-test="st-summary">
            <el-table-column :label="t('common.code')" prop="itemCode" width="100" />
            <el-table-column :label="t('store.item')" min-width="200">
              <template #default="{ row }"><template v-if="row?.itemCode"><div>{{ itemLabel(row) }}</div><div class="muted">{{ row.spec }} {{ row.manufacturer }}</div></template></template>
            </el-table-column>
            <el-table-column :label="t('store.stockQty')" width="150" align="right">
              <template #default="{ row }">{{ row?.itemCode ? qtyText(row.qty, row.unit, row.packQty, row.packUnit) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('store.lots')" prop="lots" width="70" align="right" />
            <el-table-column :label="t('store.nearestExpiry')" width="150">
              <template #default="{ row }">
                <template v-if="row?.itemCode">{{ row.nearestExpiry ?? '' }}
                  <el-tag v-if="row.expiryState === 'NEAR' || row.expiryState === 'EXPIRED'" :type="EXPIRY_TAG[row.expiryState]" size="small">{{ enumLabel('expiryState', row.expiryState) }}</el-tag>
                </template>
              </template>
            </el-table-column>
            <el-table-column :label="t('store.costAmount')" width="110" align="right">
              <template #default="{ row }">{{ row?.itemCode ? money(row.costAmount) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('store.retailPrice')" width="100" align="right">
              <template #default="{ row }">{{ row?.itemCode ? price(row.retailPrice) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('store.retailAmount')" width="110" align="right">
              <template #default="{ row }">{{ row?.itemCode ? money(row.retailAmount) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" width="130">
              <template #default="{ row }">
                <template v-if="row?.itemCode">
                  <el-button link type="primary" data-test="st-lots" @click="showLots(row)">{{ t('store.lots') }}</el-button>
                  <el-button link type="primary" @click="showLogs(row)">{{ t('store.ledger') }}</el-button>
                </template>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination v-model:current-page="sq.page" v-model:page-size="sq.size" class="pager" layout="total, sizes, prev, pager, next"
                         :total="sq.total" :page-sizes="[20, 50, 100]" @current-change="loadSummary" @size-change="reload" />
        </el-tab-pane>

        <el-tab-pane :label="t('store.tabLots')" name="lots">
          <div class="toolbar">
            <el-tag v-if="lq.itemCode" closable data-test="st-lot-filter" @close="lq.itemCode = ''; reload()">{{ lq.itemName }}</el-tag>
            <el-input v-else v-model="lq.keyword" :placeholder="t('store.lotKeyword')" clearable style="width: 220px" @keyup.enter="reload" />
            <el-checkbox v-model="lq.expiry" true-value="NEAR" false-value="" data-test="st-near" @change="reload">{{ t('store.nearOnly') }}</el-checkbox>
            <el-checkbox v-model="lq.empty" @change="reload">{{ t('store.showEmpty') }}</el-checkbox>
            <el-button type="primary" @click="reload">{{ t('common.search') }}</el-button>
          </div>
          <el-table v-loading="lq.loading" :data="lq.rows" border stripe data-test="st-lot-table">
            <el-table-column :label="t('store.item')" min-width="190">
              <template #default="{ row }"><template v-if="row?.id"><div>{{ itemLabel(row) }}</div><div class="muted">{{ row.spec }} {{ row.manufacturer }}</div></template></template>
            </el-table-column>
            <el-table-column :label="t('store.batchNo')" prop="batchNo" width="140" show-overflow-tooltip />
            <el-table-column :label="t('store.produceDate')" prop="produceDate" width="120" />
            <el-table-column :label="t('store.expiryDate')" width="150">
              <template #default="{ row }">
                <template v-if="row?.id">{{ row.expiryDate ?? '' }}
                  <el-tag v-if="row.expiryState === 'NEAR' || row.expiryState === 'EXPIRED'" :type="EXPIRY_TAG[row.expiryState]" size="small" data-test="st-lot-near">
                    {{ enumLabel('expiryState', row.expiryState) }}</el-tag>
                </template>
              </template>
            </el-table-column>
            <el-table-column :label="t('store.stockQty')" width="140" align="right">
              <template #default="{ row }">{{ row?.id ? qtyText(row.qty, row.unit, row.packQty, row.packUnit) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('store.baseCost')" width="120" align="right">
              <template #default="{ row }">{{ row?.id ? price(row.costPrice, 6) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('store.costAmount')" width="100" align="right">
              <template #default="{ row }">{{ row?.id ? money(row.costAmount) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('store.retailAmount')" width="100" align="right">
              <template #default="{ row }">{{ row?.id ? money(row.retailAmount) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('store.supplier')" prop="supplierName" min-width="150" />
            <el-table-column :label="t('common.actions')" width="120">
              <template #default="{ row }">
                <template v-if="row?.id">
                  <el-button link type="primary" @click="showLogs(row)">{{ t('store.ledger') }}</el-button>
                  <el-button link type="primary" data-test="st-trace" @click="openTrace(row)">{{ t('store.trace') }}</el-button>
                </template>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination v-model:current-page="lq.page" v-model:page-size="lq.size" class="pager" layout="total, sizes, prev, pager, next"
                         :total="lq.total" :page-sizes="[20, 50, 100]" @current-change="loadLots" @size-change="reload" />
        </el-tab-pane>

        <el-tab-pane :label="t('store.tabLogs')" name="logs">
          <div class="toolbar">
            <el-tag v-if="gq.itemCode" closable @close="gq.itemCode = ''; reload()">{{ gq.itemName }}</el-tag>
            <el-select v-model="gq.changeType" clearable :placeholder="t('store.changeType')" style="width: 130px" @change="reload">
              <el-option v-for="c in Object.keys(STORE_CHANGE_TAG)" :key="c" :value="c" :label="enumLabel('storeChange', c)" />
            </el-select>
            <el-date-picker v-model="gq.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="reload" />
            <el-button type="primary" @click="reload">{{ t('common.search') }}</el-button>
          </div>
          <el-table v-loading="gq.loading" :data="gq.rows" border stripe data-test="st-log-table">
            <el-table-column :label="t('store.time')" width="150">
              <template #default="{ row }">{{ row?.id ? dateTime(row.createdAt) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('store.item')" prop="itemName" min-width="180" />
            <el-table-column :label="t('store.batchNo')" prop="batchNo" width="120" />
            <el-table-column :label="t('store.changeType')" width="100">
              <template #default="{ row }"><el-tag v-if="row?.id" :type="STORE_CHANGE_TAG[row.changeType] ?? 'info'" size="small">{{ enumLabel('storeChange', row.changeType) }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('store.qtyChange')" width="110" align="right">
              <template #default="{ row }">{{ row?.id ? `${Number(row.qtyChange) > 0 ? '+' : ''}${num(Number(row.qtyChange))}${row.unit ?? ''}` : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('store.qtyAfter')" width="110" align="right">
              <template #default="{ row }">{{ row?.id ? `${num(Number(row.qtyAfter))}${row.unit ?? ''}` : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('store.docNo')" prop="refNo" width="140" />
            <el-table-column :label="t('common.remarks')" prop="remark" min-width="120" />
            <el-table-column :label="t('store.operator')" prop="operatorName" width="90" />
          </el-table>
          <el-pagination v-model:current-page="gq.page" v-model:page-size="gq.size" class="pager" layout="total, sizes, prev, pager, next"
                         :total="gq.total" :page-sizes="[20, 50, 100]" @current-change="loadLogs" @size-change="reload" />
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 批号追溯 -->
    <el-dialog v-model="tr.show" width="1000px" top="5vh" data-test="st-trace-dialog"
               :title="tr.d ? t('store.traceOf', { name: itemLabel(tr.d.lot), batch: batchText(tr.d.lot.batchNo, t('pharmacy.initBatch')) }) : t('store.trace')">
      <div v-loading="tr.loading">
        <template v-if="tr.d">
          <div class="sum">
            <span>{{ t('store.stockQty') }}：<b>{{ qtyText(tr.d.lot.qty, tr.d.lot.unit, tr.d.lot.packQty, tr.d.lot.packUnit) }}</b></span>
            <span>{{ t('store.expiryDate') }}：{{ tr.d.lot.expiryDate ?? '-' }}</span>
            <span>{{ t('store.supplier') }}：{{ tr.d.lot.supplierName ?? '-' }}</span>
            <span>{{ t('store.baseCost') }}：{{ price(tr.d.lot.costPrice, 6) }}</span>
          </div>
          <template v-if="kind === 'DRUG'">
            <h4 class="sub">{{ t('store.tracePharmacies') }}</h4>
            <el-table :data="tr.d.pharmacies" size="small" border :empty-text="t('store.traceNoPharmacy')" data-test="st-trace-spread">
              <el-table-column :label="t('store.targetPharmacy')" min-width="120">
                <template #default="{ row }">{{ row?.pharmacyId ? ln({ name: row.pharmacyName ?? "", nameEn: row.pharmacyNameEn }) : "" }}</template>
              </el-table-column>
              <el-table-column :label="t('store.traceReceived')" min-width="130" align="right"><template #default="{ row }">{{ row?.lotId ? num(Number(row.received)) : '' }}</template></el-table-column>
              <el-table-column :label="t('store.traceBack')" min-width="130" align="right"><template #default="{ row }">{{ row?.lotId ? num(Number(row.back)) : '' }}</template></el-table-column>
              <el-table-column :label="t('store.traceDispensed')" min-width="130" align="right"><template #default="{ row }">{{ row?.lotId ? num(Number(row.dispensed) - Number(row.returned)) : '' }}</template></el-table-column>
              <el-table-column :label="t('store.traceTimes')" min-width="110" align="right" prop="times" />
              <el-table-column :label="t('store.traceLeft')" min-width="130" align="right"><template #default="{ row }">{{ row?.lotId ? num(Number(row.qty)) : '' }}</template></el-table-column>
            </el-table>
            <div class="muted mt6">{{ t('store.traceHint', { unit: tr.d.lot.unit ?? '' }) }}</div>
          </template>
          <h4 class="sub">{{ t('store.traceLedger') }}</h4>
          <el-table :data="tr.d.logs" size="small" border max-height="300" data-test="st-trace-logs">
            <el-table-column :label="t('store.time')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.createdAt) : '' }}</template></el-table-column>
            <el-table-column :label="t('store.changeType')" width="150">
              <template #default="{ row }"><el-tag v-if="row?.id" :type="STORE_CHANGE_TAG[row.changeType] ?? 'info'" size="small">{{ enumLabel('storeChange', row.changeType) }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('store.qtyChange')" width="100" align="right">
              <template #default="{ row }">{{ row?.id ? `${Number(row.qtyChange) > 0 ? '+' : ''}${num(Number(row.qtyChange))}` : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('store.qtyAfter')" width="100" align="right"><template #default="{ row }">{{ row?.id ? num(Number(row.qtyAfter)) : '' }}</template></el-table-column>
            <el-table-column :label="t('store.docNo')" prop="refNo" width="140" />
            <el-table-column :label="t('common.remarks')" prop="remark" min-width="120" show-overflow-tooltip />
            <el-table-column :label="t('store.operator')" prop="operatorName" width="90" />
          </el-table>
        </template>
      </div>
    </el-dialog>

    <!-- 库存对账 -->
    <el-dialog v-model="rc.show" width="920px" top="5vh" :title="t('store.reconcileTitle')" data-test="st-reconcile-dialog">
      <div v-loading="rc.loading">
        <template v-if="rc.d">
          <el-alert :type="rc.d.errorCount ? 'error' : 'success'" :closable="false" show-icon data-test="st-reconcile-result"
                    :title="rc.d.errorCount ? t('pharmacy.reconcileBad', { n: rc.d.errorCount }) : t('pharmacy.reconcileOk')"
                    :description="t('store.reconcileRules')" />
          <div class="sum">
            <span>{{ t('store.reconcileItems') }}：<b>{{ rc.d.itemCount }}</b></span>
            <span>{{ t('pharmacy.reconcileLots') }}：<b>{{ rc.d.lotCount }}</b></span>
            <span>{{ t('pharmacy.reconcileCost') }}：<b>{{ money(rc.d.costAmount) }}</b></span>
            <span>{{ t('store.openDocs') }}：<b>{{ rc.d.openDocs }}</b></span>
            <span class="muted">{{ t('pharmacy.checkedAt') }} {{ dateTime(rc.d.checkedAt) }}</span>
          </div>
          <el-table v-if="rc.d.issues.length" :data="rc.d.issues" size="small" border max-height="260" data-test="st-reconcile-issues">
            <el-table-column :label="t('pharmacy.issueKind')" width="150">
              <template #default="{ row }"><el-tag v-if="row" size="small" :type="row.level === 'ERROR' ? 'danger' : 'warning'">{{ enumLabel('reconcileKind', row.kind) }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('store.item')" min-width="150" prop="itemName" />
            <el-table-column :label="t('store.batchNo')" width="120" prop="batchNo" />
            <el-table-column :label="t('store.expiryDate')" width="100" prop="expiryDate" />
            <el-table-column :label="t('pharmacy.bookQty')" width="100" align="right"><template #default="{ row }">{{ row ? `${num(Number(row.expected))}${row.unit ?? ''}` : '' }}</template></el-table-column>
            <el-table-column :label="t('pharmacy.checkQty')" width="100" align="right">
              <template #default="{ row }">{{ row && row.kind !== 'EXPIRED' ? `${num(Number(row.actual))}${row.unit ?? ''}` : '' }}</template>
            </el-table-column>
          </el-table>
          <template v-if="rc.d.transit.length">
            <h4 class="sub">{{ t('store.transit') }}</h4>
            <el-table :data="rc.d.transit" size="small" border data-test="st-transit">
              <el-table-column :label="t('store.docNo')" prop="docNo" width="150" />
              <el-table-column :label="t('store.docType')" width="110"><template #default="{ row }">{{ row?.id ? enumLabel('storeDocType', row.docType) : '' }}</template></el-table-column>
              <el-table-column :label="t('store.transitDept')" prop="deptName" min-width="120" />
              <el-table-column :label="t('store.lineCount')" prop="itemCount" width="70" align="right" />
              <el-table-column :label="t('store.costAmount')" width="100" align="right"><template #default="{ row }">{{ row?.id ? money(row.costAmount) : '' }}</template></el-table-column>
              <el-table-column :label="t('store.transitSince')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.since) : '' }}</template></el-table-column>
              <el-table-column :label="t('common.status')" width="100">
                <template #default="{ row }"><el-tag v-if="row?.id" size="small" :type="XDOC_TAG[row.status]">{{ row.docType === 'RET' ? t('store.awaitReceipt') : t('store.awaitPharmacy') }}</el-tag></template>
              </el-table-column>
            </el-table>
          </template>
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
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.pager { margin-top: 12px; justify-content: flex-end; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.flex1 { flex: 1; }
.sum { display: flex; gap: 22px; flex-wrap: wrap; margin: 10px 0; }
.sub { margin: 14px 0 6px; font-size: 14px; }
.mt6 { margin-top: 6px; }
</style>
