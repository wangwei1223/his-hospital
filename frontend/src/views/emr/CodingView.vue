<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { frontPageApi } from '@/api'
import type { FpWorkRow } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import DeptSelect from '@/components/DeptSelect.vue'
import { useDictStore } from '@/stores/dict'

/** 病案编码（EMR-07）：某段时间出院的患者及其病案首页状态，打开首页编码审核。 */
const { t } = useI18n()
const router = useRouter()
const { dateTime, dictLabel, age } = useFormat()
const { ln } = useLocaleName()
const STATUSES = ['', 'SUBMITTED', 'RETURNED', 'CODED', 'DRAFT', 'NONE'] as const
const q = reactive({ status: 'SUBMITTED' as string, deptId: '', keyword: '',
  range: [dayjs().subtract(29, 'day').format('YYYY-MM-DD'), dayjs().format('YYYY-MM-DD')] as [string, string] | null })
const rows = ref<FpWorkRow[]>([])
const counts = ref<Record<string, number>>({})
const loading = ref(false)
const statusType = (s?: string) => (s === 'CODED' ? 'success' : s === 'SUBMITTED' ? 'primary' : s === 'RETURNED' ? 'danger' : s === 'NONE' ? 'info' : 'warning')
const total = () => Object.values(counts.value).reduce((a, b) => a + b, 0)

async function load() {
  loading.value = true
  try {
    const r = await frontPageApi.worklist({ from: q.range?.[0], to: q.range?.[1], deptId: q.deptId || undefined,
      keyword: q.keyword.trim() || undefined, status: q.status || undefined })
    rows.value = r.rows
    counts.value = r.counts
  } finally { loading.value = false }
}
function open(r: FpWorkRow) { router.push({ path: `/emr/front-page/${r.admissionId}`, query: { from: 'coding' } }) }
onMounted(() => { useDictStore().load(['GENDER']); load() })
</script>

<template>
  <div class="page-wrap">
    <el-card shadow="never">
      <template #header>
        <b>{{ t('fp.coding.title') }}</b>
        <span class="muted small hint">{{ t('fp.coding.hint') }}</span>
      </template>
      <div class="filters">
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" :start-placeholder="t('fp.coding.range')"
                        :end-placeholder="t('fp.coding.range')" style="width: 260px" data-test="cd-range" @change="load" />
        <DeptSelect v-model="q.deptId" unit-type="CLINICAL" :placeholder="t('fp.coding.dept')" style="width: 180px" @change="load" />
        <el-input v-model="q.keyword" :placeholder="t('fp.coding.keyword')" clearable style="width: 240px" data-test="cd-keyword" @keyup.enter="load" @clear="load" />
        <el-button type="primary" icon="Search" data-test="cd-search" @click="load">{{ t('common.search') }}</el-button>
      </div>
      <el-radio-group v-model="q.status" class="tabs" data-test="cd-status" @change="load">
        <el-radio-button v-for="s in STATUSES" :key="s" :value="s" :data-test="`cd-status-${s || 'ALL'}`">
          {{ s ? t(`fp.status.${s}`) : t('common.all') }} ({{ s ? counts[s] ?? 0 : total() }})
        </el-radio-button>
      </el-radio-group>
      <el-table v-loading="loading" :data="rows" border stripe size="small" data-test="cd-table">
        <el-table-column :label="t('fp.coding.patient')" min-width="170">
          <template #default="{ row }">
            <template v-if="row">
              <b>{{ row.patientName }}</b> <span class="muted">{{ dictLabel('GENDER', row.genderCode) }} {{ age(row.age) }}</span>
              <div class="muted">{{ row.admissionNo }} · {{ row.patientNo }}</div>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('fp.coding.dept')" min-width="100">
          <template #default="{ row }">{{ row ? ln({ name: row.deptName, nameEn: row.deptNameEn ?? undefined }) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('fp.coding.dischargedAt')" width="140">
          <template #default="{ row }">{{ row ? dateTime(row.dischargedAt).slice(0, 16) : '' }}</template>
        </el-table-column>
        <el-table-column prop="days" :label="t('fp.coding.days')" width="80" align="right" />
        <el-table-column prop="doctorName" :label="t('fp.coding.doctor')" width="100" />
        <el-table-column :label="t('fp.coding.mainDiag')" min-width="200">
          <template #default="{ row }"><template v-if="row?.mainDiagName">{{ row.mainDiagName }} <b>{{ row.mainDiagCode }}</b></template></template>
        </el-table-column>
        <el-table-column :label="t('fp.coding.totalFee')" width="110" align="right">
          <template #default="{ row }">{{ row?.totalFee != null ? Number(row.totalFee).toFixed(2) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="150">
          <template #default="{ row }">
            <template v-if="row?.status">
              <el-tag :type="statusType(row.status)" size="small" :data-test="`cd-st-${row.admissionNo}`">{{ t(`fp.status.${row.status}`) }}</el-tag>
              <div v-if="row.status === 'RETURNED' && row.returnReason" class="muted small ellipsis" :title="row.returnReason">{{ row.returnReason }}</div>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('fp.coding.submitted')" width="150">
          <template #default="{ row }"><template v-if="row?.submittedName">{{ row.submittedName }}<div class="muted small">{{ dateTime(row.submittedAt).slice(0, 16) }}</div></template></template>
        </el-table-column>
        <el-table-column :label="t('fp.coding.coded')" width="150">
          <template #default="{ row }"><template v-if="row?.codedName">{{ row.codedName }}<div class="muted small">{{ dateTime(row.codedAt).slice(0, 16) }}</div></template></template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" width="90" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row?.admissionId" link type="primary" :data-test="`cd-open-${row.admissionNo}`" @click="open(row)">{{ t('fp.coding.open') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<style scoped>
.page-wrap { padding: 12px 16px; }
.filters { display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 10px; }
.tabs { margin-bottom: 10px; }
.muted { color: var(--el-text-color-secondary); }
.small { font-size: 12px; }
.hint { margin-left: 10px; }
.ellipsis { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>
