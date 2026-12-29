<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { icdApi } from '@/api'
import type { Icd, IcdSystem } from '@/api/types'

/**
 * ICD 编码选择（病案首页）：输入编码、名称或拼音首码检索当前版本的编码库。
 * v-model 为编码；选中后发出 pick（带名称），由调用方决定是否同步诊断 / 手术名称。
 */
const props = defineProps<{ system: IcdSystem; scope?: 'DIAG' | 'EXTERNAL' | 'MORPH'; name?: string | null; disabled?: boolean }>()
const model = defineModel<string | null | undefined>()
const emit = defineEmits<{ pick: [icd: Icd | null] }>()
const { t } = useI18n()
const options = ref<Pick<Icd, 'code' | 'name'>[]>([])
const loading = ref(false)

function seed() {
  options.value = model.value ? [{ code: model.value, name: props.name ?? '' }] : []
}
watch(() => [model.value, props.name], () => { if (!options.value.some((o) => o.code === model.value)) seed() }, { immediate: true })

async function search(q: string) {
  loading.value = true
  try { options.value = await icdApi.options({ system: props.system, keyword: q.trim() || undefined, scope: props.scope, limit: 30 }) }
  finally { loading.value = false }
}
function change(code: string | undefined) {
  model.value = code || null
  emit('pick', (options.value.find((o) => o.code === code) as Icd | undefined) ?? null)
}
</script>

<template>
  <el-select :model-value="model ?? undefined" filterable remote clearable :remote-method="search" :loading="loading" :disabled="disabled"
             :placeholder="t('fp.pickIcd')" style="width: 100%" @change="change" @focus="!options.length || options.length === 1 ? search('') : undefined">
    <el-option v-for="o in options" :key="o.code" :value="o.code" :label="o.code">
      <span class="icd-code">{{ o.code }}</span><span class="icd-name">{{ o.name }}</span>
    </el-option>
  </el-select>
</template>

<style scoped>
.icd-code { display: inline-block; min-width: 76px; font-family: var(--el-font-family); font-weight: 600; }
.icd-name { color: var(--el-text-color-secondary); margin-left: 8px; }
</style>
