<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { ruleApi } from '@/api'
import type { InteractionRule } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useAuthStore } from '@/stores/auth'
import { currentLocale } from '@/i18n'

/** 配伍禁忌维护（RUL-03）：按药品"主要成分"或"药理分类"两两配对；禁用 → 开方时须填理由，慎用 → 提醒。 */
const { t } = useI18n()
const { enumLabel } = useFormat()
const auth = useAuthStore()
const canEdit = auth.has('catalog:interaction:edit')
const rows = ref<InteractionRule[]>([])
const keyword = ref('')
const status = ref<number | undefined>(1)
const loading = ref(false)
const KINDS = ['INGREDIENT', 'CLASS'] as const
const empty = (): Partial<InteractionRule> => ({ firstKind: 'INGREDIENT', firstValue: '', secondKind: 'INGREDIENT', secondValue: '', severity: 'FORBID',
  description: '', descriptionEn: '' })
const dlg = reactive({ show: false, busy: false, form: empty() })

async function load() {
  loading.value = true
  try { rows.value = await ruleApi.interactions({ keyword: keyword.value.trim() || undefined, status: status.value }) } finally { loading.value = false }
}
function open(r?: InteractionRule) {
  dlg.form = r ? { ...r } : empty()
  dlg.show = true
}
async function save() {
  const f = dlg.form
  if (!f.firstValue?.trim() || !f.secondValue?.trim()) return ElMessage.warning(t('common.required', { field: `${t('clinic.firstValue')} / ${t('clinic.secondValue')}` }))
  if (!f.description?.trim()) return ElMessage.warning(t('common.required', { field: t('clinic.description') }))
  dlg.busy = true
  try {
    await ruleApi.saveInteraction(f.id, f)
    ElMessage.success(t('common.saved'))
    dlg.show = false
    load()
  } finally { dlg.busy = false }
}
async function toggle(r: InteractionRule) {
  await ruleApi.interactionStatus(r.id, r.status === 1 ? 0 : 1)
  ElMessage.success(t('common.operationDone'))
  load()
}
const desc = (r: InteractionRule) => (currentLocale() === 'en-US' && r.descriptionEn ? r.descriptionEn : r.description)
onMounted(load)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-input v-model="keyword" :placeholder="t('common.keyword')" clearable style="width: 220px" @keyup.enter="load" @clear="load" />
        <el-select v-model="status" clearable :placeholder="t('common.all')" style="width: 110px" @change="load">
          <el-option :value="1" :label="t('common.enabled')" />
          <el-option :value="0" :label="t('common.disabled')" />
        </el-select>
        <el-button icon="Search" @click="load">{{ t('common.search') }}</el-button>
        <span class="spacer" />
        <el-button v-if="canEdit" type="primary" icon="Plus" data-test="add-rule" @click="open()">{{ t('clinic.addRule') }}</el-button>
      </div>
      <el-table v-loading="loading" :data="rows" border stripe data-test="rules">
        <el-table-column :label="t('clinic.firstValue')" min-width="150">
          <template #default="{ row }">{{ row.firstValue }} <el-tag size="small" type="info">{{ enumLabel('interactionKind', row.firstKind) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('clinic.secondValue')" min-width="150">
          <template #default="{ row }">{{ row.secondValue }} <el-tag size="small" type="info">{{ enumLabel('interactionKind', row.secondKind) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('clinic.severity')" width="110">
          <template #default="{ row }"><el-tag :type="row.severity === 'FORBID' ? 'danger' : 'warning'" size="small">{{ enumLabel('interactionSeverity', row.severity) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('clinic.description')" min-width="260"><template #default="{ row }">{{ desc(row) }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="80">
          <template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag></template>
        </el-table-column>
        <el-table-column v-if="canEdit" :label="t('common.actions')" width="130" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="open(row)">{{ t('common.edit') }}</el-button>
            <el-button link :type="row.status === 1 ? 'danger' : 'success'" @click="toggle(row)">{{ row.status === 1 ? t('common.disable') : t('common.enable') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="dlg.show" :title="dlg.form.id ? t('clinic.editRule') : t('clinic.addRule')" width="620px" data-test="rule-dlg">
      <el-alert type="info" :closable="false" :title="t('clinic.kindHint')" style="margin-bottom: 12px" />
      <el-form label-width="120px">
        <el-form-item :label="t('clinic.firstValue')" required>
          <div class="pair">
            <el-select v-model="dlg.form.firstKind" style="width: 130px">
              <el-option v-for="k in KINDS" :key="k" :value="k" :label="enumLabel('interactionKind', k)" />
            </el-select>
            <el-input v-model="dlg.form.firstValue" maxlength="50" data-test="first-value" />
          </div>
        </el-form-item>
        <el-form-item :label="t('clinic.secondValue')" required>
          <div class="pair">
            <el-select v-model="dlg.form.secondKind" style="width: 130px">
              <el-option v-for="k in KINDS" :key="k" :value="k" :label="enumLabel('interactionKind', k)" />
            </el-select>
            <el-input v-model="dlg.form.secondValue" maxlength="50" data-test="second-value" />
          </div>
        </el-form-item>
        <el-form-item :label="t('clinic.severity')">
          <el-radio-group v-model="dlg.form.severity">
            <el-radio value="FORBID">{{ enumLabel('interactionSeverity', 'FORBID') }}</el-radio>
            <el-radio value="CAUTION">{{ enumLabel('interactionSeverity', 'CAUTION') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('clinic.description')" required>
          <el-input v-model="dlg.form.description" type="textarea" :rows="2" maxlength="200" data-test="description" />
        </el-form-item>
        <el-form-item :label="t('clinic.descriptionEn')">
          <el-input v-model="dlg.form.descriptionEn" type="textarea" :rows="2" maxlength="300" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dlg.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="dlg.busy" data-test="rule-save" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.pair { display: flex; gap: 8px; width: 100%; }
</style>
