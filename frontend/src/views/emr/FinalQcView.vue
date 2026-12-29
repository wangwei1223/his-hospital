<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage } from 'element-plus'
import { caseApi } from '@/api'
import type { CaseStatRow, CaseStats, CaseWorkRow, ScoreItem, ScoreItemForm } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import DeptSelect from '@/components/DeptSelect.vue'
import { useDictStore } from '@/stores/dict'
import { IPD_TYPES } from '@/emr/templates'
import { CASE_TAG, GRADE_TAG, FP_TAG } from '@/emr/caseStatus'

/** 终末质控（EMR-09）：出院病历评审工作单、评分标准维护、质控统计。 */
const { t, locale } = useI18n()
const router = useRouter()
const { dateTime, dictLabel, age } = useFormat()
const { ln } = useLocaleName()
const tab = ref<'worklist' | 'items' | 'stats'>('worklist')

// ---------------------------------------------------------------- 工作单
const STATUSES = ['', 'NONE', 'SCORING', 'RETURNED', 'RECTIFIED', 'PASSED', 'ARCHIVED'] as const
const q = reactive({ status: 'NONE' as string, deptId: '', keyword: '',
  range: [dayjs().subtract(29, 'day').format('YYYY-MM-DD'), dayjs().format('YYYY-MM-DD')] as [string, string] | null })
const rows = ref<CaseWorkRow[]>([])
const counts = ref<Record<string, number>>({})
const loading = ref(false)
const total = () => Object.values(counts.value).reduce((a, b) => a + b, 0)
async function load() {
  loading.value = true
  try {
    const r = await caseApi.worklist({ from: q.range?.[0], to: q.range?.[1], deptId: q.deptId || undefined,
      keyword: q.keyword.trim() || undefined, status: q.status || undefined })
    rows.value = r.rows
    counts.value = r.counts
  } finally { loading.value = false }
}
const open = (r: CaseWorkRow) => router.push({ path: `/emr/case/${r.admissionId}` })

// ---------------------------------------------------------------- 评分标准
const items = ref<ScoreItem[]>([])
const CATS = ['FRONT_PAGE', 'ADMISSION', 'COURSE', 'DISCHARGE', 'CONSENT', 'GENERAL']
async function loadItems() { items.value = await caseApi.items() }
const dlg = reactive({ visible: false, id: '' as string, saving: false,
  form: { code: '', category: 'GENERAL', content: '', contentEn: '', points: 1, maxPoints: null as number | null, veto: false, docType: '', enabled: true, sortNo: 999 } })
const editing = computed(() => items.value.find((i) => i.id === dlg.id))
function editItem(i?: ScoreItem) {
  dlg.id = i?.id ?? ''
  dlg.form = i ? { code: i.code, category: i.category, content: i.content, contentEn: i.contentEn ?? '', points: Number(i.points),
    maxPoints: i.maxPoints == null ? null : Number(i.maxPoints), veto: i.veto, docType: i.docType ?? '', enabled: i.enabled, sortNo: i.sortNo }
    : { code: '', category: 'GENERAL', content: '', contentEn: '', points: 1, maxPoints: null, veto: false, docType: '', enabled: true, sortNo: 999 }
  dlg.visible = true
}
async function saveItem() {
  const f: ScoreItemForm = { ...dlg.form, contentEn: dlg.form.contentEn.trim() || null, docType: dlg.form.docType || '' }
  dlg.saving = true
  try {
    if (dlg.id) await caseApi.updateItem(dlg.id, f)
    else await caseApi.createItem(f)
    dlg.visible = false
    ElMessage.success(t('common.saved'))
    loadItems()
  } finally { dlg.saving = false }
}
const itemText = (i: { content: string; contentEn: string | null }) => (locale.value === 'en-US' && i.contentEn ? i.contentEn : i.content)

// ---------------------------------------------------------------- 统计
const sq = reactive({ range: [dayjs().startOf('month').format('YYYY-MM-DD'), dayjs().format('YYYY-MM-DD')] as [string, string] | null })
const stats = ref<CaseStats | null>(null)
const statRows = computed<(CaseStatRow & { isTotal?: boolean })[]>(() => stats.value ? [...stats.value.rows, { ...stats.value.total, isTotal: true }] : [])
async function loadStats() { stats.value = await caseApi.stats({ from: sq.range?.[0], to: sq.range?.[1] }) }
const totalClass = ({ row }: { row: { isTotal?: boolean } }) => (row?.isTotal ? 'total-row' : '')
const pct = (a: number, b: number) => (b ? `${((a * 100) / b).toFixed(1)}%` : '')

function switchTab(v: string | number) {
  if (v === 'items' && !items.value.length) loadItems()
  if (v === 'stats' && !stats.value) loadStats()
}
onMounted(() => { useDictStore().load(['GENDER']); load() })
</script>

<template>
  <div class="page-wrap">
    <el-card shadow="never">
      <template #header>
        <b>{{ t('fqc.title') }}</b>
        <span class="muted small hint">{{ t('fqc.hint') }}</span>
      </template>
      <el-tabs v-model="tab" @tab-change="switchTab">
        <!-- ============================== 工作单 -->
        <el-tab-pane :label="t('fqc.tab.worklist')" name="worklist">
          <div class="filters">
            <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" :start-placeholder="t('fqc.range')"
                            :end-placeholder="t('fqc.range')" style="width: 260px" data-test="fq-range" @change="load" />
            <DeptSelect v-model="q.deptId" unit-type="CLINICAL" :placeholder="t('fqc.dept')" style="width: 180px" @change="load" />
            <el-input v-model="q.keyword" :placeholder="t('fqc.keyword')" clearable style="width: 240px" data-test="fq-keyword" @keyup.enter="load" @clear="load" />
            <el-button type="primary" icon="Search" data-test="fq-search" @click="load">{{ t('common.search') }}</el-button>
          </div>
          <el-radio-group v-model="q.status" class="tabs" @change="load">
            <el-radio-button v-for="s in STATUSES" :key="s" :value="s" :data-test="`fq-status-${s || 'ALL'}`">
              {{ s ? t(`fqc.status.${s}`) : t('common.all') }} ({{ s ? counts[s] ?? 0 : total() }})
            </el-radio-button>
          </el-radio-group>
          <el-table v-loading="loading" :data="rows" border stripe size="small" data-test="fq-table">
            <el-table-column :label="t('fqc.patient')" min-width="170">
              <template #default="{ row }">
                <template v-if="row">
                  <b>{{ row.patientName }}</b> <span class="muted">{{ dictLabel('GENDER', row.genderCode) }} {{ age(row.age) }}</span>
                  <div class="muted">{{ row.admissionNo }} · {{ row.patientNo }}</div>
                </template>
              </template>
            </el-table-column>
            <el-table-column :label="t('fqc.dept')" min-width="100">
              <template #default="{ row }">{{ row ? ln({ name: row.deptName, nameEn: row.deptNameEn ?? undefined }) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('fqc.dischargedAt')" width="140">
              <template #default="{ row }">{{ row ? dateTime(row.dischargedAt).slice(0, 16) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('fqc.doctor')" width="100">
              <template #default="{ row }">{{ row ? ln({ name: row.doctorName ?? '', nameEn: row.doctorNameEn ?? undefined }) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('fqc.mainDiag')" min-width="180">
              <template #default="{ row }"><template v-if="row?.mainDiagName">{{ row.mainDiagName }} <b>{{ row.mainDiagCode }}</b></template></template>
            </el-table-column>
            <el-table-column :label="t('fqc.fpStatus')" width="110">
              <template #default="{ row }"><el-tag v-if="row?.fpStatus" :type="FP_TAG[row.fpStatus]" size="small">{{ t(`fp.status.${row.fpStatus}`) }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('common.status')" width="130">
              <template #default="{ row }">
                <template v-if="row?.status">
                  <el-tag :type="CASE_TAG[row.status]" size="small" :data-test="`fq-st-${row.admissionNo}`">{{ t(`fqc.status.${row.status}`) }}</el-tag>
                  <div v-if="row.round > 1" class="muted small">{{ t('fqc.round', { n: row.round }) }}</div>
                </template>
              </template>
            </el-table-column>
            <el-table-column :label="t('fqc.score')" width="120">
              <template #default="{ row }">
                <template v-if="row?.score != null">
                  <b>{{ Number(row.score) }}</b> <el-tag :type="GRADE_TAG[row.grade]" size="small">{{ t(`fqc.grade.${row.grade}`) }}</el-tag>
                  <div v-if="row.firstScore != null" class="muted small">{{ t('fqc.firstScore') }} {{ Number(row.firstScore) }} {{ t(`fqc.grade.${row.firstGrade}`) }}</div>
                </template>
              </template>
            </el-table-column>
            <el-table-column :label="t('fqc.pending')" width="80" align="right">
              <template #default="{ row }"><span v-if="row?.pendingFix" class="danger">{{ row.pendingFix }}</span></template>
            </el-table-column>
            <el-table-column :label="t('fqc.archiveDue')" width="110">
              <template #default="{ row }">
                <template v-if="row?.archiveDue && row.status !== 'ARCHIVED'">
                  <span :class="{ danger: row.archiveOverdue }">{{ row.archiveDue }}</span>
                  <div v-if="row.archiveOverdue" class="danger small">{{ t('fqc.overdue') }}</div>
                </template>
              </template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" width="80" fixed="right">
              <template #default="{ row }">
                <el-button v-if="row?.admissionId" link type="primary" :data-test="`fq-open-${row.admissionNo}`" @click="open(row)">
                  {{ row.status === 'ARCHIVED' ? t('fqc.view') : t('fqc.open') }}</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <!-- ============================== 评分标准 -->
        <el-tab-pane :label="t('fqc.tab.items')" name="items">
          <div class="filters">
            <el-button type="primary" icon="Plus" data-test="fq-add-item" @click="editItem()">{{ t('fqc.addItem') }}</el-button>
            <span class="muted small">{{ t('fqc.itemsHint') }}</span>
          </div>
          <el-table :data="items" border stripe size="small" data-test="fq-items">
            <el-table-column prop="code" :label="t('fqc.code')" width="80" />
            <el-table-column :label="t('fqc.category')" width="130">
              <template #default="{ row }">{{ row?.category ? t(`fqc.cat.${row.category}`) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('fqc.itemContent')" min-width="320">
              <template #default="{ row }"><template v-if="row">{{ itemText(row) }}
                <el-tag v-if="row.veto" type="danger" size="small" effect="dark">{{ t('fqc.vetoTag') }}</el-tag></template></template>
            </el-table-column>
            <el-table-column :label="t('fqc.points')" width="90" align="right">
              <template #default="{ row }">{{ row && !row.veto ? Number(row.points) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('fqc.maxPoints')" width="70" align="right">
              <template #default="{ row }">{{ row?.maxPoints != null ? Number(row.maxPoints) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('fqc.autoKey')" width="90" align="center">
              <template #default="{ row }"><el-icon v-if="row?.autoKey" :title="row.autoKey"><Check /></el-icon></template>
            </el-table-column>
            <el-table-column :label="t('fqc.docType')" width="130">
              <template #default="{ row }">{{ row?.docType ? t(`emr.docType.${row.docType}`) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('fqc.enabled')" width="70" align="center">
              <template #default="{ row }"><el-tag v-if="row" :type="row.enabled ? 'success' : 'info'" size="small">{{ row.enabled ? t('common.yes') : t('common.no') }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" width="70" fixed="right">
              <template #default="{ row }"><el-button v-if="row?.id" link type="primary" :data-test="`fq-item-${row.code}`" @click="editItem(row)">{{ t('fqc.edit') }}</el-button></template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <!-- ============================== 统计 -->
        <el-tab-pane :label="t('fqc.tab.stats')" name="stats">
          <div class="filters">
            <el-date-picker v-model="sq.range" type="daterange" value-format="YYYY-MM-DD" :start-placeholder="t('fqc.range')"
                            :end-placeholder="t('fqc.range')" style="width: 260px" data-test="fq-stats-range" @change="loadStats" />
            <el-button type="primary" icon="Search" @click="loadStats">{{ t('common.search') }}</el-button>
            <span class="muted small">{{ t('fqc.statsHint') }}</span>
          </div>
          <el-table :data="statRows" border size="small" data-test="fq-stats" :row-class-name="totalClass">
            <el-table-column :label="t('fqc.dept')" min-width="120">
              <template #default="{ row }">{{ row ? (row.isTotal ? t('fqc.total') : ln({ name: row.deptName ?? '', nameEn: row.deptNameEn ?? undefined })) : '' }}</template>
            </el-table-column>
            <el-table-column prop="discharged" :label="t('fqc.discharged')" align="right" min-width="90" />
            <el-table-column prop="reviewed" :label="t('fqc.reviewed')" align="right" min-width="90" />
            <el-table-column :label="t('fqc.avgFirst')" align="right" min-width="90">
              <template #default="{ row }">{{ row?.avgFirst ?? '' }}</template>
            </el-table-column>
            <el-table-column prop="firstA" :label="t('fqc.firstA')" align="right" min-width="90" />
            <el-table-column prop="firstB" :label="t('fqc.firstB')" align="right" min-width="90" />
            <el-table-column prop="firstC" :label="t('fqc.firstC')" align="right" min-width="90" />
            <el-table-column :label="t('fqc.aRate')" align="right" min-width="150">
              <template #default="{ row }">{{ row ? pct(row.firstA, row.reviewed) : '' }}</template>
            </el-table-column>
            <el-table-column prop="passed" :label="t('fqc.passed')" align="right" min-width="90" />
            <el-table-column :label="t('fqc.avgFinal')" align="right" min-width="90">
              <template #default="{ row }">{{ row?.avgFinal ?? '' }}</template>
            </el-table-column>
            <el-table-column prop="finalA" :label="t('fqc.finalA')" align="right" min-width="90" />
            <el-table-column prop="returned" :label="t('fqc.returned')" align="right" min-width="90" />
            <el-table-column prop="archived" :label="t('fqc.archived')" align="right" min-width="90" />
            <el-table-column :label="t('fqc.onTime')" align="right" min-width="140">
              <template #default="{ row }">{{ row ? `${row.archivedOnTime}${row.archived ? ` (${pct(row.archivedOnTime, row.archived)})` : ''}` : '' }}</template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <el-dialog v-model="dlg.visible" :title="dlg.id ? t('fqc.editItem') : t('fqc.addItem')" width="560px" data-test="fq-item-dlg">
      <el-form label-width="110px">
        <el-form-item :label="t('fqc.code')"><el-input v-model="dlg.form.code" :disabled="!!dlg.id" maxlength="20" data-test="fqi-code" /></el-form-item>
        <el-form-item :label="t('fqc.category')">
          <el-select v-model="dlg.form.category" :disabled="!!editing?.builtin" style="width: 100%">
            <el-option v-for="c in CATS" :key="c" :value="c" :label="t(`fqc.cat.${c}`)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('fqc.itemContent')"><el-input v-model="dlg.form.content" type="textarea" :rows="2" maxlength="200" data-test="fqi-content" /></el-form-item>
        <el-form-item :label="t('fqc.contentEn')"><el-input v-model="dlg.form.contentEn" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item :label="t('fqc.veto')">
          <el-switch v-model="dlg.form.veto" data-test="fqi-veto" /> <span class="muted small hint">{{ t('fqc.vetoHint') }}</span>
        </el-form-item>
        <el-form-item :label="t('fqc.points')"><el-input-number v-model="dlg.form.points" :min="0" :max="100" :step="0.5" :precision="1" data-test="fqi-points" /></el-form-item>
        <el-form-item :label="t('fqc.maxPoints')"><el-input-number v-model="dlg.form.maxPoints" :min="0" :max="100" :step="0.5" :precision="1" :value-on-clear="null" /></el-form-item>
        <el-form-item :label="t('fqc.docType')">
          <el-select v-model="dlg.form.docType" clearable style="width: 100%">
            <el-option v-for="d in IPD_TYPES" :key="d" :value="d" :label="t(`emr.docType.${d}`)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('fqc.sortNo')"><el-input-number v-model="dlg.form.sortNo" :min="0" :max="9999" /></el-form-item>
        <el-form-item :label="t('fqc.enabled')"><el-switch v-model="dlg.form.enabled" data-test="fqi-enabled" /></el-form-item>
        <el-form-item v-if="editing?.autoKey" :label="t('fqc.autoKey')"><span class="muted">{{ editing.autoKey }}</span></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dlg.visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="dlg.saving" data-test="fqi-save" @click="saveItem">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page-wrap { padding: 12px 16px; }
.filters { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; margin-bottom: 10px; }
.tabs { margin-bottom: 10px; }
.muted { color: var(--el-text-color-secondary); }
.small { font-size: 12px; }
.hint { margin-left: 10px; }
.danger { color: var(--el-color-danger); }
:deep(.total-row) { font-weight: 600; background: var(--el-fill-color-light); }
</style>
