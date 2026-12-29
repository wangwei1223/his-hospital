<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import type { LotUse } from '@/api/types'
import { num } from '@/views/opd/clinic/useClinic'

/** 发药明细的批次：批号 ×发出数量，已退回的标“退 n”。期初批次显示“期初”。 */
defineProps<{ lots?: LotUse[] | null; unit?: string | null }>()
const { t } = useI18n()
</script>

<template>
  <span v-if="lots?.length" class="lots" data-test="lot-use">
    <span v-for="l in lots" :key="l.lotId" class="lot">
      {{ l.batchNo === 'INIT' ? t('pharmacy.initBatch') : l.batchNo }} ×{{ num(Number(l.dispensed)) }}{{ unit ?? '' }}
      <span v-if="Number(l.returned) > 0" class="ret">{{ t('pharmacy.lotReturned', { n: num(Number(l.returned)) }) }}</span>
    </span>
  </span>
</template>

<style scoped>
.lots { display: inline-flex; flex-wrap: wrap; gap: 2px 10px; font-size: 12px; }
.lot { white-space: nowrap; }
.ret { color: var(--el-color-warning-dark-2); margin-left: 2px; }
</style>
