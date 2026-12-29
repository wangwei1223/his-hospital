<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import { useRoute } from 'vue-router'
import { hrApi as api } from '@/api'
import type { HrMember, HrMyItem, HrRosterDept, HrShift, HrShiftForm, HrShiftKind, HrWeek } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'

/**
 * 护士排班（OPS-04）：按科室按周排班。护士长选中班次（"画笔"）后点格子排班，再点一次取消；可复制上周、发布、撤回（记原因）、导出。
 * 同一人同一时段两个班（含跨科室、跨午夜）、同一天休息 / 请假又上班会被拒绝；休息不足、超周工时、人数不足只提醒。
 */
const { t, locale } = useI18n()
const { ln } = useLocaleName()
const { dictLabel } = useFormat()
const dict = useDictStore()
const auth = useAuthStore()
const canShift = computed(() => auth.has('hr:shift:edit'))
const tab = ref<'week' | 'my' | 'shifts'>('week')
const route = useRoute()

const en = computed(() => String(locale.value).startsWith('en'))
const abbr = (s?: HrShift) => (!s ? '?' : en.value && s.abbrEn ? s.abbrEn : s.abbr)
const nm = (name?: string | null, nameEn?: string | null) => (name ? ln({ name, nameEn }) : '')
const dow = (d: string) => t('hr.dow.' + (dayjs(d).day() === 0 ? 7 : dayjs(d).day()))
const md = (d: string) => d.slice(5)
const timeText = (s?: HrShift) => (!s?.kind ? '' : s.kind === 'WORK' ? `${s.startTime}-${s.endTime}` : t('hr.kind.' + s.kind))

// ---------------------------------------------------------------- 周排班
const depts = ref<HrRosterDept[]>([])
const deptId = ref('')
const qDate = String(route.query.date ?? '')
const anchor = ref(/^\d{4}-\d{2}-\d{2}$/.test(qDate) ? qDate : dayjs().format('YYYY-MM-DD'))
const week = ref<HrWeek>()
const loading = ref(false)
const busy = ref(false)
const brush = ref<string>('')        // 班次 id，或 'CLEAR'
const dept = computed(() => depts.value.find((d) => d.id === deptId.value))
const editable = computed(() => !!week.value?.editable && week.value.status !== 'PUBLISHED')
const shiftMap = computed(() => new Map((week.value?.shifts ?? []).map((s) => [s.id, s])))
const activeShifts = computed(() => (week.value?.shifts ?? []).filter((s) => s.status === 1))
const workShifts = computed(() => activeShifts.value.filter((s) => s.kind === 'WORK'))
const isToday = (d: string) => d === dayjs().format('YYYY-MM-DD')

async function load() {
  if (!deptId.value) return
  loading.value = true
  try { week.value = await api.week(deptId.value, anchor.value) } finally { loading.value = false }
}
function move(n: number) { anchor.value = dayjs(week.value?.weekStart ?? anchor.value).add(n, 'week').format('YYYY-MM-DD'); load() }
function thisWeek() { anchor.value = dayjs().format('YYYY-MM-DD'); load() }
watch(deptId, () => { brush.value = ''; load() })

function cellShifts(m: HrMember, d: string) { return (m.cells[d] ?? []).map((id) => shiftMap.value.get(id)).filter(Boolean) as HrShift[] }
function elsewhere(m: HrMember, d: string) { return m.elsewhere.filter((e) => e.date === d) }
function cellWarn(m: HrMember, d: string) { return m.warns.find((w) => w.code === 'REST_SHORT' && w.date === d) }
function warnText(w: { code: string; date: string | null; arg: string }) {
  return w.code === 'REST_SHORT' ? t('hr.warnRest', { d: w.date ? md(w.date) : '', h: w.arg }) : t('hr.warnHours', { h: w.arg, max: week.value?.maxWeekHours })
}
function count(shiftId: string, d: string) {
  return (week.value?.members ?? []).filter((m) => (m.cells[d] ?? []).includes(shiftId)).length
}
function short(shiftId: string, d: string) { return week.value?.shortages.some((s) => s.shiftId === shiftId && s.date === d) }

async function clickCell(m: HrMember, d: string) {
  if (!editable.value || busy.value) return
  if (!brush.value) return ElMessage.info(t('hr.pickBrush'))
  const cur = m.cells[d] ?? []
  let next: string[]
  if (brush.value === 'CLEAR') next = []
  else if (cur.includes(brush.value)) next = cur.filter((x) => x !== brush.value)
  else {
    const b = shiftMap.value.get(brush.value)!
    const curWork = cur.every((id) => shiftMap.value.get(id)?.kind === 'WORK')
    next = b.kind !== 'WORK' || !curWork ? [b.id] : [...cur, b.id]
  }
  if (next.length === cur.length && next.every((x, i) => x === cur[i])) return
  busy.value = true
  try { week.value = await api.setCell(deptId.value, week.value!.weekStart, m.staffId, d, next) } finally { busy.value = false }
}
async function copy() {
  await ElMessageBox.confirm(t('hr.copyConfirm'), t('common.confirmTitle'), { type: 'info' })
  busy.value = true
  try {
    const r = await api.copy(deptId.value, week.value!.weekStart)
    week.value = r.week
    ElMessage.success(t('hr.copyDone', { n: r.copied, s: r.skipped }))
  } finally { busy.value = false }
}
async function publish() {
  const w = week.value!
  const msg = w.warnCount ? t('hr.publishWarnConfirm', { n: w.warnCount }) : t('hr.publishConfirm')
  await ElMessageBox.confirm(msg, t('common.confirmTitle'), { type: w.warnCount ? 'warning' : 'info' })
  busy.value = true
  try { week.value = await api.publish(deptId.value, w.weekStart); ElMessage.success(t('hr.publishDone')) } finally { busy.value = false }
}
async function unpublish() {
  const { value } = await ElMessageBox.prompt(t('hr.unpublishPrompt'), t('hr.unpublish'), {
    type: 'warning', inputValidator: (x: string) => (!!x?.trim() && x.trim().length <= 200) || t('common.required', { field: t('common.reason') }),
  })
  busy.value = true
  try { week.value = await api.unpublish(deptId.value, week.value!.weekStart, value.trim()); ElMessage.success(t('hr.unpublishDone')) } finally { busy.value = false }
}
const exporting = ref(false)
async function exportXlsx() {
  exporting.value = true
  try { await api.weekExport(deptId.value, week.value!.weekStart) } finally { exporting.value = false }
}
const statusType = (s?: string) => (s === 'PUBLISHED' ? 'success' : s === 'DRAFT' ? 'warning' : 'info')

// ---------------------------------------------------------------- 我的排班
const monday = dayjs().subtract((dayjs().day() + 6) % 7, 'day')
const myRange = ref<[string, string]>([monday.format('YYYY-MM-DD'), monday.add(27, 'day').format('YYYY-MM-DD')])
const my = ref<HrMyItem[]>([])
const myLoading = ref(false)
async function loadMy() {
  if (!myRange.value?.[0]) return
  myLoading.value = true
  try { my.value = await api.my(myRange.value[0], myRange.value[1]) } finally { myLoading.value = false }
}
const myHours = computed(() => my.value.reduce((x, i) => x + (i.shift.kind === 'WORK' ? Number(i.shift.hours) : 0), 0))

// ---------------------------------------------------------------- 班次设置
const shifts = ref<HrShift[]>([])
const KINDS: HrShiftKind[] = ['WORK', 'REST', 'LEAVE']
async function loadShifts() { shifts.value = await api.shifts() }
const shiftDlg = ref(false)
const shiftId = ref<string>()
const sf = reactive<HrShiftForm>({ code: '', abbr: '', abbrEn: null, name: '', nameEn: null, kind: 'WORK', startTime: '08:00', endTime: '16:00', hours: 8,
  color: '#409EFF', minStaff: 0, sortNo: 0, status: 1 })
function openShift(s?: HrShift) {
  shiftId.value = s?.id
  Object.assign(sf, s ? { ...s, hours: Number(s.hours) } : { code: '', abbr: '', abbrEn: null, name: '', nameEn: null, kind: 'WORK', startTime: '08:00',
    endTime: '16:00', hours: 8, color: '#409EFF', minStaff: 0, sortNo: (shifts.value.at(-1)?.sortNo ?? 0) + 1, status: 1 })
  shiftDlg.value = true
}
const saving = ref(false)
async function saveShift() {
  if (!/^[A-Za-z0-9]{1,8}$/.test(sf.code)) return ElMessage.warning(t('hr.shiftCodeHint'))
  if (!sf.abbr.trim() || !sf.name.trim()) return ElMessage.warning(t('common.required', { field: `${t('hr.abbr')} / ${t('common.name')}` }))
  saving.value = true
  try {
    const f = { ...sf, startTime: sf.kind === 'WORK' ? sf.startTime : null, endTime: sf.kind === 'WORK' ? sf.endTime : null }
    if (shiftId.value) await api.shiftUpdate(shiftId.value, f)
    else await api.shiftAdd(f)
    ElMessage.success(t('common.saved'))
    shiftDlg.value = false
    await loadShifts()
    if (week.value) load()
  } finally { saving.value = false }
}

watch(tab, (v) => { if (v === 'my') loadMy(); if (v === 'shifts') loadShifts() })

onMounted(async () => {
  await dict.load(['TITLE', 'HR_NURSE_LEVEL'])
  depts.value = await api.rosterDepts()
  const own = depts.value.find((d) => d.id === route.query.dept) ?? depts.value.find((d) => d.editable) ?? depts.value[0]
  if (own) deptId.value = own.id
  else tab.value = 'my'
})
</script>

<template>
  <div class="page">
    <div class="card">
      <el-tabs v-model="tab">
        <el-tab-pane :label="t('hr.tabWeek')" name="week" :disabled="!depts.length">
          <div class="bar">
            <el-select v-model="deptId" filterable style="width: 170px" data-test="roster-dept">
              <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="ln(d)" />
            </el-select>
            <el-button-group>
              <el-button data-test="roster-prev" @click="move(-1)">{{ t('hr.prevWeek') }}</el-button>
              <el-button data-test="roster-this" @click="thisWeek">{{ t('hr.thisWeek') }}</el-button>
              <el-button data-test="roster-next" @click="move(1)">{{ t('hr.nextWeek') }}</el-button>
            </el-button-group>
            <span v-if="week" class="range" data-test="roster-range">{{ week.weekStart }} ~ {{ week.days[6] }}</span>
            <el-tag v-if="week" :type="statusType(week.status)" data-test="roster-status">{{ t('hr.weekStatus.' + week.status) }}</el-tag>
            <span v-if="week?.status === 'PUBLISHED'" class="hint">{{ t('hr.publishedBy', { n: week.publishedName, at: (week.publishedAt ?? '').replace('T', ' ').slice(0, 16) }) }}</span>
            <span v-else-if="week?.remark" class="hint">{{ t('hr.unpublishReason', { r: week.remark }) }}</span>
            <span class="grow" />
            <template v-if="week?.editable">
              <el-button v-if="week.status !== 'PUBLISHED'" :disabled="busy" data-test="roster-copy" @click="copy">{{ t('hr.copyLast') }}</el-button>
              <el-button v-if="week.status !== 'PUBLISHED'" type="primary" :disabled="busy" data-test="roster-publish" @click="publish">{{ t('hr.publish') }}</el-button>
              <el-button v-else type="warning" plain :disabled="busy" data-test="roster-unpublish" @click="unpublish">{{ t('hr.unpublish') }}</el-button>
            </template>
            <el-button v-if="week?.visible" :loading="exporting" data-test="roster-export" @click="exportXlsx">{{ t('hr.export') }}</el-button>
          </div>

          <div v-if="editable" class="palette" data-test="roster-palette">
            <span class="hint">{{ t('hr.brush') }}</span>
            <span v-for="s in activeShifts" :key="s.id" class="chip pick" :class="{ on: brush === s.id }" :style="{ '--c': s.color || '#909399' }"
                  :title="`${nm(s.name, s.nameEn)} ${timeText(s)}`" :data-test="`brush-${s.code}`" @click="brush = brush === s.id ? '' : s.id">
              {{ abbr(s) }} <small>{{ nm(s.name, s.nameEn) }}</small>
            </span>
            <span class="chip pick clear" :class="{ on: brush === 'CLEAR' }" data-test="brush-clear" @click="brush = brush === 'CLEAR' ? '' : 'CLEAR'">{{ t('hr.clearCell') }}</span>
            <span class="hint">{{ t('hr.brushHint') }}</span>
          </div>

          <el-alert v-if="week && !week.visible" type="info" :closable="false" show-icon :title="t('hr.notPublishedYet')" data-test="roster-hidden" />
          <template v-else-if="week">
            <el-alert v-if="week.shortages.length" type="warning" :closable="false" class="mb" data-test="roster-shortage"
                      :title="t('hr.shortageTitle', { n: week.shortages.length })" />
            <div v-loading="loading || busy" class="grid-wrap">
              <table class="grid" data-test="roster-grid">
                <thead>
                  <tr>
                    <th class="name">{{ t('hr.f.name') }}</th>
                    <th v-for="d in week.days" :key="d" :class="{ today: isToday(d), weekend: [0, 6].includes(dayjs(d).day()) }">{{ md(d) }}<br><small>{{ dow(d) }}</small></th>
                    <th class="hours">{{ t('hr.f.hours') }}</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="m in week.members" :key="m.staffId" :data-test="`row-${m.code}`">
                    <td class="name">
                      <div>{{ nm(m.name, m.nameEn) }} <el-tag v-if="!m.home" size="small" type="info">{{ t('hr.support') }}</el-tag></div>
                      <small class="hint">{{ dictLabel('HR_NURSE_LEVEL', m.nurseLevel) }} {{ dictLabel('TITLE', m.titleCode) }}</small>
                    </td>
                    <td v-for="d in week.days" :key="d" class="cell" :class="{ edit: editable, today: isToday(d), warn: !!cellWarn(m, d) }"
                        :data-test="`cell-${m.code}-${d}`" :title="cellWarn(m, d) ? warnText(cellWarn(m, d)!) : ''" @click="clickCell(m, d)">
                      <span v-for="s in cellShifts(m, d)" :key="s.id" class="chip" :style="{ '--c': s.color || '#909399' }">{{ abbr(s) }}</span>
                      <span v-for="e in elsewhere(m, d)" :key="e.deptId + e.shiftId" class="chip other" :title="nm(e.deptName, e.deptNameEn)">
                        {{ abbr(shiftMap.get(e.shiftId)) }}@{{ nm(e.deptName, e.deptNameEn) }}</span>
                    </td>
                    <td class="hours" :class="{ over: m.warns.some((w) => w.code === 'OVER_HOURS') }">
                      {{ Number(m.hours) }}
                      <el-tooltip v-if="m.warns.length" placement="left">
                        <template #content><div v-for="(w, i) in m.warns" :key="i">{{ warnText(w) }}</div></template>
                        <el-icon class="warn-icon"><Warning /></el-icon>
                      </el-tooltip>
                    </td>
                  </tr>
                  <tr v-if="!week.members.length"><td :colspan="9" class="empty">{{ t('hr.noNurses') }}</td></tr>
                </tbody>
                <tfoot>
                  <tr v-for="s in workShifts" :key="s.id">
                    <td class="name"><span class="chip" :style="{ '--c': s.color || '#909399' }">{{ abbr(s) }}</span> {{ t('hr.countRow', { n: s.minStaff }) }}</td>
                    <td v-for="d in week.days" :key="d" :class="{ short: short(s.id, d) }" :data-test="`count-${s.code}-${d}`">{{ count(s.id, d) }}</td>
                    <td />
                  </tr>
                </tfoot>
              </table>
            </div>
            <p class="hint">{{ t('hr.ruleHint', { h: week.maxWeekHours, r: week.minRestHours }) }}</p>
          </template>
        </el-tab-pane>

        <el-tab-pane :label="t('hr.tabMy')" name="my">
          <div class="bar">
            <el-date-picker v-model="myRange" type="daterange" value-format="YYYY-MM-DD" :clearable="false" @change="loadMy" />
            <el-button @click="loadMy">{{ t('common.search') }}</el-button>
            <span class="hint">{{ t('hr.myHint', { n: my.filter((i) => i.shift.kind === 'WORK').length, h: myHours }) }}</span>
          </div>
          <el-table v-loading="myLoading" :data="my" size="small" border data-test="roster-my">
            <el-table-column :label="t('hr.date')" width="140"><template #default="{ row }">{{ row ? `${row.date} ${dow(row.date)}` : '' }}</template></el-table-column>
            <el-table-column :label="t('hr.shift')" width="160">
              <template #default="{ row }"><template v-if="row"><span class="chip" :style="{ '--c': row.shift.color || '#909399' }">{{ abbr(row.shift) }}</span> {{ nm(row.shift.name, row.shift.nameEn) }}</template></template>
            </el-table-column>
            <el-table-column :label="t('hr.time')" width="140"><template #default="{ row }">{{ timeText(row?.shift) }}</template></el-table-column>
            <el-table-column :label="t('hr.f.dept')"><template #default="{ row }">{{ row ? nm(row.deptName, row.deptNameEn) : '' }}</template></el-table-column>
          </el-table>
          <p class="hint">{{ t('hr.myNote') }}</p>
        </el-tab-pane>

        <el-tab-pane v-if="canShift" :label="t('hr.tabShifts')" name="shifts">
          <div class="bar"><el-button type="primary" data-test="shift-add" @click="openShift()">{{ t('hr.shiftAdd') }}</el-button></div>
          <el-table :data="shifts" size="small" border data-test="shift-table">
            <el-table-column prop="code" :label="t('common.code')" width="70" />
            <el-table-column :label="t('hr.abbr')" width="80"><template #default="{ row }"><span v-if="row" class="chip" :style="{ '--c': row.color || '#909399' }">{{ abbr(row) }}</span></template></el-table-column>
            <el-table-column :label="t('common.name')" min-width="120"><template #default="{ row }">{{ row ? nm(row.name, row.nameEn) : '' }}</template></el-table-column>
            <el-table-column :label="t('hr.kindLabel')" width="80"><template #default="{ row }">{{ row?.kind ? t('hr.kind.' + row.kind) : '' }}</template></el-table-column>
            <el-table-column :label="t('hr.time')" width="120"><template #default="{ row }">{{ row?.kind === 'WORK' ? `${row.startTime}-${row.endTime}` : '' }}</template></el-table-column>
            <el-table-column :label="t('hr.hoursLabel')" width="70"><template #default="{ row }">{{ row ? Number(row.hours) : '' }}</template></el-table-column>
            <el-table-column prop="minStaff" :label="t('hr.minStaff')" width="90" />
            <el-table-column prop="sortNo" :label="t('common.sort')" width="60" />
            <el-table-column :label="t('common.status')" width="70"><template #default="{ row }">{{ row ? (row.status === 1 ? t('common.enabled') : t('common.disabled')) : '' }}</template></el-table-column>
            <el-table-column :label="t('common.actions')" width="80"><template #default="{ row }"><el-button v-if="row" link type="primary" size="small" @click="openShift(row)">{{ t('common.edit') }}</el-button></template></el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>

    <el-dialog v-model="shiftDlg" :title="shiftId ? t('hr.shiftEdit') : t('hr.shiftAdd')" width="520px" data-test="shift-dlg">
      <el-form label-width="110px" size="small">
        <el-form-item :label="t('common.code')" required><el-input v-model="sf.code" maxlength="8" :placeholder="t('hr.shiftCodeHint')" data-test="shift-code" /></el-form-item>
        <el-form-item :label="t('hr.abbr')" required>
          <el-input v-model="sf.abbr" maxlength="4" style="width: 90px" data-test="shift-abbr" />
          <span class="hint ml">{{ t('hr.abbrEn') }}</span><el-input v-model="sf.abbrEn" maxlength="4" style="width: 90px" class="ml" />
        </el-form-item>
        <el-form-item :label="t('common.name')" required><el-input v-model="sf.name" maxlength="30" data-test="shift-name" /></el-form-item>
        <el-form-item :label="t('common.nameEn')"><el-input v-model="sf.nameEn" maxlength="60" /></el-form-item>
        <el-form-item :label="t('hr.kindLabel')">
          <el-radio-group v-model="sf.kind"><el-radio v-for="k in KINDS" :key="k" :value="k">{{ t('hr.kind.' + k) }}</el-radio></el-radio-group>
        </el-form-item>
        <template v-if="sf.kind === 'WORK'">
          <el-form-item :label="t('hr.time')">
            <el-time-select v-model="sf.startTime" start="00:00" step="00:30" end="23:30" style="width: 110px" />
            <span class="ml">~</span>
            <el-time-select v-model="sf.endTime" start="00:00" step="00:30" end="23:30" style="width: 110px" class="ml" />
            <span class="hint ml">{{ t('hr.crossMidnight') }}</span>
          </el-form-item>
          <el-form-item :label="t('hr.hoursLabel')"><el-input-number v-model="sf.hours" :min="0.5" :max="24" :step="0.5" :precision="2" /></el-form-item>
          <el-form-item :label="t('hr.minStaff')"><el-input-number v-model="sf.minStaff" :min="0" :max="50" /></el-form-item>
        </template>
        <el-form-item :label="t('hr.color')"><el-color-picker v-model="sf.color" /></el-form-item>
        <el-form-item :label="t('common.sort')"><el-input-number v-model="sf.sortNo" :min="0" :max="999" /></el-form-item>
        <el-form-item :label="t('common.status')"><el-switch v-model="sf.status" :active-value="1" :inactive-value="0" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="shiftDlg = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="saving" data-test="shift-save" @click="saveShift">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.bar { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; margin-bottom: 10px; }
.grow { flex: 1; }
.range { font-weight: 600; }
.hint { color: #909399; font-size: 12px; }
.ml { margin-left: 6px; }
.mb { margin-bottom: 8px; }
.palette { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 10px; padding: 6px 8px; background: #f7f9fc; border-radius: 4px; }
.chip { display: inline-block; padding: 1px 6px; margin: 1px 2px; border-radius: 4px; font-size: 12px; line-height: 18px; color: #fff; background: var(--c); }
.chip.other { background: #f0f2f5; color: #606266; border: 1px dashed #c0c4cc; }
.chip.pick { cursor: pointer; padding: 3px 10px; border: 2px solid transparent; }
.chip.pick small { opacity: 0.85; margin-left: 2px; }
.chip.pick.on { border-color: #303133; box-shadow: 0 0 0 2px #fff inset; }
.chip.clear { background: #fff; color: #606266; border: 1px solid #dcdfe6; }
.chip.clear.on { border: 2px solid #303133; }
.grid-wrap { overflow-x: auto; }
.grid { border-collapse: collapse; width: 100%; min-width: 860px; font-size: 13px; }
.grid th, .grid td { border: 1px solid #ebeef5; padding: 4px 6px; text-align: center; }
.grid th { background: #f5f7fa; font-weight: 600; }
.grid th.weekend { color: #c45656; }
.grid .today { background: #ecf5ff; }
.grid td.name, .grid th.name { text-align: left; width: 130px; white-space: nowrap; }
.grid td.cell { height: 40px; min-width: 90px; }
.grid td.cell.edit { cursor: pointer; }
.grid td.cell.edit:hover { background: #f0f9eb; }
.grid td.cell.warn { box-shadow: inset 0 0 0 2px #e6a23c; }
.grid td.hours, .grid th.hours { width: 80px; }
.grid td.over { color: #f56c6c; font-weight: 600; }
.grid td.short { background: #fdf6ec; color: #e6a23c; font-weight: 600; }
.grid tfoot td { background: #fafafa; font-size: 12px; }
.grid .empty { color: #909399; padding: 20px; }
.warn-icon { color: #e6a23c; vertical-align: middle; margin-left: 2px; }
</style>
