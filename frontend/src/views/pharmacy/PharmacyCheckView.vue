<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useI18n } from 'vue-i18n'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import CheckPanel from '@/views/store/CheckPanel.vue'
import { usePharmacies } from './usePharmacy'

/** 药房盘点：按批次全盘 / 抽盘，制单 + 审核两步（MAT-03）；审核时调整药房批次。 */
const { t } = useI18n()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('pharmacy:stock:check'))
const canReview = computed(() => auth.has('pharmacy:check:review'))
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
        <span class="hint">{{ t('store.checkHint') }}</span>
      </div>
      <CheckPanel v-if="current" :key="current" base="pharmacy" :dept-id="current" kind="DRUG" :can-edit="canEdit" :can-review="canReview" />
    </div>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
