<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

/**
 * 单序列柱状趋势图（纯 SVG，不引入图表库）：一个色相、细柱、柱顶 4px 圆角、柱间留白、淡网格线；
 * 悬停整列显示提示框（命中区比柱子大）；x 轴标签过密时间隔显示。数据表在页面上另有。
 */
const props = withDefaults(defineProps<{
  points: { label: string; value: number }[]
  format?: (v: number) => string
  tickLabel?: (label: string) => string
  height?: number
  name?: string
}>(), { format: (v: number) => v.toLocaleString(), tickLabel: (l: string) => l, height: 220, name: '' })

const box = ref<HTMLElement>()
const width = ref(600)
let ro: ResizeObserver | undefined
onMounted(() => {
  ro = new ResizeObserver((es) => { if (es[0]) width.value = Math.max(240, Math.floor(es[0].contentRect.width)) })
  if (box.value) ro.observe(box.value)
})
onBeforeUnmount(() => ro?.disconnect())

const PAD = { l: 56, r: 12, t: 10, b: 26 }
const plotW = computed(() => width.value - PAD.l - PAD.r)
const plotH = computed(() => props.height - PAD.t - PAD.b)

/** 美观刻度：0 到 ≥ 最大值，约 4 段。 */
const ticks = computed(() => {
  const max = Math.max(0, ...props.points.map((p) => p.value))
  if (max <= 0) return [0, 1]
  const raw = max / 4
  const mag = 10 ** Math.floor(Math.log10(raw))
  const step = [1, 2, 2.5, 5, 10].map((m) => m * mag).find((s) => s >= raw) ?? 10 * mag
  const out: number[] = []
  for (let v = 0; v < max + step * 0.999; v += step) out.push(+v.toFixed(6))
  if (out.length < 2) out.push(step)
  return out
})
const yMax = computed(() => ticks.value[ticks.value.length - 1] || 1)
const y = (v: number) => PAD.t + plotH.value - (Math.max(0, v) / yMax.value) * plotH.value

const slot = computed(() => plotW.value / Math.max(1, props.points.length))
const barW = computed(() => Math.max(2, Math.min(28, slot.value - 2)))
const x = (i: number) => PAD.l + i * slot.value + (slot.value - barW.value) / 2
/** x 轴标签间隔：标签约 44px 宽。 */
const every = computed(() => Math.max(1, Math.ceil(44 / slot.value)))

/** 柱顶圆角、底部贴基线的路径。 */
function barPath(i: number, v: number) {
  const x0 = x(i), w = barW.value, y0 = y(v), base = PAD.t + plotH.value
  const h = base - y0
  if (h <= 0) return ''
  const r = Math.min(4, w / 2, h)
  return `M${x0},${base}V${y0 + r}Q${x0},${y0} ${x0 + r},${y0}H${x0 + w - r}Q${x0 + w},${y0} ${x0 + w},${y0 + r}V${base}Z`
}

const hover = ref<number | null>(null)
const hp = computed(() => (hover.value == null ? undefined : props.points[hover.value]))
const tipStyle = computed(() => {
  if (hover.value == null) return {}
  const cx = PAD.l + (hover.value + 0.5) * slot.value
  const left = Math.min(Math.max(cx, 70), width.value - 70)
  return { left: `${left}px`, top: `${Math.max(0, y(props.points[hover.value]?.value ?? 0) - 44)}px` }
})
</script>

<template>
  <div ref="box" class="trend" :style="{ height: height + 'px' }" data-test="ops-trend-chart" @mouseleave="hover = null">
    <svg :width="width" :height="height" role="img" :aria-label="name">
      <g class="grid">
        <template v-for="tk in ticks" :key="tk">
          <line :x1="PAD.l" :x2="width - PAD.r" :y1="y(tk)" :y2="y(tk)" />
          <text :x="PAD.l - 6" :y="y(tk)" text-anchor="end" dominant-baseline="middle">{{ format(tk) }}</text>
        </template>
      </g>
      <g>
        <path v-for="(p, i) in points" :key="p.label" :d="barPath(i, p.value)" class="bar" :class="{ dim: hover != null && hover !== i }" />
      </g>
      <g class="axis">
        <template v-for="(p, i) in points" :key="'l' + p.label">
          <text v-if="i % every === 0" :x="PAD.l + (i + 0.5) * slot" :y="height - 8" text-anchor="middle">{{ tickLabel(p.label) }}</text>
        </template>
      </g>
      <rect v-for="(p, i) in points" :key="'h' + p.label" :x="PAD.l + i * slot" :y="PAD.t" :width="slot" :height="plotH" class="hit"
        @mouseenter="hover = i" />
    </svg>
    <div v-if="hp" class="tip" :style="tipStyle" data-test="ops-trend-tip">
      <div class="tl">{{ hp.label }}</div>
      <div><span class="sw" />{{ name }}: <b>{{ format(hp.value) }}</b></div>
    </div>
  </div>
</template>

<style scoped>
.trend { position: relative; width: 100%; }
svg { display: block; }
.grid line { stroke: var(--el-border-color-lighter); stroke-width: 1; }
.grid text, .axis text { fill: var(--el-text-color-secondary); font-size: 11px; font-variant-numeric: tabular-nums; }
.bar { fill: var(--el-color-primary); transition: opacity 0.1s; }
.bar.dim { opacity: 0.45; }
.hit { fill: transparent; cursor: default; }
.tip {
  position: absolute; transform: translateX(-50%); pointer-events: none; white-space: nowrap;
  background: var(--el-bg-color-overlay); border: 1px solid var(--el-border-color); border-radius: 4px;
  padding: 4px 8px; font-size: 12px; box-shadow: var(--el-box-shadow-light); color: var(--el-text-color-primary);
}
.tip .tl { color: var(--el-text-color-secondary); }
.tip .sw { display: inline-block; width: 8px; height: 8px; border-radius: 2px; background: var(--el-color-primary); margin-right: 4px; }
</style>
