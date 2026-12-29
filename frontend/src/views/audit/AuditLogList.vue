<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { auditApi } from '@/api'
import type { AuditLog } from '@/api/types'
import { useFormat } from '@/composables/useFormat'

const { t, te } = useI18n()
const { dateTime } = useFormat()
const q = reactive({ username: '', action: '', module: '', success: undefined as number | undefined, from: '', to: '', page: 1, size: 20 })
const rows = ref<AuditLog[]>([])
const total = ref(0)
const ACTIONS = ['LOGIN', 'LOGOUT', 'CHANGE_PASSWORD', 'RESET_PASSWORD', 'CREATE', 'UPDATE', 'DISABLE', 'ENABLE', 'GRANT_ROLES',
  'GRANT_SCOPES', 'UNLOCK', 'SET_PERMISSIONS', 'VIEW_SENSITIVE', 'MERGE', 'SET_STATUS', 'SUBMIT', 'WITHDRAW', 'APPROVE', 'REJECT',
  'REVOKE', 'SET_CHARGES', 'DELETE', 'GENERATE', 'STOP', 'RESUME', 'BOOK', 'REGISTER', 'CHECK_IN', 'CANCEL_BOOKING', 'CANCEL_PAYMENT',
  'CANCEL_REGISTRATION', 'PAY', 'RETRY_REFUND', 'SIGN_IN', 'UNDO_SIGN_IN', 'CALL', 'RECALL', 'MISS', 'PRIORITY', 'ASSIGN_ROOM', 'RECEIVE', 'FINISH', 'SAVE_DIAGNOSIS', 'SUBMIT_RX', 'CANCEL_RX', 'CANCEL_REQUEST', 'SET_ABX_LEVEL',
  'CREATE_BILL', 'CANCEL_BILL', 'DISCOUNT', 'AUTHORIZE', 'ISSUE_INVOICE', 'RETRY_INVOICE', 'REFUND_APPLY', 'REFUND_REVIEW', 'REFUND_CANCEL', 'REFUND_EXECUTE',
  'DAILY_CLOSE', 'CONFIRM_CLOSE', 'REVIEW_RX', 'PREPARE_RX', 'DISPENSE', 'RETURN_DRUG', 'STOCK_IN', 'STOCK_CHECK',
  'SPECIMEN_LABEL', 'COLLECT_SPECIMEN', 'REFETCH_REPORT', 'RESEND_EXAM', 'SIM_EXAM', 'CANCEL', 'REFUND', 'WARD_IN', 'CHANGE_BED',
  'SUBMIT_ORDER', 'STOP_ORDER', 'VERIFY_ORDER', 'REJECT_ORDER', 'VERIFY_STOP', 'REVIEW_ORDER',
  'EXECUTE', 'SKIP_EXEC', 'UNDO_EXEC', 'VOID', 'REVERSE', 'RUN_BILLING', 'REVIEW_DOC', 'CLOSE', 'REFUSE',
  'ACCEPT', 'ADD_HISTORY', 'ALLERGY_STATUS', 'ARCHIVE', 'ARCHIVE_ACCESS', 'ASSIGN', 'CALC', 'CHARGE', 'COPY', 'DENY_HISTORY', 'EMG_UPLOAD_RECEIVED', 'FP_CODE', 'FP_CREATE', 'FP_REFRESH', 'FP_REOPEN', 'FP_RETURN', 'FP_SAVE', 'FP_SUBMIT', 'FQC_DEFECT_ADD', 'FQC_DEFECT_DELETE', 'FQC_DEFECT_UPDATE', 'FQC_FIX', 'FQC_PASS', 'FQC_RECHECK', 'FQC_REJECT', 'FQC_REOPEN', 'FQC_RETURN', 'FQC_START', 'FQC_VERIFY', 'INTEGRITY_BASELINE', 'INTEGRITY_CHECK', 'INTEGRITY_CHECK_RUN', 'LOCK', 'LOGIN_PASSWORD', 'MFA_ENABLE', 'MFA_RECOVERY_REGEN', 'MFA_RESET', 'MFA_SETUP', 'POST', 'PUBLISH', 'QC_RETURN', 'QC_RULE_UPDATE', 'REFUND_COMPLETE', 'RESOLVE', 'RETURN', 'RUN', 'SEAL_BROKEN', 'SETTLE_COMPLETE', 'SIGN', 'TRANSFER', 'UNARCHIVE', 'UNDO', 'UNLOCK_APPROVE', 'UNLOCK_CANCEL', 'UNLOCK_REJECT', 'UNLOCK_REQUEST', 'UNPUBLISH', 'UPDATE_HISTORY', 'UPLOAD', 'VIEW_HISTORY', 'VOID_HISTORY']
const MODULES = ['AUTH', 'SYSTEM', 'SECURITY', 'ORG', 'DICT', 'PATIENT', 'CATALOG', 'PRINT', 'IMPORT', 'INTEGRATION', 'EMR', 'OPD', 'BILLING', 'CLINIC', 'PHARMACY', 'EXAM', 'IPD', 'NURSING', 'STORE', 'ASSET', 'OPS', 'HR', 'EMG', 'INTEGRITY']

async function load() { const r = await auditApi.logs(q); rows.value = r.records; total.value = r.total }
const moduleLabel = (m: string) => (te(`enums.auditModule.${m}`) ? t(`enums.auditModule.${m}`) : m)
const actionLabel = (a: string) => (te(`enums.auditAction.${a}`) ? t(`enums.auditAction.${a}`) : a)
onMounted(load)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-input v-model="q.username" :placeholder="t('audit.user')" clearable style="width: 140px" />
        <el-select v-model="q.action" clearable filterable :placeholder="t('audit.action')" style="width: 160px">
          <el-option v-for="a in ACTIONS" :key="a" :value="a" :label="actionLabel(a)" />
        </el-select>
        <el-select v-model="q.module" clearable :placeholder="t('audit.module')" style="width: 120px">
          <el-option v-for="m in MODULES" :key="m" :value="m" :label="moduleLabel(m)" />
        </el-select>
        <el-select v-model="q.success" clearable :placeholder="t('audit.result')" style="width: 100px">
          <el-option :value="1" :label="t('audit.success')" /><el-option :value="0" :label="t('audit.fail')" />
        </el-select>
        <el-date-picker v-model="q.from" type="date" value-format="YYYY-MM-DD" :placeholder="t('audit.from')" style="width: 140px" />
        <el-date-picker v-model="q.to" type="date" value-format="YYYY-MM-DD" :placeholder="t('audit.to')" style="width: 140px" />
        <el-button type="primary" @click="q.page = 1; load()">{{ t('common.search') }}</el-button>
        <span class="spacer" />
        <span class="hint">{{ t('audit.readonlyHint') }}</span>
      </div>
      <el-table :data="rows" border stripe size="small">
        <el-table-column :label="t('audit.time')" width="160"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
        <el-table-column :label="t('audit.user')" prop="username" width="120" />
        <el-table-column :label="t('audit.action')" width="160" show-overflow-tooltip><template #default="{ row }">{{ actionLabel(row.action) }}</template></el-table-column>
        <el-table-column :label="t('audit.module')" width="100"><template #default="{ row }">{{ row ? moduleLabel(row.module) : '' }}</template></el-table-column>
        <el-table-column :label="t('audit.target')" min-width="200"><template #default="{ row }"><span class="mono">{{ row.targetType }} {{ row.targetId }}</span></template></el-table-column>
        <el-table-column :label="t('audit.result')" width="80"><template #default="{ row }"><el-tag :type="row.success ? 'success' : 'danger'" size="small">{{ row.success ? t('audit.success') : t('audit.fail') }}</el-tag></template></el-table-column>
        <el-table-column :label="t('audit.error')" prop="errorMsg" min-width="160" />
        <el-table-column :label="t('audit.ip')" prop="ip" width="130" class-name="mono" />
      </el-table>
      <div class="pager"><el-pagination v-model:current-page="q.page" v-model:page-size="q.size" :total="total" layout="total, sizes, prev, pager, next" @change="load" /></div>
    </div>
  </div>
</template>
