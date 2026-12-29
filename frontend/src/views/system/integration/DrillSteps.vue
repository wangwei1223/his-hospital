<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import type { DrillStep } from '@/api/types'

/** 联调演练的逐步结果：接口编号、成功与否、耗时、错误信息；展开查看返回内容。 */
defineProps<{ steps: DrillStep[] }>()
const { t } = useI18n()
const pretty = (v: unknown) => JSON.stringify(v, null, 2)
</script>

<template>
  <el-table v-if="steps.length" :data="steps" size="small" border class="steps" row-key="code">
    <el-table-column type="expand" width="36">
      <template #default="{ row }">
        <pre class="json">{{ row.ok ? pretty(row.result) : row.error }}</pre>
      </template>
    </el-table-column>
    <el-table-column :label="t('ext.interfaceCode')" width="190">
      <template #default="{ row }"><span class="mono">{{ row.code }}</span> {{ t(`ext.ifName.${row.code.replace('.', '_')}`) }}</template>
    </el-table-column>
    <el-table-column :label="t('ext.result')" width="90">
      <template #default="{ row }"><el-tag :type="row.ok ? 'success' : 'danger'" size="small">{{ row.ok ? t('ext.ok') : t('ext.fail') }}</el-tag></template>
    </el-table-column>
    <el-table-column :label="t('ext.duration')" width="90" align="right">
      <template #default="{ row }">{{ row.ms }} ms</template>
    </el-table-column>
    <el-table-column :label="t('ext.summary')" min-width="300" show-overflow-tooltip>
      <template #default="{ row }">
        <span v-if="!row.ok" class="err">{{ row.error }}</span>
        <span v-else class="mono">{{ JSON.stringify(row.result) }}</span>
      </template>
    </el-table-column>
  </el-table>
</template>

<style scoped>
.steps { margin-top: 12px; }
.json { margin: 0 12px; max-height: 360px; overflow: auto; font-size: 12px; background: #f7f8fa; padding: 8px; border-radius: 4px; white-space: pre-wrap; word-break: break-all; }
.mono { font-family: ui-monospace, Menlo, monospace; font-size: 12px; }
.err { color: var(--el-color-danger); }
</style>
