<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useDictStore } from '@/stores/dict'
import { useLocaleName } from '@/composables/useLocaleName'

const props = defineProps<{ type: string; placeholder?: string; clearable?: boolean }>()
const model = defineModel<string | undefined | null>()
const dict = useDictStore()
const { ln } = useLocaleName()
onMounted(() => dict.load([props.type]))
const options = computed(() => dict.items[props.type] ?? [])
</script>

<template>
  <el-select v-model="model" filterable :clearable="clearable !== false" :placeholder="placeholder" style="width: 100%">
    <el-option v-for="o in options" :key="o.itemCode" :value="o.itemCode" :label="ln(o)" />
  </el-select>
</template>
