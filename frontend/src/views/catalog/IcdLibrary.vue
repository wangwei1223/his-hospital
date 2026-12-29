<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { icdApi } from '@/api'
import type { Icd, IcdSystem, IcdVersion } from '@/api/types'
import { useAuthStore } from '@/stores/auth'

/**
 * ICD 编码库（病案首页编码用）：疾病诊断 ICD-10 国家临床版、手术操作 ICD-9-CM-3 国家临床版，按版本查看。
 * 官方库通过"字典导入"导入；这里可检索、手工补充、停用（如停用演示条目）。
 */
const { t } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const canEdit = auth.has('catalog:icd:edit')
const OP_TYPES = ['SURGERY', 'PROCEDURE', 'DIAGNOSTIC', 'INTERVENTION']
const q = reactive({ system: 'ICD10-CN' as IcdSystem, version: '', keyword: '', status: undefined as number | undefined, source: '', page: 1, size: 20 })
const versions = ref<IcdVersion[]>([])
const rows = ref<Icd[]>([])
const total = ref(0)
const loading = ref(false)
const dlg = reactive({ visible: false, saving: false, form: {} as Partial<Icd> })

async function loadVersions() {
  versions.value = await icdApi.versions(q.system)
  q.version = versions.value.find((v) => v.current)?.codeVersion ?? versions.value[0]?.codeVersion ?? ''
}
async function load() {
  loading.value = true
  try {
    const r = await icdApi.page({ system: q.system, version: q.version || undefined, keyword: q.keyword.trim() || undefined, status: q.status,
      source: q.source || undefined, page: q.page, size: q.size })
    rows.value = r.records
    total.value = Number(r.total)
  } finally { loading.value = false }
}
async function switchSystem() { q.page = 1; q.keyword = ''; await loadVersions(); await load() }
function search() { q.page = 1; load() }
function edit(r?: Icd) {
  dlg.form = r ? { ...r } : { codeSystem: q.system, codeVersion: q.version }
  dlg.visible = true
}
async function save() {
  dlg.saving = true
  try {
    await icdApi.save(dlg.form)
    ElMessage.success(t('common.saved'))
    dlg.visible = false
    await loadVersions()
    await load()
  } finally { dlg.saving = false }
}
async function toggle(r: Icd) {
  if (r.status === 1) await ElMessageBox.confirm(t('icd.disableConfirm'), t('common.disable'), { type: 'warning' })
  await icdApi.status(r.id, r.status === 1 ? 0 : 1)
  ElMessage.success(t('common.operationDone'))
  load()
}
onMounted(switchSystem)
</script>

<template>
  <div class="page-wrap">
    <el-card shadow="never">
      <template #header>
        <b>{{ t('icd.title') }}</b>
        <span class="muted small hint">{{ t('icd.versionHint') }}</span>
      </template>
      <el-radio-group v-model="q.system" class="mb" data-test="icd-system" @change="switchSystem">
        <el-radio-button value="ICD10-CN" data-test="icd-sys-diag">{{ t('icd.ICD10-CN') }}</el-radio-button>
        <el-radio-button value="ICD9CM3-CN" data-test="icd-sys-op">{{ t('icd.ICD9CM3-CN') }}</el-radio-button>
      </el-radio-group>
      <div class="filters">
        <el-select v-model="q.version" style="width: 260px" data-test="icd-version" @change="search">
          <el-option v-for="v in versions" :key="v.codeVersion" :value="v.codeVersion"
                     :label="`${t('icd.version')} ${v.codeVersion}${v.current ? ' · ' + t('icd.current') : ''} · ${t('icd.count', { total: v.total, active: v.active })}`" />
        </el-select>
        <el-input v-model="q.keyword" :placeholder="t('fp.pickIcd')" clearable style="width: 240px" data-test="icd-keyword" @keyup.enter="search" @clear="search" />
        <el-select v-model="q.source" clearable :placeholder="t('icd.source')" style="width: 120px" @change="search">
          <el-option v-for="s in ['IMPORT', 'MANUAL', 'DEMO']" :key="s" :value="s" :label="t(`icd.sourceOpt.${s}`)" />
        </el-select>
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 110px" @change="search">
          <el-option :value="1" :label="t('common.enabled')" />
          <el-option :value="0" :label="t('common.disabled')" />
        </el-select>
        <el-button type="primary" icon="Search" data-test="icd-search" @click="search">{{ t('common.search') }}</el-button>
        <span class="grow" />
        <el-button v-if="canEdit" icon="Plus" data-test="icd-add" @click="edit()">{{ t('icd.add') }}</el-button>
        <el-button v-if="auth.has('catalog:import')" icon="Upload" data-test="icd-import" @click="router.push('/catalog/import')">{{ t('icd.import') }}</el-button>
      </div>
      <el-alert v-if="rows.some((r) => r.source === 'DEMO')" type="warning" :closable="false" show-icon class="mb" :title="t('fp.demoIcd')" />
      <el-table v-loading="loading" :data="rows" border stripe size="small" data-test="icd-table">
        <el-table-column prop="code" :label="t('common.code')" width="130" />
        <el-table-column prop="name" :label="t('common.name')" min-width="260" />
        <el-table-column prop="pinyin" :label="t('catalog.pinyin')" width="140" />
        <el-table-column :label="t('icd.genderLimit')" width="110">
          <template #default="{ row }">{{ row?.genderLimit ? t(`icd.genderOpt.${row.genderLimit}`) : '' }}</template>
        </el-table-column>
        <template v-if="q.system === 'ICD9CM3-CN'">
          <el-table-column :label="t('icd.opType')" width="150">
            <template #default="{ row }">{{ row?.opType ? t(`enums.opType.${row.opType}`) : '' }}</template>
          </el-table-column>
          <el-table-column :label="t('icd.opLevel')" width="100">
            <template #default="{ row }">{{ row?.opLevel ? t('catalog.levelN', { n: row.opLevel }) : '' }}</template>
          </el-table-column>
        </template>
        <el-table-column :label="t('icd.source')" width="90">
          <template #default="{ row }"><el-tag v-if="row?.source" size="small" :type="row.source === 'DEMO' ? 'warning' : 'info'">{{ t(`icd.sourceOpt.${row.source}`) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="80">
          <template #default="{ row }"><el-tag v-if="row" size="small" :type="row.status === 1 ? 'success' : 'info'">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag></template>
        </el-table-column>
        <el-table-column v-if="canEdit" :label="t('common.actions')" width="130">
          <template #default="{ row }">
            <template v-if="row">
              <el-button link type="primary" @click="edit(row)">{{ t('common.edit') }}</el-button>
              <el-button link :type="row.status === 1 ? 'danger' : 'success'" :data-test="`icd-toggle-${row.code}`" @click="toggle(row)">
                {{ row.status === 1 ? t('common.disable') : t('common.enable') }}</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next" :total="total"
                     :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
    </el-card>

    <el-dialog v-model="dlg.visible" :title="dlg.form.id ? t('common.edit') : t('icd.add')" width="480px">
      <el-form label-width="110px">
        <el-form-item :label="t('icd.version')">{{ dlg.form.codeVersion }}</el-form-item>
        <el-form-item :label="t('common.code')" required>
          <el-input v-model="dlg.form.code" :disabled="!!dlg.form.id" data-test="icd-form-code" />
        </el-form-item>
        <el-form-item :label="t('common.name')" required>
          <el-input v-model="dlg.form.name" data-test="icd-form-name" />
        </el-form-item>
        <el-form-item :label="t('icd.genderLimit')">
          <el-select v-model="dlg.form.genderLimit" clearable style="width: 100%">
            <el-option value="1" :label="t('icd.genderOpt.1')" />
            <el-option value="2" :label="t('icd.genderOpt.2')" />
          </el-select>
        </el-form-item>
        <template v-if="dlg.form.codeSystem === 'ICD9CM3-CN'">
          <el-form-item :label="t('icd.opType')">
            <el-select v-model="dlg.form.opType" clearable style="width: 100%">
              <el-option v-for="o in OP_TYPES" :key="o" :value="o" :label="t(`enums.opType.${o}`)" />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('icd.opLevel')">
            <el-input-number v-model="dlg.form.opLevel" :min="1" :max="4" controls-position="right" />
          </el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="dlg.visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="dlg.saving" data-test="icd-form-save" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page-wrap { padding: 12px 16px; }
.filters { display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 10px; }
.grow { flex: 1; }
.mb { margin-bottom: 10px; }
.pager { margin-top: 10px; justify-content: flex-end; }
.muted { color: var(--el-text-color-secondary); }
.small { font-size: 12px; }
.hint { margin-left: 10px; }
</style>
