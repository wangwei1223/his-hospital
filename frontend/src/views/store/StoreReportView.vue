<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { storeApi } from '@/api'
import type { PriceAdj } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { num } from '@/views/opd/clinic/useClinic'
import LedgerPanel from './LedgerPanel.vue'
import { money, price, useStores } from './useStore'

/** 库房报表：进销存台账（可导出 Excel）+ 调价损益（零售价变动时各库房、药房在库数量 × 差价）。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const { list: stores, current, kind, kinds, load: loadStores } = useStores()
const tab = ref<'ledger' | 'adj'>('ledger')

const aq = reactive({ keyword: '', range: [] as string[], page: 1, size: 20 })
const adj = reactive({ rows: [] as PriceAdj[], total: 0, gain: 0 as number | string, loss: 0 as number | string, loading: false, running: false })
async function loadAdj() {
  adj.loading = true
  try {
    const r = await storeApi.priceAdj({ kind: kind.value, keyword: aq.keyword.trim() || undefined, from: aq.range?.[0], to: aq.range?.[1], page: aq.page, size: aq.size })
    Object.assign(adj, { rows: r.page.records, total: r.page.total, gain: r.gain, loss: r.loss })
  } finally { adj.loading = false }
}
function searchAdj() { aq.page = 1; loadAdj() }
async function runAdj() {
  adj.running = true
  try {
    const r = await storeApi.runPriceAdj()
    ElMessage.success(t('store.adjRunDone', { n: r.created }))
    searchAdj()
  } finally { adj.running = false }
}
const net = computed(() => Number(adj.gain) - Number(adj.loss))
const deptName = (d: { deptName?: string | null }) => d.deptName ?? ''

watch(tab, (v) => { if (v === 'adj') searchAdj() })
watch(kind, () => { if (tab.value === 'adj') searchAdj() })
onMounted(loadStores)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" style="width: 180px" data-test="report-store">
          <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="ln(s)" />
        </el-select>
        <el-select v-if="kinds.length > 1" v-model="kind" style="width: 100px" data-test="report-kind">
          <el-option v-for="k in kinds" :key="k" :value="k" :label="enumLabel('storeKind', k)" />
        </el-select>
        <el-radio-group v-model="tab" data-test="report-tab">
          <el-radio-button value="ledger">{{ t('store.ledgerTab') }}</el-radio-button>
          <el-radio-button value="adj">{{ t('store.adjTab') }}</el-radio-button>
        </el-radio-group>
      </div>
      <el-alert v-if="!stores.length" type="info" :closable="false" :title="t('store.noStore')" />

      <LedgerPanel v-if="tab === 'ledger' && current" :key="current + kind" base="store" :dept-id="current" :kind="kind" />

      <template v-else-if="tab === 'adj'">
        <div class="toolbar">
          <el-input v-model="aq.keyword" clearable :placeholder="t('store.itemSearch')" style="width: 200px" @keyup.enter="searchAdj" @clear="searchAdj" />
          <el-date-picker v-model="aq.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="searchAdj" />
          <el-button @click="searchAdj">{{ t('common.search') }}</el-button>
          <span class="sum" data-test="adj-sum">
            {{ t('store.adjGain') }} <b class="gain">{{ money(adj.gain) }}</b> · {{ t('store.adjLoss') }} <b class="loss">{{ money(adj.loss) }}</b>
            · {{ t('store.adjNet') }} <b :class="net >= 0 ? 'gain' : 'loss'">{{ money(net) }}</b>
          </span>
          <span class="flex1" />
          <el-button v-if="auth.has('store:report')" :loading="adj.running" data-test="adj-run" @click="runAdj">{{ t('store.adjRun') }}</el-button>
        </div>
        <div class="hint">{{ t('store.adjHint') }}</div>
        <el-table v-loading="adj.loading" :data="adj.rows" border stripe row-key="id" data-test="adj-table">
          <el-table-column type="expand">
            <template #default="{ row }">
              <el-table v-if="row?.id" :data="row.depts" size="small" class="sub" data-test="adj-depts">
                <el-table-column :label="t('store.adjDept')" min-width="160"><template #default="{ row: d }">{{ d ? deptName(d) : '' }}</template></el-table-column>
                <el-table-column :label="t('store.adjDeptKind')" width="100"><template #default="{ row: d }">{{ d ? enumLabel('checkDeptKind', d.deptKind) : '' }}</template></el-table-column>
                <el-table-column :label="t('store.adjQty')" width="120" align="right"><template #default="{ row: d }">{{ d ? `${num(d.qty)}${row.unit ?? ''}` : '' }}</template></el-table-column>
                <el-table-column :label="t('store.adjAmount')" width="120" align="right"><template #default="{ row: d }">{{ d ? money(d.amount) : '' }}</template></el-table-column>
              </el-table>
            </template>
          </el-table-column>
          <el-table-column :label="t('store.adjEffectiveAt')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.effectiveAt) : '' }}</template></el-table-column>
          <el-table-column :label="t('store.item')" min-width="200">
            <template #default="{ row }"><template v-if="row?.id">{{ ln({ name: row.itemName, nameEn: row.itemNameEn }) }} <span class="muted">{{ row.spec }}</span></template></template>
          </el-table-column>
          <el-table-column :label="t('store.unit')" prop="unit" width="60" />
          <el-table-column :label="t('store.oldPrice')" width="100" align="right"><template #default="{ row }">{{ row?.id ? price(row.oldPrice) : '' }}</template></el-table-column>
          <el-table-column :label="t('store.newPrice')" width="100" align="right"><template #default="{ row }">{{ row?.id ? price(row.newPrice) : '' }}</template></el-table-column>
          <el-table-column :label="t('store.adjQty')" width="110" align="right"><template #default="{ row }">{{ row?.id ? num(row.totalQty) : '' }}</template></el-table-column>
          <el-table-column :label="t('store.adjAmount')" width="120" align="right">
            <template #default="{ row }"><span v-if="row?.id" :class="Number(row.amount) >= 0 ? 'gain' : 'loss'" data-test="adj-amount">{{ money(row.amount) }}</span></template>
          </el-table-column>
        </el-table>
        <el-pagination v-model:current-page="aq.page" v-model:page-size="aq.size" class="pager" layout="total, sizes, prev, pager, next"
                       :total="adj.total" :page-sizes="[20, 50, 100]" @current-change="loadAdj" @size-change="searchAdj" />
      </template>
    </div>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.pager { margin-top: 10px; justify-content: flex-end; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; margin-bottom: 8px; }
.sum { font-size: 13px; margin-left: 8px; }
.gain { color: var(--el-color-success); }
.loss { color: var(--el-color-danger); }
.sub { margin: 0 40px; width: auto; }
</style>
