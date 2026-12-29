<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ipdApi, orgApi } from '@/api'
import type { Admission, Dept } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import AdmissionDrawer from './AdmissionDrawer.vue'
import { conditionTag, money, statusTag, useIpd } from './useIpd'

/** 在院患者：按病区 / 科室 / 状态 / 余额不足筛选；详情里收退押金、撤销入院。病区护士只看本病区。 */
const { t } = useI18n()
const { dictLabel, enumLabel, age, dateTime } = useFormat()
const { ln } = useLocaleName()
const { deptName, wardName, staffName } = useIpd()
const dict = useDictStore()

const STATUS = ['ACTIVE', 'REGISTERED', 'IN_WARD', 'TRANSFERRING', 'DISCHARGED', 'SETTLED', 'CANCELLED', 'ALL']
const q = reactive({ wardId: '', deptId: '', status: 'ACTIVE', keyword: '', lowBalance: false, page: 1, size: 20 })
const rows = ref<Admission[]>([])
const total = ref(0)
const loading = ref(false)
const wards = ref<Dept[]>([])
const depts = ref<Dept[]>([])
const warn = ref(1000)
const drawer = ref<InstanceType<typeof AdmissionDrawer>>()

async function load() {
  loading.value = true
  try {
    const r = await ipdApi.admissions({ wardId: q.wardId || undefined, deptId: q.deptId || undefined, status: q.status, keyword: q.keyword.trim() || undefined,
      lowBalance: q.lowBalance || undefined, page: q.page, size: q.size })
    rows.value = r.records
    total.value = r.total
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }

onMounted(async () => {
  dict.load(['GENDER'])
  const [w, all, s] = await Promise.all([ipdApi.wards(), orgApi.depts({}), ipdApi.settings()])
  wards.value = w
  depts.value = all.filter((d) => d.inpatient === 1 && d.unitType !== 'WARD' && d.status === 1)
  warn.value = s.depositWarnAmount
  load()
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="q.wardId" clearable :placeholder="t('ipd.allWards')" style="width: 150px" @change="search">
          <el-option v-for="w in wards" :key="w.id" :value="w.id!" :label="ln(w)" />
        </el-select>
        <el-select v-model="q.deptId" clearable :placeholder="t('ipd.allDepts')" style="width: 140px" @change="search">
          <el-option v-for="d in depts" :key="d.id" :value="d.id!" :label="ln(d)" />
        </el-select>
        <el-select v-model="q.status" style="width: 120px" data-test="status-filter" @change="search">
          <el-option v-for="s in STATUS" :key="s" :value="s" :label="s === 'ACTIVE' ? t('ipd.statusActive') : s === 'ALL' ? t('common.all') : enumLabel('admissionStatus', s)" />
        </el-select>
        <el-input v-model="q.keyword" :placeholder="t('ipd.listSearch')" clearable style="width: 220px" @keyup.enter="search" @clear="search" />
        <el-checkbox v-model="q.lowBalance" data-test="low-balance" @change="search">{{ t('ipd.onlyLowBalance', { n: warn }) }}</el-checkbox>
        <el-button type="primary" @click="search">{{ t('common.search') }}</el-button>
      </div>
      <el-table v-loading="loading" :data="rows" size="small" stripe data-test="inpatient-table" @row-dblclick="(r: Admission) => drawer?.open(r.id)">
        <el-table-column :label="t('ipd.admissionNo')" width="130">
          <template #default="{ row }"><el-button link type="primary" @click="drawer?.open(row.id)">{{ row.admissionNo }}</el-button></template>
        </el-table-column>
        <el-table-column :label="t('patient.name')" min-width="110">
          <template #default="{ row }">{{ row.patientName }} <span class="hint">{{ dictLabel('GENDER', row.genderCode) }} {{ age(row.age) }}</span></template>
        </el-table-column>
        <el-table-column :label="t('ipd.wardBed')" min-width="120">
          <template #default="{ row }">{{ wardName(row) }}<b v-if="row.bedNo"> · {{ t('ipd.bedNoFmt', { no: row.bedNo }) }}</b></template>
        </el-table-column>
        <el-table-column :label="t('ipd.dept')" width="90"><template #default="{ row }">{{ deptName(row) }}</template></el-table-column>
        <el-table-column :label="t('ipd.doctor')" width="80"><template #default="{ row }">{{ staffName(row.doctorName, row.doctorNameEn) }}</template></el-table-column>
        <el-table-column :label="t('ipd.diagnosis')" prop="diagName" min-width="130" show-overflow-tooltip />
        <el-table-column :label="t('ipd.condition')" width="64">
          <template #default="{ row }"><el-tag size="small" :type="conditionTag(row.admitCondition)">{{ enumLabel('admitCondition', row.admitCondition) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('opd.settleType')" width="64"><template #default="{ row }">{{ enumLabel('settleType', row.settleType) }}</template></el-table-column>
        <el-table-column :label="t('ipd.admittedAt')" width="140"><template #default="{ row }">{{ dateTime(row.admittedAt) }}</template></el-table-column>
        <el-table-column :label="t('ipd.days')" width="60" align="right" prop="days" />
        <el-table-column :label="t('ipd.depositTotal')" width="90" align="right"><template #default="{ row }">{{ money(row.deposit) }}</template></el-table-column>
        <el-table-column :label="t('ipd.balance')" width="96" align="right">
          <template #default="{ row }"><span :class="{ low: row.lowBalance }">{{ money(row.balance) }}</span></template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="80">
          <template #default="{ row }"><el-tag size="small" :type="statusTag(row.status)">{{ enumLabel('admissionStatus', row.status) }}</el-tag></template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" :total="total" layout="total, sizes, prev, pager, next"
                     style="margin-top: 12px" @current-change="load" @size-change="search" />
    </div>
    <AdmissionDrawer ref="drawer" @changed="load" />
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.low { color: var(--el-color-danger); font-weight: 600; }
</style>
