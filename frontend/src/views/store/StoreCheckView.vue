<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useI18n } from 'vue-i18n'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import CheckPanel from './CheckPanel.vue'
import { useStores } from './useStore'

/** 库房盘点：按批次全盘 / 抽盘，制单 + 审核两步（MAT-03）。 */
const { t } = useI18n()
const { enumLabel } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('store:check:edit'))
const canReview = computed(() => auth.has('store:check:review'))
const { list: stores, current, kind, kinds, load } = useStores()
onMounted(load)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" style="width: 180px" data-test="check-store">
          <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="ln(s)" />
        </el-select>
        <el-select v-if="kinds.length > 1" v-model="kind" style="width: 100px" data-test="check-kind">
          <el-option v-for="k in kinds" :key="k" :value="k" :label="enumLabel('storeKind', k)" />
        </el-select>
        <span class="hint">{{ t('store.checkHint') }}</span>
      </div>
      <el-alert v-if="!stores.length" type="info" :closable="false" :title="t('store.noStore')" />
      <CheckPanel v-if="current" :key="current + kind" base="store" :dept-id="current" :kind="kind" :can-edit="canEdit" :can-review="canReview" />
    </div>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
