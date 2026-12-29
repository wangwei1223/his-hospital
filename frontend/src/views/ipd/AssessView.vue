<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { assessApi, ipdApi } from '@/api'
import type { Admission, AssessRuleForm, AssessScaleCode, AssessWardRow, Dept, ScaleState } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import AssessDialog from './AssessDialog.vue'
import AssessPanel from './AssessPanel.vue'
import { ALL_SCALES, RISK_SCALES, riskTag, STATE_TAG, useAssess } from './useAssess'

/**
 * 护理评估一览：病区在科患者 × 五个量表（最近结果、下次评估、超时），点格子直接评估，"详情"查看评估记录；
 * 可只看待评估 / 超时或高风险患者。有 ipd:assess:rule 权限时可维护复评规则。
 */
const { t } = useI18n()
const route = useRoute()
const { dictLabel, age } = useFormat()
const { ln } = useLocaleName()
const dict = useDictStore()
const auth = useAuthStore()
const as = useAssess()

const KEY = 'his.ipd.ward'
const tab = ref<'ward' | 'rules'>('ward')
const wards = ref<Dept[]>([])
const wardId = ref('')
const rows = ref<AssessWardRow[]>([])
const loading = ref(false)
const filter = ref<'ALL' | 'TODO' | 'HIGH'>('ALL')
const keyword = ref('')
const dlg = ref<InstanceType<typeof AssessDialog>>()
const drawer = ref<{ show: boolean; admission?: Admission }>({ show: false })

async function load() {
  if (!wardId.value) return
  loading.value = true
  try { rows.value = await assessApi.ward(wardId.value) } finally { loading.value = false }
}
watch(wardId, (v) => { localStorage.setItem(KEY, v); load() })

const st = (r: AssessWardRow) => Object.fromEntries(r.scales.map((s) => [s.scaleCode, s])) as Record<AssessScaleCode, ScaleState>
const high = (r: AssessWardRow) => r.scales.some((s) => (s.risk ?? 0) >= 3)
const shown = computed(() => rows.value.filter((r) =>
  (filter.value === 'ALL' || (filter.value === 'TODO' ? r.overdue + r.due > 0 : high(r)))
  && (!keyword.value || r.admission.patientName.includes(keyword.value) || r.admission.bedNo === keyword.value)))
const totals = computed(() => ({ o: rows.value.reduce((s, r) => s + r.overdue, 0), d: rows.value.reduce((s, r) => s + r.due, 0) }))

function cell(r: AssessWardRow, c: AssessScaleCode) {
  const s = st(r)
  if (c === 'ADMISSION') {
    if (s.ADMISSION?.lastId) return openDetail(r.admission)
    const pending = RISK_SCALES.filter((x) => !s[x]?.lastId || s[x]?.reason === 'TRANSFER_IN')
    dlg.value?.open({ mode: 'initial', admission: r.admission, pending })
  } else dlg.value?.open({ mode: 'scale', admission: r.admission, code: c })
}
function openDetail(a: Admission) { drawer.value = { show: true, admission: a } }

// ---------------------------------------------------------------- 规则
const canRule = computed(() => auth.has('ipd:assess:rule'))
const rules = ref<(AssessRuleForm & { risk: number; range: string; name: string; scaleName: string; first: boolean })[]>([])
const savingRules = ref(false)
function fillRules() {
  rules.value = as.scales.value.filter((s) => s.code !== 'ADMISSION').flatMap((s) => s.levels.map((l, i) => ({
    scaleCode: s.code, levelCode: l.code, reassessHours: l.reassessHours, measureRequired: l.measureRequired, risk: l.risk,
    range: l.min === l.max ? String(l.min) : `${l.min}–${l.max}`, name: ln(l), scaleName: as.fullName(s.code), first: i === 0 })))
}
async function saveRules() {
  savingRules.value = true
  try {
    as.setScales(await assessApi.saveRules(rules.value.map((r) => ({ scaleCode: r.scaleCode, levelCode: r.levelCode,
      reassessHours: r.reassessHours ?? null, measureRequired: r.measureRequired }))))
    fillRules()
    ElMessage.success(t('nas.rules.saved'))
  } finally { savingRules.value = false }
}
const span = ({ row, columnIndex }: { row: (typeof rules.value)[number]; columnIndex: number }) => {
  if (columnIndex !== 0) return [1, 1]
  return row.first ? [rules.value.filter((r) => r.scaleCode === row.scaleCode).length, 1] : [0, 0]
}
watch(tab, (v) => { if (v === 'rules') as.loadScales(true).then(fillRules) })

onMounted(async () => {
  dict.load(['GENDER'])
  await as.loadScales()
  const all = await ipdApi.wards()
  const scope = auth.me?.scopeDeptIds ?? []
  wards.value = scope.length ? all.filter((w) => scope.includes(w.id!)) : all
  const saved = localStorage.getItem(KEY)
  wardId.value = wards.value.find((w) => w.id === saved)?.id ?? wards.value[0]?.id ?? ''
  await openFromRoute()
})

/** 从页头提醒进入（?admissionId=）：打开该患者详情；已在本页时同样响应。 */
async function openFromRoute() {
  const aid = route.query.admissionId as string | undefined
  if (!aid) return
  await load()
  tab.value = 'ward'
  const r = rows.value.find((x) => x.admission.id === aid)
  if (r) openDetail(r.admission)
}
watch(() => route.query.t, () => { if (wardId.value) openFromRoute() })
</script>

<template>
  <div class="page card">
    <el-tabs v-model="tab">
      <el-tab-pane name="ward" :label="t('nas.ward.tab')">
        <div class="toolbar">
          <el-select v-model="wardId" size="small" class="ward" data-test="ward-select">
            <el-option v-for="w in wards" :key="w.id" :value="w.id!" :label="ln(w)" />
          </el-select>
          <el-radio-group v-model="filter" size="small" data-test="as-ward-filter">
            <el-radio-button value="ALL">{{ t('nas.ward.all') }}</el-radio-button>
            <el-radio-button value="TODO" data-test="as-ward-todo">{{ t('nas.ward.todo') }}</el-radio-button>
            <el-radio-button value="HIGH" data-test="as-ward-high">{{ t('nas.ward.high') }}</el-radio-button>
          </el-radio-group>
          <el-input v-model="keyword" size="small" :placeholder="t('nur.searchPh')" clearable class="kw" />
          <span class="sum" data-test="as-ward-sum">{{ t('nas.ward.summary', totals) }}</span>
          <span class="grow" />
          <el-button size="small" icon="Refresh" @click="load">{{ t('common.refresh') }}</el-button>
        </div>
        <el-table v-loading="loading" :data="shown" size="small" data-test="as-ward">
          <el-table-column :label="t('ipd.bedNo')" width="64">
            <template #default="{ row }"><b class="bno">{{ row?.admission.bedNo }}</b></template>
          </el-table-column>
          <el-table-column :label="t('nas.ward.patient')" min-width="150">
            <template #default="{ row }">
              <template v-if="row?.admission">
                <div><b>{{ row.admission.patientName }}</b> <span class="muted">{{ dictLabel('GENDER', row.admission.genderCode) }} {{ age(row.admission.age) }}</span></div>
                <div class="muted">{{ row.admission.admissionNo }}
                  <span v-if="row.admission.nursingLevelName"> · {{ ln({ name: row.admission.nursingLevelName, nameEn: row.admission.nursingLevelNameEn ?? undefined }) }}</span></div>
              </template>
            </template>
          </el-table-column>
          <el-table-column v-for="c in ALL_SCALES" :key="c" :label="as.scaleName(c)" min-width="128">
            <template #default="{ row }">
              <div v-if="row?.admission" class="cell" :class="st(row)[c]?.state?.toLowerCase()" :data-test="`as-cell-${row.admission.admissionNo}-${c}`" @click="cell(row, c)">
                <div class="l1">
                  <template v-if="st(row)[c]?.lastId">
                    <el-tag v-if="c === 'ADMISSION'" type="success" size="small">{{ t('nas.filled') }}</el-tag>
                    <template v-else><b>{{ as.score(st(row)[c].score) }}</b>
                      <el-tag :type="riskTag(st(row)[c].risk)" size="small" effect="dark">{{ as.levelName(c, st(row)[c].levelCode) }}</el-tag></template>
                  </template>
                  <span v-else class="muted">{{ t('nas.notAssessed') }}</span>
                </div>
                <div v-if="st(row)[c]?.dueAt" class="l2">
                  <el-tag :type="STATE_TAG[st(row)[c].state]" size="small" :effect="st(row)[c].state === 'OVERDUE' ? 'dark' : 'light'">{{ t(`nas.state.${st(row)[c].state}`) }}</el-tag>
                  <span class="muted">{{ as.time(st(row)[c].dueAt) }}</span>
                </div>
              </div>
            </template>
          </el-table-column>
          <el-table-column width="70" align="right" fixed="right">
            <template #default="{ row }">
              <el-button v-if="row?.admission" link type="primary" size="small" :data-test="`as-detail-${row.admission.admissionNo}`" @click="openDetail(row.admission)">{{ t('nas.ward.detail') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <p class="muted note">{{ t('nas.ward.note') }}</p>
      </el-tab-pane>

      <el-tab-pane v-if="canRule" name="rules" :label="t('nas.rules.tab')">
        <el-alert :title="t('nas.rules.hint')" type="info" :closable="false" show-icon class="hint" />
        <el-table :data="rules" size="small" :span-method="span" border data-test="as-rules" class="rules">
          <el-table-column :label="t('nas.scaleCol')" prop="scaleName" min-width="220" />
          <el-table-column :label="t('nas.level')" width="180">
            <template #default="{ row }"><el-tag v-if="row?.scaleCode" :type="riskTag(row.risk)" size="small" effect="dark">{{ row.name }}</el-tag></template>
          </el-table-column>
          <el-table-column :label="t('nas.rules.range')" prop="range" width="110" />
          <el-table-column :label="t('nas.rules.hours')" width="170">
            <template #default="{ row }">
              <el-input-number v-if="row?.scaleCode" v-model="row.reassessHours" :min="1" :max="720" :controls="false" size="small" :value-on-clear="null"
                               :placeholder="t('nas.rules.none')" :data-test="`rule-h-${row.scaleCode}-${row.levelCode}`" />
            </template>
          </el-table-column>
          <el-table-column :label="t('nas.rules.measure')" width="180" align="center">
            <template #default="{ row }"><el-switch v-if="row?.scaleCode" v-model="row.measureRequired" :data-test="`rule-m-${row.scaleCode}-${row.levelCode}`" /></template>
          </el-table-column>
        </el-table>
        <div class="rule-actions"><el-button type="primary" size="small" :loading="savingRules" data-test="rule-save" @click="saveRules">{{ t('common.save') }}</el-button></div>
      </el-tab-pane>
    </el-tabs>

    <AssessDialog ref="dlg" @saved="load" />
    <el-drawer v-model="drawer.show" size="72%" :title="drawer.admission ? `${drawer.admission.bedNo ?? ''} ${drawer.admission.patientName} · ${t('nas.title')}` : ''"
               destroy-on-close data-test="as-drawer">
      <AssessPanel v-if="drawer.admission" :admission="drawer.admission" editable @changed="load" />
    </el-drawer>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; }
.ward { width: 160px; }
.kw { width: 160px; }
.sum { color: var(--el-text-color-secondary); font-size: 13px; }
.grow { flex: 1; }
.bno { color: var(--el-color-primary); font-size: 15px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.cell { cursor: pointer; padding: 3px 6px; border-radius: 4px; min-height: 40px; display: flex; flex-direction: column; justify-content: center; gap: 3px; }
.cell:hover { background: var(--el-fill-color-light); }
.cell.overdue { background: var(--el-color-danger-light-9); }
.cell.due { background: var(--el-color-warning-light-9); }
.l1, .l2 { display: flex; align-items: center; gap: 5px; white-space: nowrap; }
.note { margin-top: 8px; }
.hint { margin-bottom: 10px; }
.rules { max-width: 960px; }
.rule-actions { margin-top: 10px; }
</style>
