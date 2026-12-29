<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import { criticalApi } from '@/api'
import type { CriticalVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'

/** 危急值登记（EXM-04）：报告时间、通知、护士知晓、医生处置全程留痕；超时未处理标红。范围按本人 / 本科室 / 本病区。 */
const { t, locale } = useI18n()
const { dateTime, enumLabel } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const today = dayjs().format('YYYY-MM-DD')
const q = reactive({ keyword: '', status: '', overdue: false, range: [dayjs().subtract(29, 'day').format('YYYY-MM-DD'), today] as [string, string] | null,
  page: 1, size: 20 })
const rows = ref<CriticalVO[]>([])
const total = ref(0)
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    const r = await criticalApi.page({ keyword: q.keyword.trim() || undefined, status: q.status || undefined, overdue: q.overdue || undefined,
      from: q.range?.[0], to: q.range?.[1], page: q.page, size: q.size })
    rows.value = r.records
    total.value = Number(r.total)
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }

const itemsText = (x: CriticalVO) => (locale.value === 'en-US' && x.itemsEn ? x.itemsEn : x.items)
const place = (x: CriticalVO) => x.visitType === 'IPD'
  ? [x.wardName ? ln({ name: x.wardName, nameEn: x.wardNameEn ?? undefined }) : '', x.bedNo ? t('ipd.bedNoFmt', { no: x.bedNo }) : ''].filter(Boolean).join(' ')
  : (x.deptName ? ln({ name: x.deptName, nameEn: x.deptNameEn ?? undefined }) : '')
const rowClass = ({ row }: { row: CriticalVO }) => (row.overdue ? 'row-over' : '')
const TAG: Record<string, 'danger' | 'success' | 'info'> = { PENDING: 'danger', HANDLED: 'success', VOID: 'info' }

async function handle(x: CriticalVO) {
  const { value } = await ElMessageBox.prompt(`${x.patientName} · ${itemsText(x)}`, t('crit.handle'), {
    inputPlaceholder: t('crit.measurePh'), inputValidator: (v) => !!v?.trim() || t('crit.measureRequired') })
  await criticalApi.handle(x.id, value.trim())
  ElMessage.success(t('crit.handled'))
  load()
}

onMounted(load)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-input v-model="q.keyword" :placeholder="t('crit.searchPh')" clearable style="width: 220px" @keyup.enter="search" @clear="search" />
        <el-select v-model="q.status" :placeholder="t('common.status')" clearable style="width: 130px" @change="search">
          <el-option v-for="s in ['PENDING', 'HANDLED', 'VOID']" :key="s" :label="enumLabel('criticalStatus', s)" :value="s" />
        </el-select>
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 260px" @change="search" />
        <el-checkbox v-model="q.overdue" @change="search">{{ t('crit.onlyOverdue') }}</el-checkbox>
        <el-button type="primary" icon="Search" @click="search">{{ t('common.search') }}</el-button>
      </div>
      <el-table v-loading="loading" :data="rows" size="small" border :row-class-name="rowClass" data-test="critical-table">
        <el-table-column :label="t('common.status')" width="110">
          <template #default="{ row }">
            <el-tag size="small" :type="TAG[row.status]">{{ enumLabel('criticalStatus', row.status) }}</el-tag>
            <el-tag v-if="row.escalatedAt" size="small" type="danger" effect="dark" class="esc">{{ t('crit.escalated') }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('crit.patient')" min-width="150">
          <template #default="{ row }"><b>{{ row.patientName }}</b>
            <div class="hint">{{ row.visitType === 'IPD' ? row.admissionNo : t('crit.opd') }} {{ place(row) }}</div></template>
        </el-table-column>
        <el-table-column :label="t('crit.items')" min-width="220">
          <template #default="{ row }"><span class="items">{{ itemsText(row) }}</span><div class="hint">{{ row.reqNo }}</div></template>
        </el-table-column>
        <el-table-column :label="t('crit.doctor')" width="110"><template #default="{ row }">{{ row.doctorName }}</template></el-table-column>
        <el-table-column :label="t('crit.reportedAt')" width="140"><template #default="{ row }">{{ dateTime(row.reportedAt).slice(0, 16) }}</template></el-table-column>
        <el-table-column :label="t('crit.wait')" width="100" align="right">
          <template #default="{ row }"><span :class="{ over: row.overdue }">{{ t('crit.minutes', { n: row.waitMinutes }) }}</span></template>
        </el-table-column>
        <el-table-column :label="t('crit.nurseReadCol')" width="140">
          <template #default="{ row }"><template v-if="row.nurseReadName">{{ row.nurseReadName }}<div class="hint">{{ dateTime(row.nurseReadAt).slice(5, 16) }}</div></template></template>
        </el-table-column>
        <el-table-column :label="t('crit.measure')" min-width="200">
          <template #default="{ row }"><template v-if="row.handledName">{{ row.measure }}
            <div class="hint">{{ row.handledName }} {{ dateTime(row.handledAt).slice(5, 16) }}</div></template></template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" width="130" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.status === 'PENDING' && auth.has('exam:critical:handle')" link type="danger" @click="handle(row)">{{ t('crit.handle') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, prev, pager, next, sizes" :total="total"
                     @current-change="load" @size-change="search" />
    </div>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.items { color: var(--el-color-danger); font-weight: 600; }
.over { color: var(--el-color-danger); font-weight: 600; }
.esc { display: table; margin-top: 4px; }
.pager { margin-top: 12px; justify-content: flex-end; }
:deep(.row-over) { background: var(--el-color-danger-light-9); }
</style>
