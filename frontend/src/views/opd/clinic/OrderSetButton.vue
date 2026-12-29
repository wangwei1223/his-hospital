<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessageBox, ElMessage } from 'element-plus'
import { clinicApi } from '@/api'
import type { OrderSetVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'

/** 引用组套（全院 / 本科室 / 个人）。自己能维护的组套可以在这里删除。 */
const props = defineProps<{ kind: 'WESTERN' | 'HERBAL' | 'REQUEST'; disabled?: boolean }>()
const emit = defineEmits<{ apply: [content: string] }>()
const { t } = useI18n()
const { enumLabel } = useFormat()
const { ln } = useLocaleName()
const sets = ref<OrderSetVO[]>([])
const visible = ref(false)
const keyword = ref('')

async function load() { sets.value = await clinicApi.orderSets(props.kind) }
const shown = () => sets.value.filter((s) => !keyword.value || ln(s).toLowerCase().includes(keyword.value.toLowerCase()))
function pick(s: OrderSetVO) { visible.value = false; emit('apply', s.content) }
async function remove(s: OrderSetVO) {
  await ElMessageBox.confirm(t('clinic.deleteSetConfirm', { name: ln(s) }), t('common.confirmTitle'), { type: 'warning' })
  await clinicApi.deleteOrderSet(s.id)
  ElMessage.success(t('common.operationDone'))
  load()
}
</script>

<template>
  <el-popover v-model:visible="visible" trigger="click" placement="bottom-end" :width="360" @show="load">
    <template #reference>
      <el-button size="small" icon="Collection" :disabled="disabled" data-test="use-set">{{ t('clinic.fromSet') }}</el-button>
    </template>
    <el-input v-model="keyword" size="small" clearable :placeholder="t('clinic.chooseSet')" style="margin-bottom: 6px" />
    <div class="list">
      <div v-for="s in shown()" :key="s.id" class="item" data-test="set-item" @click="pick(s)">
        <span>{{ ln(s) }}</span>
        <el-tag size="small" type="info">{{ enumLabel('orderSetScope', s.scope) }}</el-tag>
        <span class="grow" />
        <el-button v-if="s.editable" link type="danger" icon="Delete" size="small" @click.stop="remove(s)" />
      </div>
      <el-empty v-if="!shown().length" :description="t('clinic.noSets')" :image-size="40" />
    </div>
  </el-popover>
</template>

<style scoped>
.list { max-height: 300px; overflow: auto; }
.item { display: flex; gap: 6px; align-items: center; padding: 5px 6px; cursor: pointer; border-radius: 4px; }
.item:hover { background: var(--el-fill-color-light); }
.grow { flex: 1; }
</style>
