<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { orgApi, ruleApi } from '@/api'
import type { Dept, Staff } from '@/api/types'
import { useDictStore } from '@/stores/dict'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'
import DictSelect from '@/components/DictSelect.vue'
import DeptSelect from '@/components/DeptSelect.vue'

const { t } = useI18n()
const dict = useDictStore()
const { ln } = useLocaleName()
const { date, dictLabel, enumLabel } = useFormat()
const TYPES = ['DOCTOR', 'NURSE', 'PHARMACIST', 'TECHNICIAN', 'CASHIER', 'ADMIN', 'OTHER']
const q = reactive({ keyword: '', deptId: undefined as string | undefined, staffType: '', page: 1, size: 20 })
const rows = ref<Staff[]>([])
const total = ref(0)
const depts = ref<Dept[]>([])
const visible = ref(false)
const editId = ref<string>()
const masked = reactive({ idNo: '', phone: '' })
const form = reactive<Record<string, string | undefined>>({})
/** 抗菌药物处方权：空 = 按职称默认（参数 rx.abxLevelByTitle）；单独接口保存并记审计。 */
const ABX = ['NONE', 'UNRESTRICTED', 'RESTRICTED', 'SPECIAL']
const abx = ref('')
let abxBefore = ''

async function load() { const r = await orgApi.staff(q); rows.value = r.records; total.value = r.total }
const deptName = (id?: string) => ln(depts.value.find((d) => d.id === id))
const licenseType = (s: string) => ({ VALID: 'success', EXPIRING: 'warning', EXPIRED: 'danger', NONE: 'info' })[s] as 'success'

function open(s?: Staff) {
  editId.value = s?.id
  Object.assign(form, {
    name: s?.name ?? '', nameEn: s?.nameEn ?? '', genderCode: s?.genderCode, birthDate: s?.birthDate, deptId: s?.deptId,
    staffType: s?.staffType ?? 'DOCTOR', titleCode: s?.titleCode, licenseNo: s?.licenseNo ?? '', licenseExpiry: s?.licenseExpiry,
    idNo: '', phone: '', entryDate: s?.entryDate,
  })
  abx.value = s?.abxLevel ?? ''
  abxBefore = abx.value
  Object.assign(masked, { idNo: s?.idNoMasked ?? '', phone: s?.phoneMasked ?? '' })
  visible.value = true
}
async function save() {
  const body: Record<string, unknown> = { ...form }
  if (editId.value) { if (!form.idNo) body.idNo = null; if (!form.phone) body.phone = null }
  const saved = await orgApi.saveStaff(editId.value, body)
  if (abx.value !== abxBefore) await ruleApi.staffAbx(saved.id, abx.value || null)
  ElMessage.success(t('common.saved'))
  visible.value = false
  load()
}
async function toggle(s: Staff) { await orgApi.staffStatus(s.id, s.status === 1 ? 0 : 1); load() }
onMounted(async () => { dict.load(['GENDER', 'TITLE']); depts.value = await orgApi.depts({ activeOnly: false }); load() })
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-input v-model="q.keyword" :placeholder="`${t('org.staffCode')} / ${t('org.staffName')} / PY`" clearable style="width: 220px" @keyup.enter="load" />
        <DeptSelect v-model="q.deptId" :placeholder="t('org.dept_')" style="width: 180px" />
        <el-select v-model="q.staffType" clearable :placeholder="t('org.staffType')" style="width: 140px">
          <el-option v-for="k in TYPES" :key="k" :value="k" :label="enumLabel('staffType', k)" />
        </el-select>
        <el-button type="primary" @click="q.page = 1; load()">{{ t('common.search') }}</el-button>
        <span class="spacer" />
        <el-button type="primary" icon="Plus" @click="open()">{{ t('org.newStaff') }}</el-button>
      </div>
      <el-table :data="rows" border stripe>
        <el-table-column :label="t('org.staffCode')" prop="code" width="110" class-name="mono" />
        <el-table-column :label="t('org.staffName')" min-width="100"><template #default="{ row }">{{ ln(row) }}</template></el-table-column>
        <el-table-column :label="t('patient.sex')" width="70"><template #default="{ row }">{{ dictLabel('GENDER', row.genderCode) }}</template></el-table-column>
        <el-table-column :label="t('org.dept_')" width="130"><template #default="{ row }">{{ deptName(row.deptId) }}</template></el-table-column>
        <el-table-column :label="t('org.staffType')" width="100"><template #default="{ row }">{{ enumLabel('staffType', row.staffType) }}</template></el-table-column>
        <el-table-column :label="t('org.title')" width="150"><template #default="{ row }">{{ dictLabel('TITLE', row.titleCode) }}</template></el-table-column>
        <el-table-column :label="t('clinic.abxLevel')" width="130">
          <template #default="{ row }"><template v-if="row.staffType === 'DOCTOR'">{{ row.abxLevel ? enumLabel('antibacterial', row.abxLevel) : t('clinic.abxByTitle') }}</template></template>
        </el-table-column>
        <el-table-column :label="t('org.licenseExpiry')" width="120"><template #default="{ row }">{{ date(row.licenseExpiry) }}</template></el-table-column>
        <el-table-column :label="t('org.licenseStatus')" width="150">
          <template #default="{ row }">
            <el-tag :type="licenseType(row.licenseStatus)" size="small">{{ enumLabel('licenseStatus', row.licenseStatus) }}</el-tag>
            <span v-if="row.licenseStatus === 'EXPIRING'" class="hint"> {{ t('org.daysLeft', { n: row.licenseDaysLeft }) }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('org.phone_')" prop="phoneMasked" width="130" class-name="mono" />
        <el-table-column :label="t('common.status')" width="80"><template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('org.onJob') : t('org.left') }}</el-tag></template></el-table-column>
        <el-table-column :label="t('common.actions')" width="130" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="open(row)">{{ t('common.edit') }}</el-button>
            <el-button link :type="row.status === 1 ? 'danger' : 'success'" @click="toggle(row)">{{ row.status === 1 ? t('common.disable') : t('common.enable') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager"><el-pagination v-model:current-page="q.page" v-model:page-size="q.size" :total="total" layout="total, prev, pager, next" @change="load" /></div>
    </div>
    <el-dialog v-model="visible" :title="editId ? t('common.edit') : t('org.newStaff')" width="700px">
      <el-form :model="form" label-width="140px">
        <el-row :gutter="12">
          <el-col :span="12"><el-form-item :label="t('org.staffName')" required><el-input v-model="form.name" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('common.nameEn')"><el-input v-model="form.nameEn" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('patient.sex')"><DictSelect v-model="form.genderCode" type="GENDER" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('patient.birthDate')"><el-date-picker v-model="form.birthDate" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('org.dept_')"><DeptSelect v-model="form.deptId" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('org.staffType')"><el-select v-model="form.staffType"><el-option v-for="k in TYPES" :key="k" :value="k" :label="enumLabel('staffType', k)" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('org.title')"><DictSelect v-model="form.titleCode" type="TITLE" /></el-form-item></el-col>
          <el-col v-if="form.staffType === 'DOCTOR'" :span="12"><el-form-item :label="t('clinic.abxLevel')">
            <el-select v-model="abx" data-test="abx-level">
              <el-option value="" :label="t('clinic.abxByTitle')" />
              <el-option v-for="k in ABX" :key="k" :value="k" :label="enumLabel('antibacterial', k)" />
            </el-select>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('org.entryDate')"><el-date-picker v-model="form.entryDate" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('org.licenseNo')"><el-input v-model="form.licenseNo" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('org.licenseExpiry')"><el-date-picker v-model="form.licenseExpiry" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('org.idNo')"><el-input v-model="form.idNo" :placeholder="editId ? masked.idNo || t('org.sensitiveKeep') : ''" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('org.phone_')"><el-input v-model="form.phone" :placeholder="editId ? masked.phone || t('org.sensitiveKeep') : ''" /></el-form-item></el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
