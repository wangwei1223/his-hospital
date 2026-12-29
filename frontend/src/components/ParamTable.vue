<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { systemApi } from '@/api'
import type { Param } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'

const props = defineProps<{ category: string }>()
const { t } = useI18n()
const { ln } = useLocaleName()
const { dateTime } = useFormat()
const rows = ref<(Param & { draft: string })[]>([])

async function load() { rows.value = (await systemApi.params(props.category)).map((p) => ({ ...p, draft: p.paramValue })) }
async function save(p: Param & { draft: string }) {
  await systemApi.updateParam(p.paramKey, p.draft)
  ElMessage.success(t('common.saved'))
  load()
}
onMounted(load)
</script>

<template>
  <el-table :data="rows" border>
    <el-table-column :label="t('system.paramName')" min-width="200"><template #default="{ row }">{{ ln(row) }}</template></el-table-column>
    <el-table-column :label="t('system.paramKey')" prop="paramKey" min-width="240" class-name="mono" />
    <el-table-column :label="t('system.paramValue')" width="220">
      <template #default="{ row }">
        <el-switch v-if="row.valueType === 'BOOL'" v-model="row.draft" active-value="true" inactive-value="false" />
        <el-input-number v-else-if="row.valueType === 'INT'" :model-value="Number(row.draft)" :min="0" @update:model-value="(v: number | undefined) => (row.draft = String(v ?? 0))" />
        <el-input v-else v-model="row.draft" />
      </template>
    </el-table-column>
    <el-table-column :label="t('audit.time')" width="170"><template #default="{ row }">{{ dateTime(row.updatedAt) }}</template></el-table-column>
    <el-table-column :label="t('common.actions')" width="90">
      <template #default="{ row }"><el-button link type="primary" :disabled="row.draft === row.paramValue" @click="save(row)">{{ t('common.save') }}</el-button></template>
    </el-table-column>
  </el-table>
</template>
