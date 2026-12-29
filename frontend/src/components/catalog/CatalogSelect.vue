<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { catalogApi } from '@/api'
import type { CatalogRow } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'

/** 医疗字典远程检索选择（值为院内码）。 */
const props = defineProps<{ kind: string; placeholder?: string; params?: Record<string, unknown> }>()
const model = defineModel<string | undefined | null>()
const emit = defineEmits<{ picked: [row: CatalogRow | undefined] }>()
const { ln } = useLocaleName()
const options = ref<CatalogRow[]>([])
const loading = ref(false)

async function search(keyword: string) {
  loading.value = true
  try { options.value = await catalogApi(props.kind).options({ keyword, limit: 30, ...props.params }) } finally { loading.value = false }
}
async function ensureCurrent() {
  if (model.value && !options.value.some((o) => o.code === model.value)) await search(model.value)
}
onMounted(ensureCurrent)
watch(model, ensureCurrent)
const onChange = (v: string | undefined) => emit('picked', options.value.find((o) => o.code === v))
</script>

<template>
  <el-select v-model="model" filterable remote clearable :remote-method="search" :loading="loading" :placeholder="placeholder"
             style="width: 100%" @focus="!options.length && search('')" @change="onChange">
    <el-option v-for="o in options" :key="o.code" :value="o.code!" :label="`${ln(o)}${o.externalCode ? ' ' + o.externalCode : ''}`">
      <span>{{ ln(o) }}</span>
      <span class="hint" style="float: right; margin-left: 12px">{{ o.externalCode || o.code }}</span>
    </el-option>
  </el-select>
</template>
