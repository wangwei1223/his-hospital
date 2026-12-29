<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import type { StoreXLine } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { num } from '@/views/opd/clinic/useClinic'
import { EXPIRY_TAG, batchText, money, price, unitOfLine } from './useStore'

/** 库房单据明细（只读）：出库 / 退库 / 退供应商 / 报损通用。 */
defineProps<{ lines: StoreXLine[]; showLotQty?: boolean }>()
const { t } = useI18n()
const { enumLabel } = useFormat()
</script>

<template>
  <el-table :data="lines" border size="small" max-height="440" data-test="xdoc-lines">
    <el-table-column label="#" prop="lineNo" width="40" />
    <el-table-column :label="t('store.item')" min-width="200">
      <template #default="{ row }"><template v-if="row?.id"><div>{{ row.itemName }}</div><div class="muted">{{ row.spec }} {{ row.manufacturer }}</div></template></template>
    </el-table-column>
    <el-table-column :label="t('store.batchNo')" width="120">
      <template #default="{ row }">{{ row?.id ? batchText(row.batchNo, t('pharmacy.initBatch')) : '' }}</template>
    </el-table-column>
    <el-table-column :label="t('store.expiryDate')" width="180">
      <template #default="{ row }">
        <template v-if="row?.id">{{ row.expiryDate ?? '' }}
          <el-tag v-if="row.expiryState === 'NEAR' || row.expiryState === 'EXPIRED'" :type="EXPIRY_TAG[row.expiryState]" size="small">{{ enumLabel('expiryState', row.expiryState) }}</el-tag>
        </template>
      </template>
    </el-table-column>
    <el-table-column :label="t('store.qty')" width="110" align="right">
      <template #default="{ row }">{{ row?.id ? `${num(Number(row.qty))}${unitOfLine(row)}` : '' }}</template>
    </el-table-column>
    <el-table-column :label="t('store.baseQty')" width="100" align="right">
      <template #default="{ row }">{{ row?.id ? `${num(Number(row.baseQty))}${row.unit ?? ''}` : '' }}</template>
    </el-table-column>
    <el-table-column v-if="showLotQty" :label="t('store.lotQty')" width="100" align="right">
      <template #default="{ row }">{{ row?.id && row.lotQty != null ? `${num(Number(row.lotQty))}${row.unit ?? ''}` : '' }}</template>
    </el-table-column>
    <el-table-column :label="t('store.costAmount')" width="100" align="right">
      <template #default="{ row }">{{ row?.id ? money(row.costAmount) : '' }}</template>
    </el-table-column>
    <el-table-column :label="t('store.retailPrice')" width="90" align="right">
      <template #default="{ row }">{{ row?.id ? price(row.retailPrice) : '' }}</template>
    </el-table-column>
    <el-table-column :label="t('store.retailAmount')" width="100" align="right">
      <template #default="{ row }">{{ row?.id ? money(row.retailAmount) : '' }}</template>
    </el-table-column>
    <el-table-column :label="t('common.remarks')" prop="remark" min-width="100" show-overflow-tooltip />
  </el-table>
</template>

<style scoped>
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
