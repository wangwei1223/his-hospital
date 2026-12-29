<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox, type UploadFile } from 'element-plus'
import { importApi } from '@/api'
import type { ImportBatchVO, ImportResult, ImportTypeVO } from '@/api/types'
import { currentLocale } from '@/i18n'
import { useFormat } from '@/composables/useFormat'

/**
 * 批量导入（PLT-10）。路由 meta.group 区分：ORG（系统管理员：科室、人员）/ CATALOG（字典、价格）。
 * 流程：下载模板 → 选择文件自动校验（不写数据）→ 全部通过后导入（服务端重新校验，全有或全无）。
 */
const route = useRoute()
const { t } = useI18n()
const { dateTime } = useFormat()
const group = computed(() => String(route.meta.group ?? 'CATALOG'))
const en = computed(() => currentLocale() === 'en-US')

const types = ref<ImportTypeVO[]>([])
const typeCode = ref<string>()
const type = computed(() => types.value.find((x) => x.code === typeCode.value))
const file = ref<File>()
const result = ref<ImportResult>()
const busy = ref(false)
const tab = ref('import')
const batches = ref<ImportBatchVO[]>([])
const batchTotal = ref(0)
const bq = ref({ page: 1, size: 20 })

async function loadTypes() {
  types.value = await importApi.types(group.value)
  typeCode.value = types.value[0]?.code
}
async function loadBatches() {
  const r = await importApi.batches(group.value, bq.value.page, bq.value.size)
  batches.value = r.records
  batchTotal.value = Number(r.total)
}
function reset() { file.value = undefined; result.value = undefined }
function onTypeChange() { reset() }

async function onFile(f: UploadFile) {
  if (!f.raw) return
  if (!f.name.toLowerCase().endsWith('.xlsx')) { ElMessage.warning(t('import.onlyXlsx')); return }
  if (f.raw.size > 5 * 1024 * 1024) { ElMessage.warning(t('import.tooLarge')); return }
  file.value = f.raw
  await validate()
}
async function validate() {
  if (!file.value || !typeCode.value) return
  busy.value = true
  try { result.value = await importApi.validate(typeCode.value, file.value) } catch { result.value = undefined } finally { busy.value = false }
}
async function commit() {
  const r = result.value!
  await ElMessageBox.confirm(t('import.commitConfirm', { created: r.created, updated: r.updated }), t('import.commit'), { type: 'warning' })
  busy.value = true
  try {
    const res = await importApi.commit(typeCode.value!, file.value!)
    result.value = res
    if (res.committed) {
      ElMessage.success(t('import.done', { created: res.created, updated: res.updated }))
      file.value = undefined
      loadBatches()
    } else {
      ElMessage.error(t('import.changedSinceValidate'))
    }
  } finally { busy.value = false }
}

/** 错误清单导出为 CSV（带 BOM，Excel 可直接打开）；以 = + - @ 开头的内容加单引号，防止被当作公式。 */
function exportErrors() {
  const safe = (v: unknown) => {
    let s = v == null ? '' : String(v)
    if (/^[=+\-@\t\r]/.test(s)) s = `'${s}`
    return `"${s.replace(/"/g, '""')}"`
  }
  const lines = [[t('import.row'), t('import.column'), t('import.message')].map(safe).join(',')]
  for (const e of result.value?.errors ?? []) lines.push([e.row, e.column, e.message].map(safe).join(','))
  const blob = new Blob(['\ufeff' + lines.join('\r\n')], { type: 'text/csv;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = `${type.value?.name ?? 'import'}-${t('import.errors')}.csv`
  a.click()
  setTimeout(() => URL.revokeObjectURL(a.href), 1000)
}

const kindText = (k: string, maxLen: number) => (k ? t(`import.kind.${k}`) : '') + (k === 'TEXT' && maxLen ? ` ≤${maxLen}` : '')
const colLabel = (c: { zh: string; en: string }) => (en.value ? c.en : c.zh)
const colHint = (c: { hintZh?: string; hintEn?: string }) => (en.value ? c.hintEn : c.hintZh) ?? ''

onMounted(() => { loadTypes(); loadBatches() })
// 两个菜单共用本页面：切换菜单时组件被复用，需要按新分组重新加载
watch(group, () => { reset(); tab.value = 'import'; loadTypes(); loadBatches() })
</script>

<template>
  <div class="page">
    <div class="card">
      <el-tabs v-model="tab" @tab-change="(v: string | number) => v === 'history' && loadBatches()">
        <el-tab-pane :label="t('import.tabImport')" name="import">
          <p v-if="!types.length" class="hint">{{ t('import.noTypes') }}</p>
          <template v-else>
            <div class="step">
              <span class="no">1</span>
              <el-radio-group v-model="typeCode" @change="onTypeChange">
                <el-radio-button v-for="x in types" :key="x.code" :value="x.code">{{ x.name }}</el-radio-button>
              </el-radio-group>
              <el-button icon="Download" @click="importApi.template(typeCode!)">{{ t('import.downloadTemplate') }}</el-button>
            </div>
            <ul v-if="type" class="notes">
              <li>{{ t('import.general') }}</li>
              <li v-for="(n, i) in type.notes" :key="i">{{ n }}</li>
            </ul>
            <el-collapse v-if="type">
              <el-collapse-item :title="t('import.columns', { n: type.columns.length })">
                <el-table :data="type.columns" size="small" border max-height="360">
                  <el-table-column :label="t('import.column')" min-width="150">
                    <template #default="{ row }">{{ colLabel(row) }}<span v-if="row.isRequired || row.newOnly" class="req"> *</span></template>
                  </el-table-column>
                  <el-table-column :label="t('import.format')" width="180"><template #default="{ row }">{{ kindText(row.kind, row.maxLen) }}</template></el-table-column>
                  <el-table-column :label="t('import.desc')" min-width="240">
                    <template #default="{ row }">
                      <span v-if="row.newOnly" class="req">{{ t('import.requiredForNew') }}</span>
                      {{ colHint(row) }}
                      <span v-if="row.options?.length" class="hint">{{ row.options.map((o: { code: string; zh: string; en?: string }) => (en ? o.en || o.zh : o.zh)).join(' / ') }}</span>
                      <span v-else-if="row.dictType" class="hint">{{ t('import.dictValues') }}</span>
                    </template>
                  </el-table-column>
                </el-table>
              </el-collapse-item>
            </el-collapse>

            <div class="step">
              <span class="no">2</span>
              <el-upload :auto-upload="false" :show-file-list="false" accept=".xlsx" :on-change="onFile" :disabled="busy">
                <el-button type="primary" icon="Upload" :loading="busy">{{ file ? t('import.chooseAgain') : t('import.chooseFile') }}</el-button>
              </el-upload>
              <span v-if="file" class="mono">{{ file.name }}</span>
              <el-button v-if="file" :disabled="busy" @click="validate">{{ t('import.revalidate') }}</el-button>
              <span class="hint">{{ t('import.validateHint') }}</span>
            </div>

            <div v-if="result" class="result">
              <el-alert v-if="result.committed" type="success" :closable="false" show-icon
                        :title="t('import.done', { created: result.created, updated: result.updated })" />
              <template v-else>
                <el-alert v-if="!result.errorRows" type="success" :closable="false" show-icon
                          :title="t('import.validOk', { total: result.total, created: result.created, updated: result.updated })" />
                <el-alert v-else type="error" :closable="false" show-icon
                          :title="t('import.validFail', { total: result.total, bad: result.errorRows })" />
              </template>
              <p v-if="result.ignoredColumns.length" class="hint">{{ t('import.ignored', { cols: result.ignoredColumns.join(en ? ', ' : '、') }) }}</p>
              <div v-if="!result.committed && !result.errorRows" class="step">
                <span class="no">3</span>
                <el-button type="success" icon="Check" :loading="busy" @click="commit">{{ t('import.commit') }}</el-button>
              </div>
              <template v-if="result.errors.length">
                <div class="toolbar">
                  <span class="hint">{{ t('import.errorsShown', { n: result.errors.length }) }}</span>
                  <el-button size="small" icon="Download" @click="exportErrors">{{ t('import.exportErrors') }}</el-button>
                </div>
                <el-table :data="result.errors" size="small" border max-height="420">
                  <el-table-column :label="t('import.row')" prop="row" width="80" />
                  <el-table-column :label="t('import.column')" prop="column" width="160" />
                  <el-table-column :label="t('import.message')" prop="message" min-width="300" />
                </el-table>
              </template>
            </div>
          </template>
        </el-tab-pane>

        <el-tab-pane :label="t('import.tabHistory')" name="history">
          <el-table :data="batches" border stripe>
            <el-table-column :label="t('import.time')" width="170"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
            <el-table-column :label="t('import.type')" prop="typeName" width="160" />
            <el-table-column :label="t('import.fileName')" prop="fileName" min-width="200" show-overflow-tooltip />
            <el-table-column :label="t('import.total')" prop="totalRows" width="90" align="right" />
            <el-table-column :label="t('import.created')" prop="createdRows" width="90" align="right" />
            <el-table-column :label="t('import.updated')" prop="updatedRows" width="90" align="right" />
            <el-table-column :label="t('import.operator')" prop="createdByName" width="120" />
          </el-table>
          <div class="pager">
            <el-pagination v-model:current-page="bq.page" v-model:page-size="bq.size" :total="batchTotal" layout="total, prev, pager, next" @change="loadBatches" />
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<style scoped>
.step { display: flex; align-items: center; gap: 12px; margin: 16px 0 8px; flex-wrap: wrap; }
.no { display: inline-flex; width: 24px; height: 24px; border-radius: 50%; background: #409eff; color: #fff; align-items: center; justify-content: center; font-weight: 600; }
.notes { margin: 8px 0 12px; padding-left: 52px; color: #606266; line-height: 1.8; }
.req { color: #f56c6c; }
.result { margin-top: 12px; display: flex; flex-direction: column; gap: 8px; }
.toolbar { display: flex; align-items: center; justify-content: space-between; }
</style>
