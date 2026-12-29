<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { hrApi as api, orgApi } from '@/api'
import type { Dept, HrCert, HrCertForm, HrExpiry, HrProfileDetail, HrProfileForm, HrProfileList, HrProfileRow } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'

/**
 * 人员档案（OPS-04）：在组织机构人员之外补充学历、用工形式、合同、护士层级与各类证书；
 * 合同、证书、执业证书在参数 hr.warnDays 天内到期或已过期时预警。人员的增删、科室、职称仍在“组织机构 → 人员”维护。
 */
const { t } = useI18n()
const { ln } = useLocaleName()
const { dictLabel, enumLabel } = useFormat()
const dict = useDictStore()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('hr:profile:edit'))
const DICTS = ['TITLE', 'GENDER', 'HR_EDUCATION', 'HR_DEGREE', 'HR_EMPLOY_TYPE', 'HR_CERT_TYPE', 'HR_NURSE_LEVEL']
const STAFF_TYPES = ['DOCTOR', 'NURSE', 'PHARMACIST', 'TECHNICIAN', 'CASHIER', 'ADMIN', 'OTHER']

const q = reactive({ keyword: '', deptId: '', staffType: '', employType: '', status: 1 as number | '', warnOnly: false, page: 1, size: 20 })
const data = ref<HrProfileList>()
const depts = ref<Dept[]>([])
const loading = ref(false)
const exporting = ref(false)
const opts = (type: string) => (dict.items[type] ?? []).filter((i) => i.status === 1)

const params = () => ({
  keyword: q.keyword || undefined, deptId: q.deptId || undefined, staffType: q.staffType || undefined, employType: q.employType || undefined,
  status: q.status === '' ? undefined : q.status, warnOnly: q.warnOnly,
})
async function load() {
  loading.value = true
  try { data.value = await api.profiles({ ...params(), page: q.page, size: q.size }) } finally { loading.value = false }
}
function search() { q.page = 1; load() }
function reset() { Object.assign(q, { keyword: '', deptId: '', staffType: '', employType: '', status: 1, warnOnly: false, page: 1 }); load() }
function quickWarn() { q.warnOnly = true; search() }
async function exportXlsx() {
  exporting.value = true
  try { await api.profilesExport(params()) } finally { exporting.value = false }
}

const tagType = (s?: HrExpiry | null) => (s === 'EXPIRED' ? 'danger' : s === 'EXPIRING' ? 'warning' : s === 'VALID' ? 'success' : 'info')
const expiryText = (s?: HrExpiry | null, days?: number | null) => {
  if (!s || s === 'NONE') return ''
  if (s === 'EXPIRED') return t('hr.expiredDays', { n: Math.abs(days ?? 0) })
  if (s === 'EXPIRING') return t('hr.leftDays', { n: days ?? 0 })
  return t('hr.status.VALID')
}
const deptName = (r: HrProfileRow) => (r.deptName ? ln({ name: r.deptName, nameEn: r.deptNameEn }) : '')

// ---------------------------------------------------------------- 详情抽屉
const drawer = ref(false)
const detail = ref<HrProfileDetail>()
const saving = ref(false)
const emptyForm = (): HrProfileForm => ({ education: null, degree: null, school: null, major: null, gradDate: null, employType: null, workStart: null,
  contractStart: null, contractEnd: null, titleDate: null, nurseLevel: null, remark: null })
const form = reactive<HrProfileForm>(emptyForm())
async function open(r: HrProfileRow) {
  detail.value = await api.profile(r.staffId)
  Object.assign(form, emptyForm(), detail.value.profile ?? {})
  drawer.value = true
}
async function refreshDetail() {
  if (!detail.value) return
  detail.value = await api.profile(detail.value.row.staffId)
  load()
}
const noFuture = (d: Date) => d.getTime() > Date.now()
async function saveProfile() {
  if (form.contractStart && form.contractEnd && form.contractEnd < form.contractStart) return ElMessage.warning(t('hr.contractOrder'))
  saving.value = true
  try {
    detail.value = await api.saveProfile(detail.value!.row.staffId, { ...form })
    ElMessage.success(t('common.saved'))
    load()
  } finally { saving.value = false }
}

// ---------------------------------------------------------------- 证书
const certDlg = ref(false)
const certId = ref<string>()
const cert = reactive<HrCertForm>({ staffId: '', certType: '', certName: null, certNo: null, issuer: null, issuedOn: null, expiresOn: null, remark: null })
function openCert(c?: HrCert) {
  certId.value = c?.id
  Object.assign(cert, { staffId: detail.value!.row.staffId, certType: c?.certType ?? '', certName: c?.certName ?? null, certNo: c?.certNo ?? null,
    issuer: c?.issuer ?? null, issuedOn: c?.issuedOn ?? null, expiresOn: c?.expiresOn ?? null, remark: c?.remark ?? null })
  certDlg.value = true
}
async function saveCert() {
  if (!cert.certType) return ElMessage.warning(t('common.required', { field: t('hr.certType') }))
  if (cert.issuedOn && cert.expiresOn && cert.expiresOn < cert.issuedOn) return ElMessage.warning(t('hr.certOrder'))
  saving.value = true
  try {
    if (certId.value) await api.certUpdate(certId.value, { ...cert })
    else await api.certAdd({ ...cert })
    ElMessage.success(t('common.saved'))
    certDlg.value = false
    await refreshDetail()
  } finally { saving.value = false }
}
async function delCert(c: HrCert) {
  await ElMessageBox.confirm(t('hr.certDeleteConfirm', { name: c.certName || dictLabel('HR_CERT_TYPE', c.certType) }), t('common.confirmTitle'), { type: 'warning' })
  await api.certDelete(c.id)
  ElMessage.success(t('common.operationDone'))
  await refreshDetail()
}

onMounted(async () => {
  await dict.load(DICTS)
  depts.value = await orgApi.depts({ activeOnly: false })
  load()
})
</script>

<template>
  <div class="page">
    <div class="card">
      <el-form inline class="bar" @submit.prevent="search">
        <el-form-item><el-input v-model="q.keyword" :placeholder="t('hr.keywordHint')" clearable data-test="hr-keyword" style="width: 180px" /></el-form-item>
        <el-form-item :label="t('hr.f.dept')">
          <el-select v-model="q.deptId" clearable filterable style="width: 160px" data-test="hr-dept">
            <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="ln(d)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('hr.f.staffType')">
          <el-select v-model="q.staffType" clearable style="width: 110px" data-test="hr-type">
            <el-option v-for="s in STAFF_TYPES" :key="s" :value="s" :label="enumLabel('staffType', s)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('hr.f.employType')">
          <el-select v-model="q.employType" clearable style="width: 130px">
            <el-option v-for="i in opts('HR_EMPLOY_TYPE')" :key="i.itemCode" :value="i.itemCode" :label="ln(i)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('common.status')">
          <el-select v-model="q.status" style="width: 100px">
            <el-option :value="''" :label="t('common.all')" />
            <el-option :value="1" :label="t('hr.active')" />
            <el-option :value="0" :label="t('hr.inactive')" />
          </el-select>
        </el-form-item>
        <el-form-item><el-checkbox v-model="q.warnOnly" data-test="hr-warn-only">{{ t('hr.warnOnly') }}</el-checkbox></el-form-item>
        <el-form-item>
          <el-button type="primary" native-type="submit" data-test="hr-search">{{ t('common.search') }}</el-button>
          <el-button @click="reset">{{ t('common.reset') }}</el-button>
          <el-button :loading="exporting" data-test="hr-export" @click="exportXlsx">{{ t('hr.export') }}</el-button>
        </el-form-item>
      </el-form>

      <div v-if="data" class="summary" data-test="hr-summary">
        <span>{{ t('hr.sum.total', { n: data.summary.total }) }}</span>
        <el-tag :type="data.summary.contractWarn ? 'warning' : 'info'" class="link" @click="quickWarn">{{ t('hr.sum.contract', { n: data.summary.contractWarn }) }}</el-tag>
        <el-tag :type="data.summary.certWarn ? 'warning' : 'info'" class="link" @click="quickWarn">{{ t('hr.sum.cert', { n: data.summary.certWarn }) }}</el-tag>
        <el-tag :type="data.summary.licenseWarn ? 'danger' : 'info'" class="link" @click="quickWarn">{{ t('hr.sum.license', { n: data.summary.licenseWarn }) }}</el-tag>
        <el-tag type="info">{{ t('hr.sum.noProfile', { n: data.summary.noProfile }) }}</el-tag>
        <span class="hint">{{ t('hr.warnHint', { n: data.warnDays }) }}</span>
      </div>

      <el-table v-loading="loading" :data="data?.page.records ?? []" size="small" stripe border data-test="hr-table" row-key="staffId"
                @row-dblclick="open">
        <el-table-column prop="code" :label="t('hr.f.code')" width="90" />
        <el-table-column :label="t('hr.f.name')" width="90">
          <template #default="{ row }">
            <el-link type="primary" :data-test="`hr-open-${row?.code}`" @click="open(row)">{{ row ? ln(row) : '' }}</el-link>
            <el-tag v-if="row && row.status !== 1" size="small" type="info" class="ml">{{ t('hr.inactive') }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('hr.f.dept')" min-width="100"><template #default="{ row }">{{ row ? deptName(row) : '' }}</template></el-table-column>
        <el-table-column :label="t('hr.f.staffType')" width="80"><template #default="{ row }">{{ enumLabel('staffType', row?.staffType) }}</template></el-table-column>
        <el-table-column :label="t('hr.f.title')" width="100"><template #default="{ row }">{{ dictLabel('TITLE', row?.titleCode) }}</template></el-table-column>
        <el-table-column :label="t('hr.f.nurseLevel')" width="70"><template #default="{ row }">{{ dictLabel('HR_NURSE_LEVEL', row?.nurseLevel) }}</template></el-table-column>
        <el-table-column :label="t('hr.f.education')" width="84"><template #default="{ row }">{{ dictLabel('HR_EDUCATION', row?.education) }}</template></el-table-column>
        <el-table-column :label="t('hr.f.employType')" width="96"><template #default="{ row }">{{ dictLabel('HR_EMPLOY_TYPE', row?.employType) }}</template></el-table-column>
        <el-table-column prop="entryDate" :label="t('hr.f.entryDate')" width="96" />
        <el-table-column :label="t('hr.f.contractEnd')" min-width="150">
          <template #default="{ row }">
            <template v-if="row?.contractEnd">
              {{ row.contractEnd }}
              <el-tag v-if="row.contractStatus !== 'VALID'" size="small" :type="tagType(row.contractStatus)">{{ expiryText(row.contractStatus, row.contractDaysLeft) }}</el-tag>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('hr.f.licenseExpiry')" min-width="150">
          <template #default="{ row }">
            <template v-if="row?.licenseExpiry">
              {{ row.licenseExpiry }}
              <el-tag v-if="row.licenseStatus !== 'VALID'" size="small" :type="tagType(row.licenseStatus)">{{ expiryText(row.licenseStatus, row.licenseDaysLeft) }}</el-tag>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('hr.f.certs')" width="80" align="center">
          <template #default="{ row }">
            <span v-if="row">{{ row.certCount }}</span>
            <el-tag v-if="row?.certWarnCount" size="small" type="warning" class="ml">{{ t('hr.certWarnN', { n: row.certWarnCount }) }}</el-tag>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-if="data" class="pager" layout="total, sizes, prev, pager, next" :total="data.page.total" v-model:current-page="q.page"
                     v-model:page-size="q.size" :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
    </div>

    <el-drawer v-model="drawer" size="760px" :title="detail ? `${ln(detail.row)}（${detail.row.code}）` : ''" data-test="hr-drawer">
      <template v-if="detail">
        <el-descriptions :column="3" size="small" border>
          <el-descriptions-item :label="t('hr.f.dept')">{{ deptName(detail.row) }}</el-descriptions-item>
          <el-descriptions-item :label="t('hr.f.staffType')">{{ enumLabel('staffType', detail.row.staffType) }}</el-descriptions-item>
          <el-descriptions-item :label="t('hr.f.title')">{{ dictLabel('TITLE', detail.row.titleCode) }}</el-descriptions-item>
          <el-descriptions-item :label="t('hr.gender')">{{ dictLabel('GENDER', detail.row.gender) }}</el-descriptions-item>
          <el-descriptions-item :label="t('hr.f.entryDate')">{{ detail.row.entryDate }}</el-descriptions-item>
          <el-descriptions-item :label="t('hr.f.licenseExpiry')">
            {{ detail.row.licenseExpiry }}
            <el-tag v-if="detail.row.licenseStatus && detail.row.licenseStatus !== 'NONE'" size="small" :type="tagType(detail.row.licenseStatus)">
              {{ expiryText(detail.row.licenseStatus, detail.row.licenseDaysLeft) }}</el-tag>
          </el-descriptions-item>
        </el-descriptions>
        <p class="hint">{{ t('hr.orgHint') }}</p>

        <h4>{{ t('hr.profile') }}</h4>
        <el-form label-width="110px" size="small" :disabled="!canEdit" class="pf" data-test="hr-profile-form">
          <el-row :gutter="12">
            <el-col :span="8"><el-form-item :label="t('hr.f.education')">
              <el-select v-model="form.education" clearable data-test="hr-edu"><el-option v-for="i in opts('HR_EDUCATION')" :key="i.itemCode" :value="i.itemCode" :label="ln(i)" /></el-select>
            </el-form-item></el-col>
            <el-col :span="8"><el-form-item :label="t('hr.f.degree')">
              <el-select v-model="form.degree" clearable><el-option v-for="i in opts('HR_DEGREE')" :key="i.itemCode" :value="i.itemCode" :label="ln(i)" /></el-select>
            </el-form-item></el-col>
            <el-col :span="8"><el-form-item :label="t('hr.f.nurseLevel')">
              <el-select v-model="form.nurseLevel" clearable data-test="hr-level"><el-option v-for="i in opts('HR_NURSE_LEVEL')" :key="i.itemCode" :value="i.itemCode" :label="ln(i)" /></el-select>
            </el-form-item></el-col>
            <el-col :span="8"><el-form-item :label="t('hr.school')"><el-input v-model="form.school" maxlength="100" /></el-form-item></el-col>
            <el-col :span="8"><el-form-item :label="t('hr.major')"><el-input v-model="form.major" maxlength="100" /></el-form-item></el-col>
            <el-col :span="8"><el-form-item :label="t('hr.gradDate')">
              <el-date-picker v-model="form.gradDate" type="date" value-format="YYYY-MM-DD" :disabled-date="noFuture" style="width: 100%" />
            </el-form-item></el-col>
            <el-col :span="8"><el-form-item :label="t('hr.f.employType')">
              <el-select v-model="form.employType" clearable data-test="hr-emp"><el-option v-for="i in opts('HR_EMPLOY_TYPE')" :key="i.itemCode" :value="i.itemCode" :label="ln(i)" /></el-select>
            </el-form-item></el-col>
            <el-col :span="8"><el-form-item :label="t('hr.workStart')">
              <el-date-picker v-model="form.workStart" type="date" value-format="YYYY-MM-DD" :disabled-date="noFuture" style="width: 100%" />
            </el-form-item></el-col>
            <el-col :span="8"><el-form-item :label="t('hr.titleDate')">
              <el-date-picker v-model="form.titleDate" type="date" value-format="YYYY-MM-DD" :disabled-date="noFuture" style="width: 100%" />
            </el-form-item></el-col>
            <el-col :span="8"><el-form-item :label="t('hr.contractStart')">
              <el-date-picker v-model="form.contractStart" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
            </el-form-item></el-col>
            <el-col :span="8"><el-form-item :label="t('hr.f.contractEnd')">
              <el-date-picker v-model="form.contractEnd" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
            </el-form-item></el-col>
            <el-col :span="24"><el-form-item :label="t('common.remarks')"><el-input v-model="form.remark" maxlength="500" /></el-form-item></el-col>
          </el-row>
        </el-form>
        <div v-if="canEdit" class="right"><el-button type="primary" size="small" :loading="saving" data-test="hr-profile-save" @click="saveProfile">{{ t('common.save') }}</el-button></div>

        <h4>{{ t('hr.certs') }}
          <el-button v-if="canEdit" size="small" class="ml" data-test="hr-cert-add" @click="openCert()">{{ t('hr.certAdd') }}</el-button>
        </h4>
        <el-table :data="detail.certs" size="small" border data-test="hr-cert-table">
          <el-table-column :label="t('hr.certType')" width="110"><template #default="{ row }">{{ dictLabel('HR_CERT_TYPE', row?.certType) }}</template></el-table-column>
          <el-table-column prop="certName" :label="t('hr.certName')" min-width="140" />
          <el-table-column prop="certNo" :label="t('hr.certNo')" width="110" />
          <el-table-column prop="issuedOn" :label="t('hr.issuedOn')" width="96" />
          <el-table-column :label="t('hr.expiresOn')" width="170">
            <template #default="{ row }">
              <template v-if="row">
                {{ row.expiresOn || t('hr.longTerm') }}
                <el-tag v-if="row.status === 'EXPIRING' || row.status === 'EXPIRED'" size="small" :type="tagType(row.status)">{{ expiryText(row.status, row.daysLeft) }}</el-tag>
              </template>
            </template>
          </el-table-column>
          <el-table-column v-if="canEdit" :label="t('common.actions')" width="110">
            <template #default="{ row }">
              <template v-if="row">
                <el-button link type="primary" size="small" @click="openCert(row)">{{ t('common.edit') }}</el-button>
                <el-button link type="danger" size="small" @click="delCert(row)">{{ t('common.delete') }}</el-button>
              </template>
            </template>
          </el-table-column>
        </el-table>
      </template>
    </el-drawer>

    <el-dialog v-model="certDlg" :title="certId ? t('hr.certEdit') : t('hr.certAdd')" width="520px" data-test="hr-cert-dlg">
      <el-form label-width="100px" size="small">
        <el-form-item :label="t('hr.certType')" required>
          <el-select v-model="cert.certType" data-test="hr-cert-type"><el-option v-for="i in opts('HR_CERT_TYPE')" :key="i.itemCode" :value="i.itemCode" :label="ln(i)" /></el-select>
        </el-form-item>
        <el-form-item :label="t('hr.certName')"><el-input v-model="cert.certName" maxlength="100" data-test="hr-cert-name" /></el-form-item>
        <el-form-item :label="t('hr.certNo')"><el-input v-model="cert.certNo" maxlength="64" /></el-form-item>
        <el-form-item :label="t('hr.issuer')"><el-input v-model="cert.issuer" maxlength="100" /></el-form-item>
        <el-form-item :label="t('hr.issuedOn')"><el-date-picker v-model="cert.issuedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="noFuture" /></el-form-item>
        <el-form-item :label="t('hr.expiresOn')">
          <el-date-picker v-model="cert.expiresOn" type="date" value-format="YYYY-MM-DD" />
          <span class="hint ml">{{ t('hr.expiresHint') }}</span>
        </el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="cert.remark" maxlength="200" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="certDlg = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="saving" data-test="hr-cert-save" @click="saveCert">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.bar { margin-bottom: 4px; }
.summary { display: flex; gap: 10px; align-items: center; margin: 4px 0 10px; flex-wrap: wrap; }
.link { cursor: pointer; }
.hint { color: #909399; font-size: 12px; }
.ml { margin-left: 6px; }
.pager { margin-top: 10px; justify-content: flex-end; }
.right { text-align: right; }
h4 { margin: 16px 0 8px; }
.pf :deep(.el-select) { width: 100%; }
</style>
