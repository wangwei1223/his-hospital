<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { storeApi } from '@/api'
import type { Supplier, SupplierForm } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useAuthStore } from '@/stores/auth'
import { LICENSE_TAG } from './useStore'

/** 供应商档案：许可证有效期到期提醒；停用或许可证过期的供应商不能提交 / 审核入库单。 */
const { t } = useI18n()
const { enumLabel } = useFormat()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('store:supplier:edit'))

const q = reactive({ keyword: '', kind: '', status: undefined as number | undefined, page: 1, size: 20 })
const rows = ref<Supplier[]>([])
const total = ref(0)
const loading = ref(false)
async function load() {
  loading.value = true
  try {
    const r = await storeApi.suppliers({ keyword: q.keyword.trim() || undefined, kind: q.kind || undefined, status: q.status, page: q.page, size: q.size })
    rows.value = r.records
    total.value = r.total
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }

const blank = (): SupplierForm => ({ code: '', name: '', kind: 'DRUG', creditCode: '', licenseNo: '', licenseExpiry: null, contact: '', phone: '', address: '', remark: '' })
const dlg = reactive({ show: false, id: '' as string, form: blank(), busy: false })
function openNew() { Object.assign(dlg, { show: true, id: '', form: blank() }) }
function openEdit(r: Supplier) {
  Object.assign(dlg, { show: true, id: r.id, form: { code: r.code, name: r.name, kind: r.kind, creditCode: r.creditCode ?? '', licenseNo: r.licenseNo ?? '',
    licenseExpiry: r.licenseExpiry ?? null, contact: r.contact ?? '', phone: r.phone ?? '', address: r.address ?? '', remark: r.remark ?? '' } })
}
async function save() {
  if (!dlg.form.name.trim()) return ElMessage.warning(t('common.required', { field: t('store.supplierName') }))
  dlg.busy = true
  try {
    const f = { ...dlg.form, creditCode: dlg.form.creditCode?.trim().toUpperCase() || null }
    if (dlg.id) await storeApi.updateSupplier(dlg.id, f)
    else await storeApi.createSupplier(f)
    ElMessage.success(t('common.saved'))
    dlg.show = false
    load()
  } finally { dlg.busy = false }
}
async function toggle(r: Supplier) {
  const next = r.status === 1 ? 0 : 1
  await ElMessageBox.confirm(t(next ? 'store.enableConfirm' : 'store.disableConfirm', { name: r.name }), t('common.confirmTitle'), { type: 'warning' })
  await storeApi.supplierStatus(r.id, next)
  ElMessage.success(t('common.operationDone'))
  load()
}

onMounted(load)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-input v-model="q.keyword" :placeholder="t('store.supplierKeyword')" clearable style="width: 220px" data-test="sup-keyword" @keyup.enter="search" />
        <el-select v-model="q.kind" clearable :placeholder="t('store.supplyKind')" style="width: 130px" @change="search">
          <el-option v-for="k in ['DRUG', 'MATERIAL']" :key="k" :value="k" :label="enumLabel('supplierKind', k)" />
        </el-select>
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 100px" @change="search">
          <el-option :value="1" :label="t('common.enabled')" /><el-option :value="0" :label="t('common.disabled')" />
        </el-select>
        <el-button type="primary" @click="search">{{ t('common.search') }}</el-button>
        <span class="flex1" />
        <el-button v-if="canEdit" type="primary" data-test="sup-add" @click="openNew">{{ t('store.addSupplier') }}</el-button>
      </div>
      <el-table v-loading="loading" :data="rows" border stripe data-test="sup-table">
        <el-table-column :label="t('common.code')" prop="code" width="90" />
        <el-table-column :label="t('store.supplierName')" prop="name" min-width="180" />
        <el-table-column :label="t('store.supplyKind')" width="130">
          <template #default="{ row }">{{ row?.id ? enumLabel('supplierKind', row.kind) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('store.creditCode')" prop="creditCode" width="180" show-overflow-tooltip />
        <el-table-column :label="t('store.licenseNo')" prop="licenseNo" min-width="150" />
        <el-table-column :label="t('store.licenseExpiry')" width="210">
          <template #default="{ row }">
            <template v-if="row?.id">
              <span>{{ row.licenseExpiry ?? '' }}</span>
              <el-tag v-if="row.licenseState !== 'OK'" :type="LICENSE_TAG[row.licenseState]" size="small" class="ml4" data-test="sup-license">
                {{ enumLabel('licenseState', row.licenseState) }}</el-tag>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('store.contact')" prop="contact" width="90" />
        <el-table-column :label="t('store.phone')" prop="phone" width="130" />
        <el-table-column :label="t('common.status')" width="90">
          <template #default="{ row }">
            <el-tag v-if="row?.id" :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="canEdit" :label="t('common.actions')" width="130" fixed="right">
          <template #default="{ row }">
            <template v-if="row?.id">
              <el-button link type="primary" data-test="sup-edit" @click="openEdit(row)">{{ t('common.edit') }}</el-button>
              <el-button link :type="row.status === 1 ? 'danger' : 'success'" data-test="sup-toggle" @click="toggle(row)">
                {{ row.status === 1 ? t('common.disable') : t('common.enable') }}</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next"
                     :total="total" :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
    </div>

    <el-dialog v-model="dlg.show" :title="dlg.id ? t('store.editSupplier') : t('store.addSupplier')" width="640px" :close-on-click-modal="false">
      <el-form label-width="130px">
        <el-row :gutter="12">
          <el-col :span="12"><el-form-item :label="t('common.code')">
            <el-input v-model="dlg.form.code" :placeholder="t('store.codeAuto')" maxlength="20" data-test="sup-code" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('store.supplyKind')" required>
            <el-select v-model="dlg.form.kind" style="width: 100%" data-test="sup-kind">
              <el-option v-for="k in ['DRUG', 'MATERIAL', 'BOTH']" :key="k" :value="k" :label="enumLabel('supplierKind', k)" />
            </el-select></el-form-item></el-col>
        </el-row>
        <el-form-item :label="t('store.supplierName')" required><el-input v-model="dlg.form.name" maxlength="100" data-test="sup-name" /></el-form-item>
        <el-form-item :label="t('store.creditCode')"><el-input v-model="dlg.form.creditCode" maxlength="18" data-test="sup-credit" /></el-form-item>
        <el-row :gutter="12">
          <el-col :span="12"><el-form-item :label="t('store.licenseNo')"><el-input v-model="dlg.form.licenseNo" maxlength="50" data-test="sup-license-no" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('store.licenseExpiry')">
            <el-date-picker v-model="dlg.form.licenseExpiry" type="date" value-format="YYYY-MM-DD" style="width: 100%" data-test="sup-license-exp" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12"><el-form-item :label="t('store.contact')"><el-input v-model="dlg.form.contact" maxlength="50" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('store.phone')"><el-input v-model="dlg.form.phone" maxlength="30" /></el-form-item></el-col>
        </el-row>
        <el-form-item :label="t('store.address')"><el-input v-model="dlg.form.address" maxlength="200" /></el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="dlg.form.remark" maxlength="200" /></el-form-item>
        <div class="hint">{{ t('store.licenseHint') }}</div>
      </el-form>
      <template #footer>
        <el-button @click="dlg.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="dlg.busy" data-test="sup-save" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.pager { margin-top: 12px; justify-content: flex-end; }
.ml4 { margin-left: 4px; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; padding-left: 130px; }
</style>
