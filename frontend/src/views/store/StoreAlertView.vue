<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { storeApi } from '@/api'
import type { StoreAlerts } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { num } from '@/views/opd/clinic/useClinic'
import { qtyText } from '@/views/pharmacy/usePharmacy'
import { EXPIRY_TAG, LICENSE_TAG, batchText, money, useStores } from './useStore'

/** 库存预警（MAT-04）：过期、近效期批次，低于下限 / 高于上限，供应商证照到期。 */
const { t } = useI18n()
const { enumLabel } = useFormat()
const { ln } = useLocaleName()
const { list: stores, current, kind, kinds, load: loadStores } = useStores()
const data = ref<StoreAlerts | null>(null)
const loading = ref(false)
const tab = ref('expired')

async function load() {
  if (!current.value) return
  loading.value = true
  try { data.value = await storeApi.alerts(current.value, kind.value) } finally { loading.value = false }
}
watch([current, kind], load)
onMounted(async () => { await loadStores(); load() })

const counts = computed(() => ({ expired: data.value?.expired.length ?? 0, near: data.value?.near.length ?? 0, low: data.value?.low.length ?? 0,
  over: data.value?.over.length ?? 0, licenses: data.value?.licenses.length ?? 0 }))
const lots = computed(() => (tab.value === 'expired' ? data.value?.expired : data.value?.near) ?? [])
const limits = computed(() => (tab.value === 'low' ? data.value?.low : data.value?.over) ?? [])
const daysLeft = (d?: string | null) => (d ? Math.ceil((new Date(d + 'T00:00:00').getTime() - new Date().setHours(0, 0, 0, 0)) / 86400000) : null)
const lotQty = (r: { qty: number | string; unit?: string | null; packQty?: number | string | null; packUnit?: string | null }) => qtyText(r.qty, r.unit, r.packQty, r.packUnit)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" style="width: 180px" data-test="alert-store">
          <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="ln(s)" />
        </el-select>
        <el-select v-if="kinds.length > 1" v-model="kind" style="width: 100px" data-test="alert-kind">
          <el-option v-for="k in kinds" :key="k" :value="k" :label="enumLabel('storeKind', k)" />
        </el-select>
        <el-button icon="Refresh" @click="load">{{ t('common.refresh') }}</el-button>
        <span class="hint">{{ t('store.alertHint') }}</span>
      </div>
      <el-alert v-if="!stores.length" type="info" :closable="false" :title="t('store.noStore')" />
      <div class="tiles" data-test="alert-tiles">
        <div v-for="k in ['expired', 'near', 'low', 'over', 'licenses'] as const" :key="k" class="tile" :class="[k, { on: tab === k }]"
             :data-test="`alert-tile-${k}`" @click="tab = k">
          <div class="n">{{ counts[k] }}</div>
          <div class="l">{{ t(`store.alert.${k}`) }}</div>
        </div>
      </div>

      <el-table v-if="tab === 'expired' || tab === 'near'" v-loading="loading" :data="lots" border stripe data-test="alert-lots">
        <el-table-column :label="t('store.item')" min-width="220">
          <template #default="{ row }"><template v-if="row?.id"><div>{{ ln({ name: row.itemName, nameEn: row.itemNameEn }) }}</div><div class="muted">{{ row.spec }} {{ row.manufacturer }}</div></template></template>
        </el-table-column>
        <el-table-column :label="t('store.batchNo')" width="130"><template #default="{ row }">{{ row?.id ? batchText(row.batchNo, t('pharmacy.initBatch')) : '' }}</template></el-table-column>
        <el-table-column :label="t('store.expiryDate')" width="210">
          <template #default="{ row }">
            <template v-if="row?.id">{{ row.expiryDate }}
              <el-tag :type="EXPIRY_TAG[row.expiryState]" size="small" effect="plain">{{
                (daysLeft(row.expiryDate) ?? 0) < 0 ? t('store.expiredDays', { n: -(daysLeft(row.expiryDate) ?? 0) }) : t('store.daysLeft', { n: daysLeft(row.expiryDate) }) }}</el-tag>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.lotQty')" width="140" align="right"><template #default="{ row }">{{ row?.id ? lotQty(row) : '' }}</template></el-table-column>
        <el-table-column :label="t('store.costAmount')" width="130" align="right"><template #default="{ row }">{{ row?.id ? money(row.costAmount) : '' }}</template></el-table-column>
        <el-table-column :label="t('store.location')" prop="location" width="90" />
        <el-table-column :label="t('store.supplier')" prop="supplierName" min-width="160" show-overflow-tooltip />
      </el-table>

      <el-table v-else-if="tab === 'low' || tab === 'over'" v-loading="loading" :data="limits" border stripe data-test="alert-limits">
        <el-table-column :label="t('store.item')" min-width="220">
          <template #default="{ row }"><template v-if="row?.id">{{ ln({ name: row.itemName, nameEn: row.itemNameEn }) }} <span class="muted">{{ row.spec }}</span></template></template>
        </el-table-column>
        <el-table-column :label="t('store.usableQty')" width="150" align="right"><template #default="{ row }">{{ row?.id ? lotQty({ ...row, qty: row.stockQty }) : '' }}</template></el-table-column>
        <el-table-column :label="t('store.lowLimit')" width="110" align="right"><template #default="{ row }">{{ row?.lowLimit != null ? `${num(row.lowLimit)}${row.unit ?? ''}` : '' }}</template></el-table-column>
        <el-table-column :label="t('store.highLimit')" width="110" align="right"><template #default="{ row }">{{ row?.highLimit != null ? `${num(row.highLimit)}${row.unit ?? ''}` : '' }}</template></el-table-column>
        <el-table-column :label="tab === 'low' ? t('store.shortQty') : t('store.overQty')" width="120" align="right">
          <template #default="{ row }">
            <template v-if="row?.id">{{ tab === 'low' ? num(Number(row.lowLimit) - Number(row.stockQty)) : num(Number(row.stockQty) - Number(row.highLimit)) }}{{ row.unit }}</template>
          </template>
        </el-table-column>
      </el-table>

      <el-table v-else v-loading="loading" :data="data?.licenses ?? []" border stripe data-test="alert-licenses">
        <el-table-column :label="t('store.supplierCode')" prop="code" width="110" />
        <el-table-column :label="t('store.supplier')" prop="name" min-width="200" />
        <el-table-column :label="t('store.licenseNo')" prop="licenseNo" width="180" />
        <el-table-column :label="t('store.licenseExpiry')" width="120" prop="licenseExpiry" />
        <el-table-column :label="t('common.status')" width="100">
          <template #default="{ row }"><el-tag v-if="row?.id" :type="LICENSE_TAG[row.licenseState]" size="small">{{ enumLabel('licenseState', row.licenseState) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('store.contact')" prop="contact" width="100" />
        <el-table-column :label="t('store.phone')" prop="phone" width="130" />
      </el-table>
    </div>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.tiles { display: flex; gap: 12px; margin-bottom: 12px; flex-wrap: wrap; }
.tile { width: 150px; padding: 10px 14px; border: 1px solid var(--el-border-color); border-radius: 6px; cursor: pointer; }
.tile.on { border-color: var(--el-color-primary); box-shadow: 0 0 0 1px var(--el-color-primary) inset; }
.tile .n { font-size: 24px; font-weight: 600; }
.tile .l { color: var(--el-text-color-secondary); font-size: 13px; }
.tile.expired .n { color: var(--el-color-danger); }
.tile.near .n, .tile.licenses .n { color: var(--el-color-warning); }
.tile.low .n { color: var(--el-color-danger); }
.tile.over .n { color: var(--el-color-primary); }
</style>
