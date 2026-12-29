<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { extApi, type ExtLogQuery } from '@/api'
import type { ExtLogDetail, ExtLogRow } from '@/api/types'
import { useFormat } from '@/composables/useFormat'

/** 接口日志：按系统、接口、结果、业务单号/报文号、日期查询；报文已脱敏。 */
const { t } = useI18n()
const { dateTime } = useFormat()
const SYSTEMS = ['INSURANCE', 'PAYMENT', 'EINVOICE', 'LIS', 'PACS']
const q = ref<ExtLogQuery>({ page: 1, size: 20 })
const range = ref<[string, string] | null>(null)
const rows = ref<ExtLogRow[]>([])
const total = ref(0)
const detail = ref<ExtLogDetail>()
const show = ref(false)

async function load() {
  const r = await extApi.logs({ ...q.value, from: range.value?.[0], to: range.value?.[1] })
  rows.value = r.records
  total.value = Number(r.total)
}
function search() { q.value.page = 1; load() }
async function open(row: ExtLogRow) {
  detail.value = await extApi.log(row.id)
  show.value = true
}
function pretty(s?: string) {
  if (!s) return ''
  // HL7 v2（LIS/PACS）：段分隔符 \r 换成换行显示
  if (s.startsWith('MSH|')) return s.replace(/\r/g, '\n').trim()
  try {
    const o = JSON.parse(s)
    // 发票等报文的业务内容是嵌套的 JSON 字符串，展开后便于阅读
    if (o && typeof o.biz_content === 'string') { try { o.biz_content = JSON.parse(o.biz_content) } catch { /* 保持原样 */ } }
    return JSON.stringify(o, null, 2)
  } catch { return s }
}
onMounted(load)
defineExpose({ load })
</script>

<template>
  <div>
    <el-form inline class="filters" @submit.prevent="search">
      <el-form-item>
        <el-select v-model="q.system" clearable :placeholder="t('ext.system')" style="width: 140px">
          <el-option v-for="s in SYSTEMS" :key="s" :value="s" :label="t(`ext.sys.${s}`)" />
        </el-select>
      </el-form-item>
      <el-form-item><el-input v-model="q.interfaceCode" clearable :placeholder="t('ext.interfaceCode')" style="width: 140px" /></el-form-item>
      <el-form-item>
        <el-select v-model="q.success" clearable :placeholder="t('ext.result')" style="width: 110px">
          <el-option :value="true" :label="t('ext.ok')" /><el-option :value="false" :label="t('ext.fail')" />
        </el-select>
      </el-form-item>
      <el-form-item><el-input v-model="q.keyword" clearable :placeholder="t('ext.keywordHint')" style="width: 220px" /></el-form-item>
      <el-form-item>
        <el-date-picker v-model="range" type="daterange" value-format="YYYY-MM-DD" :start-placeholder="t('ext.from')" :end-placeholder="t('ext.to')" style="width: 240px" />
      </el-form-item>
      <el-form-item><el-button type="primary" native-type="submit">{{ t('common.search') }}</el-button></el-form-item>
    </el-form>
    <el-table :data="rows" size="small" border @row-dblclick="open">
      <el-table-column :label="t('ext.time')" width="160"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
      <el-table-column :label="t('ext.system')" width="100"><template #default="{ row }">{{ t(`ext.sys.${row.systemCode}`) }}</template></el-table-column>
      <el-table-column :label="t('ext.direction')" width="80"><template #default="{ row }">{{ t(`ext.dir.${row.direction}`) }}</template></el-table-column>
      <el-table-column :label="t('ext.interfaceCode')" min-width="170">
        <template #default="{ row }"><span class="mono">{{ row.interfaceCode }}</span> {{ t(`ext.ifName.${row.interfaceCode.replace('.', '_')}`) }}</template>
      </el-table-column>
      <el-table-column prop="bizKey" :label="t('ext.bizKey')" min-width="170" show-overflow-tooltip />
      <el-table-column :label="t('ext.result')" width="80">
        <template #default="{ row }"><el-tag :type="row.success ? 'success' : 'danger'" size="small">{{ row.success ? t('ext.ok') : t('ext.fail') }}</el-tag></template>
      </el-table-column>
      <el-table-column :label="t('ext.error')" min-width="220" show-overflow-tooltip>
        <template #default="{ row }">{{ row.errCode ? `${row.errCode} ${row.errMsg ?? ''}` : '' }}</template>
      </el-table-column>
      <el-table-column :label="t('ext.duration')" width="80" align="right"><template #default="{ row }">{{ row.durationMs }} ms</template></el-table-column>
      <el-table-column :label="t('common.actions')" width="80">
        <template #default="{ row }"><el-button link type="primary" @click="open(row)">{{ t('ext.view') }}</el-button></template>
      </el-table-column>
    </el-table>
    <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" :total="total" layout="total, prev, pager, next, sizes"
                   class="pager" @current-change="load" @size-change="search" />
    <el-drawer v-model="show" :title="t('ext.logDetail')" size="50%">
      <template v-if="detail">
        <el-descriptions :column="2" size="small" border>
          <el-descriptions-item :label="t('ext.interfaceCode')">{{ detail.interfaceCode }}</el-descriptions-item>
          <el-descriptions-item :label="t('ext.time')">{{ dateTime(detail.createdAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('ext.bizKey')">{{ detail.bizKey }}</el-descriptions-item>
          <el-descriptions-item :label="t('ext.msgId')">{{ detail.msgId }}</el-descriptions-item>
          <el-descriptions-item :label="t('ext.error')" :span="2">{{ detail.errCode }} {{ detail.errMsg }}</el-descriptions-item>
        </el-descriptions>
        <p class="masked">{{ t('ext.maskedHint') }}</p>
        <h4>{{ t('ext.request') }}</h4>
        <pre class="json">{{ pretty(detail.requestBody) }}</pre>
        <h4>{{ t('ext.response') }}</h4>
        <pre class="json">{{ pretty(detail.responseBody) }}</pre>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.filters { margin-bottom: 4px; }
.pager { margin-top: 12px; justify-content: flex-end; }
.mono { font-family: ui-monospace, Menlo, monospace; font-size: 12px; }
.json { max-height: 40vh; overflow: auto; font-size: 12px; background: #f7f8fa; padding: 8px; border-radius: 4px; white-space: pre-wrap; word-break: break-all; }
.masked { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
