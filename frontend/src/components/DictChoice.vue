<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useDictStore } from '@/stores/dict'
import { useLocaleName } from '@/composables/useLocaleName'

/** 字典单选 / 多选（平铺显示，适合评估表单这类选项较少的字段）。data-test 前缀加上项目编码作为每个选项的标识。 */
const props = defineProps<{ type: string; multiple?: boolean; test?: string; disabled?: boolean }>()
const model = defineModel<string | string[] | undefined | null>()
const dict = useDictStore()
const { ln } = useLocaleName()
onMounted(() => dict.load([props.type]))
const options = computed(() => dict.items[props.type] ?? [])
const list = computed({
  get: () => (Array.isArray(model.value) ? model.value : []),
  set: (v: string[]) => { model.value = v },
})
</script>

<template>
  <el-checkbox-group v-if="multiple" v-model="list" :disabled="disabled" class="dict-choice">
    <el-checkbox v-for="o in options" :key="o.itemCode" :value="o.itemCode" :data-test="test ? `${test}-${o.itemCode}` : undefined">{{ ln(o) }}</el-checkbox>
  </el-checkbox-group>
  <el-radio-group v-else v-model="model" :disabled="disabled" class="dict-choice">
    <el-radio v-for="o in options" :key="o.itemCode" :value="o.itemCode" :data-test="test ? `${test}-${o.itemCode}` : undefined">{{ ln(o) }}</el-radio>
  </el-radio-group>
</template>

<style scoped>
.dict-choice { display: flex; flex-wrap: wrap; column-gap: 4px; }
.dict-choice :deep(.el-radio), .dict-choice :deep(.el-checkbox) { margin-right: 14px; }
</style>
