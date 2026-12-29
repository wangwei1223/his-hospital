<script setup lang="ts">
import { onMounted } from 'vue'
import { useI18n } from 'vue-i18n'
import { useLocaleName } from '@/composables/useLocaleName'
import LedgerPanel from '@/views/store/LedgerPanel.vue'
import { usePharmacies } from './usePharmacy'

/** 药房进销存台账：期初 + 入库 / 发药 / 退库 / 盘点等 + 期末，可导出 Excel。 */
const { t } = useI18n()
const { ln } = useLocaleName()
const { list: pharmacies, current, load } = usePharmacies()
onMounted(load)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" style="width: 160px" data-test="pharmacy-select">
          <el-option v-for="p in pharmacies" :key="p.id" :value="p.id" :label="ln(p)" />
        </el-select>
        <b>{{ t('store.ledgerTab') }}</b>
      </div>
      <LedgerPanel v-if="current" :key="current" base="pharmacy" :dept-id="current" kind="DRUG" />
    </div>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 12px; align-items: center; margin-bottom: 12px; }
</style>
