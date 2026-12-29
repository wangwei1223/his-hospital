<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import type { Admission, Vital } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'

/**
 * 体温单（一周 7 天，每天 6 个时间点 2/6/10/14/18/22 时）：
 * 体温蓝色（腋温 ×、口温 ●、肛温 ○、耳温 △）连线，降温后复测红圈并以红虚线相连；脉搏红点连线（心率红圈）；
 * 上方红字标注入院、手术、出院等事件；下方表格为呼吸、血压、出入量、大便、体重等。
 * 纯 SVG 绘制，打印时直接把 SVG 放进 A4 页面。
 */
const props = defineProps<{ admission: Admission; from: string; vitals: Vital[] }>()
const { t } = useI18n()
const { dictLabel, enumLabel, age } = useFormat()
const { ln } = useLocaleName()

// ---------------------------------------------------------------- 尺寸
const LEFT = 96, COL = 18, DAY = COL * 6, W = LEFT + DAY * 7 + 2
const HEAD_ROW = 18, HEAD = HEAD_ROW * 4
const T_MIN = 35, T_MAX = 42, ROW = 8          // 每 0.2 ℃ 一格
const GRID_TOP = HEAD + 40                      // 上方留给事件文字
const GRID_H = ((T_MAX - T_MIN) / 0.2) * ROW
const GRID_BOTTOM = GRID_TOP + GRID_H
const P_MIN = 20, P_MAX = 160                   // 脉搏刻度与体温格对齐：每格 4 次/分
const BOT_ROW = 18
const BOTTOM_ROWS = ['respiration', 'bp', 'intake', 'output', 'urine', 'stool', 'weight', 'pain'] as const
const H = GRID_BOTTOM + BOT_ROW * BOTTOM_ROWS.length + 4

const days = computed(() => Array.from({ length: 7 }, (_, i) => dayjs(props.from).add(i, 'day')))
const startDay = computed(() => dayjs(props.admission.wardInAt ?? props.admission.admittedAt).startOf('day'))
const surgeryDays = computed(() => props.vitals.filter((v) => v.event === 'SURGERY').map((v) => dayjs(v.measureAt).startOf('day')))

/** 测量时间 → 列号（0–41），超出本周返回 -1。 */
function col(at: string) {
  const d = dayjs(at)
  const di = d.startOf('day').diff(dayjs(props.from).startOf('day'), 'day')
  if (di < 0 || di > 6) return -1
  return di * 6 + Math.min(5, Math.floor(d.hour() / 4))
}
const cx = (c: number) => LEFT + c * COL + COL / 2
const ty = (v: number) => GRID_TOP + ((T_MAX - v) / (T_MAX - T_MIN)) * GRID_H
const py = (v: number) => GRID_TOP + ((P_MAX - v) / (P_MAX - P_MIN)) * GRID_H

/** 同一时间点多次测量取最后一次。 */
const byCol = computed(() => {
  const m = new Map<number, Vital>()
  for (const v of [...props.vitals].sort((a, b) => a.measureAt.localeCompare(b.measureAt))) {
    const c = col(v.measureAt)
    if (c >= 0) m.set(c, { ...m.get(c), ...Object.fromEntries(Object.entries(v).filter(([, x]) => x != null)) } as Vital)
  }
  return m
})
const points = (key: 'temperature' | 'pulse', y: (v: number) => number) =>
  [...byCol.value.entries()].filter(([, v]) => v[key] != null).sort((a, b) => a[0] - b[0]).map(([c, v]) => ({ c, x: cx(c), y: y(Number(v[key])), v }))
const temps = computed(() => points('temperature', ty))
const pulses = computed(() => points('pulse', py))
/** 拒测、外出等事件断开连线。 */
const segments = (pts: { c: number; x: number; y: number }[]) => {
  const breaks = new Set([...byCol.value.entries()].filter(([, v]) => v.event === 'OUT' || v.event === 'REFUSED').map(([c]) => c))
  const out: string[] = []
  let cur: string[] = []
  let last = -1
  for (const p of pts) {
    if ([...breaks].some((b) => b > last && b < p.c)) { if (cur.length > 1) out.push(cur.join(' ')); cur = [] }
    cur.push(`${p.x},${p.y}`)
    last = p.c
  }
  if (cur.length > 1) out.push(cur.join(' '))
  return out
}
const events = computed(() => [...byCol.value.entries()].filter(([, v]) => v.event).map(([c, v]) => ({
  x: cx(c), text: enumLabel('vitalEvent', v.event) + (['ADMIT', 'TRANSFER_IN', 'SURGERY', 'DELIVERY', 'DISCHARGE', 'DEATH'].includes(v.event!) ? `—${dayjs(v.measureAt).format('HH:mm')}` : ''),
})))

/** 下方表格每格内容。呼吸按列上下交错。 */
function cell(key: (typeof BOTTOM_ROWS)[number], v: Vital) {
  switch (key) {
    case 'respiration': return v.respiration ?? ''
    case 'bp': return v.bpSys != null ? `${v.bpSys}/${v.bpDia}` : ''
    case 'intake': return v.intakeMl ?? ''
    case 'output': return v.outputMl ?? ''
    case 'urine': return v.urineMl ?? ''
    case 'stool': return v.stool ?? ''
    case 'weight': return v.weight ?? ''
    case 'pain': return v.painScore ?? ''
  }
}
/** 血压、出入量、大便、体重每天一格（取当天最后一次）；呼吸、疼痛每个时间点一格。 */
const daily = (key: (typeof BOTTOM_ROWS)[number]) => !['respiration', 'pain'].includes(key)
function dayValue(key: (typeof BOTTOM_ROWS)[number], di: number) {
  let val: string | number = ''
  for (let c = di * 6; c < di * 6 + 6; c++) { const v = byCol.value.get(c); if (v && cell(key, v) !== '') val = cell(key, v) }
  return val
}

const tempMarker = (site?: string | null) => site ?? 'AXILLA'
const patientLine = computed(() => [
  `${t('patient.name')}：${props.admission.patientName}`, `${t('patient.sex')}：${dictLabel('GENDER', props.admission.genderCode)}`,
  `${t('patient.age')}：${age(props.admission.age)}`, `${t('ipd.ward')}：${ln({ name: props.admission.wardName ?? '', nameEn: props.admission.wardNameEn ?? undefined })}`,
  `${t('ipd.bed')}：${props.admission.bedNo ?? ''}`, `${t('ipd.admissionNo')}：${props.admission.admissionNo}`,
].join('　'))
const tempTicks = Array.from({ length: T_MAX - T_MIN }, (_, i) => T_MAX - i)          // 最下一格不标，免得压到呼吸行
const pulseTicks = Array.from({ length: (P_MAX - P_MIN) / 20 }, (_, i) => P_MAX - i * 20)
const hours = [2, 6, 10, 14, 18, 22]
const svgEl = defineModel<SVGSVGElement | null>('el', { default: null })
</script>

<template>
  <svg :ref="(e) => (svgEl = e as SVGSVGElement | null)" :viewBox="`0 0 ${W} ${H + 36}`" class="vital-chart" xmlns="http://www.w3.org/2000/svg"
    font-family="PingFang SC, Microsoft YaHei, sans-serif" data-test="vital-chart">
    <text :x="2" :y="12" font-size="10">{{ patientLine }}</text>
    <g :transform="'translate(0,18)'">
      <!-- 表头：日期 / 住院天数 / 术后天数 / 时间 -->
      <g font-size="9">
        <template v-for="(lbl, r) in [t('nur.chart.date'), t('nur.chart.dayNo'), t('nur.chart.postOp'), t('nur.chart.hour')]" :key="r">
          <rect :x="0" :y="r * HEAD_ROW" :width="W - 2" :height="HEAD_ROW" fill="none" stroke="#333" stroke-width="0.6" />
          <text :x="LEFT / 2" :y="r * HEAD_ROW + 12.5" text-anchor="middle">{{ lbl }}</text>
        </template>
        <template v-for="(d, i) in days" :key="d.valueOf()">
          <line :x1="LEFT + i * DAY" :y1="0" :x2="LEFT + i * DAY" :y2="H" stroke="#333" stroke-width="0.9" />
          <text :x="LEFT + i * DAY + DAY / 2" :y="12.5" text-anchor="middle">{{ i === 0 || d.date() === 1 ? d.format('YYYY-MM-DD') : d.format('DD') }}</text>
          <text :x="LEFT + i * DAY + DAY / 2" :y="HEAD_ROW + 12.5" text-anchor="middle">{{ d.diff(startDay, 'day') >= 0 ? d.diff(startDay, 'day') + 1 : '' }}</text>
          <text :x="LEFT + i * DAY + DAY / 2" :y="HEAD_ROW * 2 + 12.5" text-anchor="middle" fill="#c00">
            {{ surgeryDays.filter((s) => !d.isBefore(s)).map((s) => d.diff(s, 'day')).filter((n) => n <= 14).join('/') }}</text>
          <template v-for="(h, j) in hours" :key="h">
            <text :x="cx(i * 6 + j)" :y="HEAD_ROW * 3 + 12.5" text-anchor="middle" :fill="h >= 18 || h < 6 ? '#c00' : '#000'">{{ h }}</text>
          </template>
        </template>
      </g>
      <!-- 体温 / 脉搏网格 -->
      <g>
        <line v-for="r in (GRID_H / ROW) + 1" :key="'h' + r" :x1="LEFT" :x2="W - 2" :y1="GRID_TOP + (r - 1) * ROW" :y2="GRID_TOP + (r - 1) * ROW"
          :stroke="(r - 1) % 5 === 0 ? '#333' : '#bbb'" :stroke-width="(r - 1) % 5 === 0 ? 0.7 : 0.35" />
        <line v-for="c in 42" :key="'v' + c" :x1="LEFT + c * COL" :x2="LEFT + c * COL" :y1="HEAD" :y2="GRID_BOTTOM" :stroke="c % 6 === 0 ? '#333' : '#bbb'"
          :stroke-width="c % 6 === 0 ? 0.9 : 0.35" />
        <line :x1="LEFT" :x2="W - 2" :y1="ty(37)" :y2="ty(37)" stroke="#c00" stroke-width="1" />
        <line :x1="0" :x2="0" :y1="HEAD" :y2="H" stroke="#333" stroke-width="0.6" />
        <line :x1="LEFT / 2" :x2="LEFT / 2" :y1="GRID_TOP" :y2="GRID_BOTTOM" stroke="#333" stroke-width="0.6" />
        <line :x1="0" :x2="LEFT" :y1="GRID_TOP" :y2="GRID_TOP" stroke="#333" stroke-width="0.6" />
        <text :x="LEFT / 4" :y="GRID_TOP - 24" font-size="9" text-anchor="middle" fill="#c00">{{ t('nur.chart.pulseAxis') }}</text>
        <text :x="LEFT / 4" :y="GRID_TOP - 13" font-size="8" text-anchor="middle" fill="#c00">{{ t('nur.chart.bpm') }}</text>
        <text :x="(LEFT * 3) / 4" :y="GRID_TOP - 24" font-size="9" text-anchor="middle" fill="#1d4ed8">{{ t('nur.chart.tempAxis') }}</text>
        <text :x="(LEFT * 3) / 4" :y="GRID_TOP - 13" font-size="8" text-anchor="middle" fill="#1d4ed8">℃</text>
        <text v-for="v in tempTicks" :key="'t' + v" :x="(LEFT * 3) / 4" :y="ty(v) + 3.5" font-size="9" text-anchor="middle" fill="#1d4ed8">{{ v }}</text>
        <text v-for="v in pulseTicks" :key="'p' + v" :x="LEFT / 4" :y="py(v) + 3.5" font-size="9" text-anchor="middle" fill="#c00">{{ v }}</text>
      </g>
      <!-- 事件 -->
      <g font-size="9" fill="#c00">
        <text v-for="(e, i) in events" :key="'e' + i" :x="e.x" :y="GRID_TOP + 4" writing-mode="tb" glyph-orientation-vertical="0" letter-spacing="1">{{ e.text }}</text>
      </g>
      <!-- 脉搏 -->
      <g data-test="pulse-line">
        <polyline v-for="(s, i) in segments(pulses)" :key="'pl' + i" :points="s" fill="none" stroke="#c00" stroke-width="1" />
        <circle v-for="p in pulses" :key="'pp' + p.c" :cx="p.x" :cy="p.y" r="2.6" fill="#c00" />
        <template v-for="p in [...byCol.entries()].filter(([, v]) => v.heartRate != null)" :key="'hr' + p[0]">
          <circle :cx="cx(p[0])" :cy="py(Number(p[1].heartRate))" r="3" fill="none" stroke="#c00" stroke-width="1" />
        </template>
      </g>
      <!-- 体温 -->
      <g data-test="temp-line">
        <polyline v-for="(s, i) in segments(temps)" :key="'tl' + i" :points="s" fill="none" stroke="#1d4ed8" stroke-width="1" />
        <template v-for="p in temps" :key="'tp' + p.c">
          <g v-if="tempMarker(p.v.tempSite) === 'AXILLA'" stroke="#1d4ed8" stroke-width="1.4">
            <line :x1="p.x - 3" :y1="p.y - 3" :x2="p.x + 3" :y2="p.y + 3" /><line :x1="p.x - 3" :y1="p.y + 3" :x2="p.x + 3" :y2="p.y - 3" />
          </g>
          <circle v-else-if="p.v.tempSite === 'ORAL'" :cx="p.x" :cy="p.y" r="3" fill="#1d4ed8" />
          <circle v-else-if="p.v.tempSite === 'RECTAL'" :cx="p.x" :cy="p.y" r="3" fill="#fff" stroke="#1d4ed8" stroke-width="1.2" />
          <polygon v-else :points="`${p.x},${p.y - 3.5} ${p.x - 3.2},${p.y + 2.5} ${p.x + 3.2},${p.y + 2.5}`" fill="#1d4ed8" />
          <template v-if="p.v.tempRetest != null">
            <line :x1="p.x" :y1="p.y" :x2="p.x" :y2="ty(Number(p.v.tempRetest))" stroke="#c00" stroke-dasharray="2,2" />
            <circle :cx="p.x" :cy="ty(Number(p.v.tempRetest))" r="3" fill="#fff" stroke="#c00" stroke-width="1.2" />
          </template>
        </template>
      </g>
      <!-- 下方表格 -->
      <g font-size="8.5">
        <template v-for="(key, r) in BOTTOM_ROWS" :key="key">
          <rect :x="0" :y="GRID_BOTTOM + r * BOT_ROW" :width="W - 2" :height="BOT_ROW" fill="none" stroke="#333" stroke-width="0.6" />
          <text :x="LEFT / 2" :y="GRID_BOTTOM + r * BOT_ROW + 12" text-anchor="middle" font-size="8">{{ t(`nur.chart.${key}`) }}</text>
          <template v-if="daily(key)">
            <text v-for="(d, i) in days" :key="key + i" :x="LEFT + i * DAY + DAY / 2" :y="GRID_BOTTOM + r * BOT_ROW + 12" text-anchor="middle">{{ dayValue(key, i) }}</text>
          </template>
          <template v-else>
            <template v-for="c in 42" :key="key + c">
              <line v-if="(c - 1) % 6" :x1="LEFT + (c - 1) * COL" :x2="LEFT + (c - 1) * COL" :y1="GRID_BOTTOM + r * BOT_ROW" :y2="GRID_BOTTOM + (r + 1) * BOT_ROW" stroke="#bbb" stroke-width="0.35" />
              <text v-if="byCol.get(c - 1)" :x="cx(c - 1)" :y="GRID_BOTTOM + r * BOT_ROW + (key === 'respiration' ? ((c - 1) % 2 ? 15 : 9) : 12)"
                text-anchor="middle" font-size="7.5">{{ cell(key, byCol.get(c - 1)!) }}</text>
            </template>
          </template>
        </template>
      </g>
      <text :x="2" :y="H + 14" font-size="8" fill="#555">{{ t('nur.chart.legend') }}</text>
    </g>
  </svg>
</template>

<style scoped>
.vital-chart { width: 100%; height: auto; background: #fff; display: block; }
</style>
