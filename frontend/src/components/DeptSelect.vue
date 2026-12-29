<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { orgApi } from '@/api'
import type { Dept } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'

const props = defineProps<{ unitType?: string; multiple?: boolean; placeholder?: string }>()
const model = defineModel<string | string[] | undefined | null>()
const list = ref<Dept[]>([])
const { ln } = useLocaleName()
onMounted(async () => { list.value = await orgApi.depts({ unitType: props.unitType }) })
</script>

<template>
  <el-select v-model="model" filterable clearable :multiple="multiple" :placeholder="placeholder" style="width: 100%"
             :filter-method="undefined">
    <el-option v-for="d in list" :key="d.id" :value="d.id!" :label="ln(d)">
      <span>{{ ln(d) }}</span>
      <span class="hint" style="float: right; margin-left: 12px">{{ d.code }}</span>
    </el-option>
  </el-select>
</template>
