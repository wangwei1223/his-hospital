<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { printTemplateApi, type PrintTemplateHistory } from '@/api'
import { parseLayout, renderInner } from '@/print/engine'
import { BIZ_FIELDS, sampleOrg } from '@/print/fields'
import type { ElementType, PrintElement, PrintTemplateDto, Scope, TableColumn } from '@/print/types'
import { useFormat } from '@/composables/useFormat'
import PrintPreview from '@/components/print/PrintPreview.vue'

/** 打印模板可视化设计器：拖动摆放、拖角调整大小，单位 mm；画布用示例数据实时渲染。 */
const MM = 96 / 25.4
const route = useRoute()
const router = useRouter()
const { t } = useI18n()
const { dictLabel, dateTime } = useFormat()

const tpl = ref<PrintTemplateDto>()
const paper = reactive({ w: 80, h: 120 })
const elements = ref<PrintElement[]>([])
const selectedId = ref<string>()
const zoom = ref(1)
const dirty = ref(false)
const inner = reactive<Record<string, string>>({})
const wrap = ref<HTMLElement>()
const previewVisible = ref(false)
const previewContent = ref<string>()
const historyVisible = ref(false)
const historyRows = ref<PrintTemplateHistory[]>([])
let loading = true

const biz = computed(() => BIZ_FIELDS[tpl.value?.bizType ?? ''] ?? { fields: [], lists: [], sample: () => ({}) })
const scope = computed<Scope>(() => ({ org: sampleOrg, now: new Date().toISOString(), page: 1, pages: 1, ...biz.value.sample() }))
const selected = computed(() => elements.value.find((e) => e.id === selectedId.value))
const fieldLabel = (p: string) => t(`printField.${p}`)
const placeholder = (f: string) => '{' + '{' + f + '}' + '}'
const TYPES: { type: ElementType; icon: string }[] = [
  { type: 'text', icon: 'EditPen' }, { type: 'barcode', icon: 'Postcard' }, { type: 'qrcode', icon: 'Grid' },
  { type: 'line', icon: 'Minus' }, { type: 'rect', icon: 'Crop' }, { type: 'table', icon: 'Tickets' }, { type: 'image', icon: 'Picture' },
]

async function load() {
  loading = true
  const r = await printTemplateApi.get(String(route.params.id))
  tpl.value = r
  paper.w = Number(r.paperWidth)
  paper.h = Number(r.paperHeight)
  elements.value = parseLayout(r.content).elements
  selectedId.value = undefined
  await nextTick()
  fit()
  dirty.value = false
  loading = false
}
function fit() {
  const width = (wrap.value?.clientWidth ?? 800) - 48
  const height = (wrap.value?.clientHeight ?? 600) - 48
  zoom.value = Math.min(3, Math.max(0.4, Math.min(width / (paper.w * MM), height / (paper.h * MM))))
  zoom.value = Math.round(zoom.value * 20) / 20
}

// 画布实时渲染（示例数据）
let timer: ReturnType<typeof setTimeout> | undefined
watch([elements, () => paper.w, () => paper.h], () => {
  if (!loading) dirty.value = true
  clearTimeout(timer)
  timer = setTimeout(async () => {
    for (const el of elements.value) inner[el.id] = await renderInner(el, scope.value, 1)
  }, 60)
}, { deep: true })

// ---------- 元素操作 ----------
const newId = () => `e${Date.now().toString(36)}${Math.random().toString(36).slice(2, 5)}`
function add(type: ElementType) {
  const list = biz.value.lists[0]
  const codeField = biz.value.fields.find((f) => /No$|barcode/.test(f)) ?? biz.value.fields[0]
  const base = { id: newId(), type, x: 5, y: 5 }
  const defs: Record<ElementType, Partial<PrintElement>> = {
    text: { w: Math.min(40, paper.w - 10), h: 6, text: t('print.el.text'), fontSize: 9 },
    barcode: { w: Math.min(40, paper.w - 10), h: 12, field: codeField, showText: true },
    qrcode: { w: 20, h: 20, field: codeField },
    line: { w: Math.min(60, paper.w - 10), h: 0.3 },
    rect: { w: 40, h: 20, border: 0.3 },
    table: list
      ? { w: paper.w - 10, h: 50, field: list.path, header: true, headerHeight: 6, rowHeight: 6, fontSize: 9,
          columns: list.rowFields.map((f) => ({ title: fieldLabel(`${list.path}Row.${f}`), width: Math.floor((paper.w - 10) / list.rowFields.length), text: `{{${f}}}`, align: 'left' as const })) }
      : { w: paper.w - 10, h: 50, field: '', header: true, headerHeight: 6, rowHeight: 6, fontSize: 9, columns: [] },
    image: { w: 20, h: 20, src: '' },
  }
  const el = { ...base, ...defs[type] } as PrintElement
  elements.value.push(el)
  selectedId.value = el.id
}
function remove() {
  if (!selected.value) return
  elements.value = elements.value.filter((e) => e.id !== selectedId.value)
  selectedId.value = undefined
}
function duplicate() {
  if (!selected.value) return
  const el = { ...JSON.parse(JSON.stringify(selected.value)), id: newId(), x: selected.value.x + 2, y: selected.value.y + 2 } as PrintElement
  elements.value.push(el)
  selectedId.value = el.id
}
function useField(path: string) {
  const el = selected.value
  if (el?.type === 'text') el.text = `${el.text ?? ''}{{${path}}}`
  else if (el && (el.type === 'barcode' || el.type === 'qrcode')) el.field = path
  else {
    const n = { id: newId(), type: 'text', x: 5, y: 5, w: Math.min(50, paper.w - 10), h: 6, fontSize: 9,
      text: `${fieldLabel(path)}：{{${path}}}` } as PrintElement
    elements.value.push(n)
    selectedId.value = n.id
  }
}
function addColumn() {
  selected.value?.columns?.push({ title: t('print.column'), width: 20, text: '', align: 'left' })
}
function onImage(e: Event) {
  const file = (e.target as HTMLInputElement).files?.[0]
  if (!file || !selected.value) return
  if (file.size > 200 * 1024) { ElMessage.warning(t('print.imageTooLarge')); return }
  const reader = new FileReader()
  reader.onload = () => { if (selected.value) selected.value.src = String(reader.result) }
  reader.readAsDataURL(file)
}

// ---------- 拖动与缩放 ----------
const snap = (v: number, free: boolean) => (free ? Math.round(v * 10) / 10 : Math.round(v * 2) / 2)
function startDrag(ev: MouseEvent, el: PrintElement, mode: 'move' | 'resize') {
  selectedId.value = el.id
  const sx = ev.clientX, sy = ev.clientY
  const o = { x: el.x, y: el.y, w: el.w, h: el.h }
  const onMove = (m: MouseEvent) => {
    const dx = (m.clientX - sx) / (MM * zoom.value)
    const dy = (m.clientY - sy) / (MM * zoom.value)
    if (mode === 'move') {
      el.x = Math.max(0, Math.min(paper.w - 0.5, snap(o.x + dx, m.altKey)))
      el.y = Math.max(0, Math.min(paper.h - 0.2, snap(o.y + dy, m.altKey)))
    } else {
      el.w = Math.max(0.2, snap(o.w + dx, m.altKey))
      el.h = Math.max(0.2, snap(o.h + dy, m.altKey))
    }
  }
  const onUp = () => { window.removeEventListener('mousemove', onMove); window.removeEventListener('mouseup', onUp) }
  window.addEventListener('mousemove', onMove)
  window.addEventListener('mouseup', onUp)
}
function onKey(e: KeyboardEvent) {
  if ((e.metaKey || e.ctrlKey) && e.key === 's') { e.preventDefault(); save(); return }
  const tag = (e.target as HTMLElement)?.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA' || !selected.value) return
  const step = e.shiftKey ? 5 : 0.5
  const el = selected.value
  const moves: Record<string, () => void> = {
    ArrowLeft: () => { el.x = Math.max(0, el.x - step) }, ArrowRight: () => { el.x += step },
    ArrowUp: () => { el.y = Math.max(0, el.y - step) }, ArrowDown: () => { el.y += step },
    Delete: remove, Backspace: remove,
  }
  if (moves[e.key]) { e.preventDefault(); moves[e.key]!() }
}
const pos = (el: PrintElement) => ({ left: `${el.x}mm`, top: `${el.y}mm`, width: `${el.w}mm`, height: `${Math.max(el.h, 0.2)}mm` })

// ---------- 保存、预览、历史 ----------
const layoutJson = () => JSON.stringify({ elements: elements.value })
async function save() {
  if (!tpl.value) return
  const r = await printTemplateApi.saveLayout(tpl.value.id!, { paperWidth: paper.w, paperHeight: paper.h, content: layoutJson() })
  tpl.value.revision = r.revision
  dirty.value = false
  ElMessage.success(t('print.savedRevision', { n: r.revision }))
}
function preview(content?: string) {
  previewContent.value = content ?? layoutJson()
  if (tpl.value) tpl.value = { ...tpl.value, paperWidth: paper.w, paperHeight: paper.h }
  previewVisible.value = true
}
async function openHistory() { historyRows.value = await printTemplateApi.history(tpl.value!.id!); historyVisible.value = true }
async function restore(h: PrintTemplateHistory) {
  await ElMessageBox.confirm(t('print.restoreConfirm', { n: h.revision }), t('common.confirmTitle'), { type: 'warning' })
  await printTemplateApi.restore(tpl.value!.id!, h.id)
  historyVisible.value = false
  await load()
  ElMessage.success(t('common.operationDone'))
}

onMounted(() => { window.addEventListener('keydown', onKey); load() })
onBeforeUnmount(() => window.removeEventListener('keydown', onKey))
onBeforeRouteLeave(async () => {
  if (!dirty.value) return true
  try { await ElMessageBox.confirm(t('print.leaveConfirm'), t('common.confirmTitle'), { type: 'warning' }); return true } catch { return false }
})
</script>

<template>
  <div class="designer">
    <div class="topbar">
      <el-button icon="Back" @click="router.push('/system/print-templates')">{{ t('common.back') }}</el-button>
      <b>{{ tpl?.name }}</b>
      <span class="hint">{{ dictLabel('PRINT_BIZ_TYPE', tpl?.bizType) }} · {{ t('print.revision') }} {{ tpl?.revision }}</span>
      <el-tag v-if="dirty" type="warning" size="small">{{ t('print.unsaved') }}</el-tag>
      <span class="spacer" />
      <span>{{ t('print.paper') }}</span>
      <el-input-number v-model="paper.w" :min="10" :max="1000" :precision="1" size="small" controls-position="right" style="width: 100px" />
      <span>×</span>
      <el-input-number v-model="paper.h" :min="10" :max="1000" :precision="1" size="small" controls-position="right" style="width: 100px" />
      <span>mm</span>
      <el-select v-model="zoom" size="small" style="width: 90px">
        <el-option v-for="z in [0.5, 0.75, 1, 1.5, 2, 3]" :key="z" :value="z" :label="`${z * 100}%`" />
      </el-select>
      <el-button size="small" @click="fit">{{ t('print.fit') }}</el-button>
      <el-button icon="View" @click="preview()">{{ t('print.preview') }}</el-button>
      <el-button icon="Clock" @click="openHistory">{{ t('print.history') }}</el-button>
      <el-button type="primary" icon="Check" @click="save">{{ t('common.save') }}</el-button>
    </div>
    <div class="body">
      <div class="left card">
        <div class="section-title">{{ t('print.elements') }}</div>
        <div class="palette">
          <el-button v-for="p in TYPES" :key="p.type" :icon="p.icon" size="small" @click="add(p.type)">{{ t(`print.el.${p.type}`) }}</el-button>
        </div>
        <div class="section-title">{{ t('print.fields') }}</div>
        <p class="hint">{{ t('print.fieldsHint') }}</p>
        <div class="fields">
          <div v-for="f in biz.fields" :key="f" class="field" @click="useField(f)">
            <span>{{ fieldLabel(f) }}</span><span class="hint mono">{{ f }}</span>
          </div>
        </div>
        <p class="hint">{{ t('print.formatHint') }}</p>
      </div>

      <div ref="wrap" class="canvas" @mousedown.self="selectedId = undefined">
        <div class="sizer" :style="{ width: `${paper.w * MM * zoom}px`, height: `${paper.h * MM * zoom}px` }" @mousedown.self="selectedId = undefined">
          <div class="paper page" :style="{ width: `${paper.w}mm`, height: `${paper.h}mm`, transform: `scale(${zoom})` }" @mousedown.self="selectedId = undefined">
            <div v-for="el in elements" :key="el.id" class="el d-el" :class="{ sel: el.id === selectedId, thin: el.h < 1 }" :style="pos(el)"
                 @mousedown.stop.prevent="startDrag($event, el, 'move')">
              <div class="inner" v-html="inner[el.id] ?? ''" />
              <div v-if="el.id === selectedId" class="handle" @mousedown.stop.prevent="startDrag($event, el, 'resize')" />
            </div>
          </div>
        </div>
      </div>

      <div class="right card">
        <div class="section-title">{{ t('print.properties') }}</div>
        <p v-if="!selected" class="hint">{{ t('print.selectHint') }}</p>
        <el-form v-else label-width="80px" size="small" label-position="left">
          <el-form-item :label="t('print.type')">{{ t(`print.el.${selected.type}`) }}</el-form-item>
          <el-row :gutter="6">
            <el-col :span="12"><el-form-item label="X" label-width="24px"><el-input-number v-model="selected.x" :min="0" :precision="1" :step="0.5" controls-position="right" /></el-form-item></el-col>
            <el-col :span="12"><el-form-item label="Y" label-width="24px"><el-input-number v-model="selected.y" :min="0" :precision="1" :step="0.5" controls-position="right" /></el-form-item></el-col>
            <el-col :span="12"><el-form-item :label="t('print.w')" label-width="24px"><el-input-number v-model="selected.w" :min="0.2" :precision="1" :step="0.5" controls-position="right" /></el-form-item></el-col>
            <el-col :span="12"><el-form-item :label="t('print.h')" label-width="24px"><el-input-number v-model="selected.h" :min="0.2" :precision="1" :step="0.5" controls-position="right" /></el-form-item></el-col>
          </el-row>
          <template v-if="selected.type === 'text' || selected.type === 'table'">
            <el-form-item :label="t('print.fontSize')"><el-input-number v-model="selected.fontSize" :min="4" :max="72" :step="0.5" controls-position="right" /></el-form-item>
          </template>
          <template v-if="selected.type === 'text'">
            <el-form-item :label="t('print.content')"><el-input v-model="selected.text" type="textarea" :rows="3" /></el-form-item>
            <el-form-item :label="t('print.bold')"><el-switch v-model="selected.bold" /></el-form-item>
            <el-form-item :label="t('print.align')">
              <el-radio-group v-model="selected.align">
                <el-radio-button value="left">{{ t('print.left') }}</el-radio-button>
                <el-radio-button value="center">{{ t('print.center') }}</el-radio-button>
                <el-radio-button value="right">{{ t('print.right') }}</el-radio-button>
              </el-radio-group>
            </el-form-item>
          </template>
          <template v-if="selected.type === 'barcode' || selected.type === 'qrcode'">
            <el-form-item :label="t('print.field')">
              <el-select v-model="selected.field" filterable>
                <el-option v-for="f in biz.fields" :key="f" :value="f" :label="fieldLabel(f)" />
              </el-select>
            </el-form-item>
            <el-form-item v-if="selected.type === 'barcode'" :label="t('print.showText')"><el-switch v-model="selected.showText" /></el-form-item>
          </template>
          <el-form-item v-if="selected.type === 'rect'" :label="t('print.border')">
            <el-input-number v-model="selected.border" :min="0.1" :max="5" :step="0.1" :precision="1" controls-position="right" />
          </el-form-item>
          <el-form-item v-if="selected.type === 'image'" :label="t('print.el.image')">
            <input type="file" accept="image/png,image/jpeg" @change="onImage">
          </el-form-item>
          <template v-if="selected.type === 'table'">
            <el-form-item :label="t('print.dataList')">
              <el-select v-model="selected.field">
                <el-option v-for="l in biz.lists" :key="l.path" :value="l.path" :label="fieldLabel(l.path)" />
              </el-select>
            </el-form-item>
            <el-form-item :label="t('print.header')"><el-switch v-model="selected.header" /></el-form-item>
            <el-row :gutter="6">
              <el-col :span="12"><el-form-item :label="t('print.headerHeight')" label-width="56px"><el-input-number v-model="selected.headerHeight" :min="2" :step="0.5" controls-position="right" /></el-form-item></el-col>
              <el-col :span="12"><el-form-item :label="t('print.rowHeight')" label-width="56px"><el-input-number v-model="selected.rowHeight" :min="2" :step="0.5" controls-position="right" /></el-form-item></el-col>
            </el-row>
            <div class="section-title">{{ t('print.columns') }}</div>
            <p class="hint">
              {{ t('print.rowFieldsHint') }}
              <span v-for="f in biz.lists.find((l) => l.path === selected!.field)?.rowFields ?? []" :key="f" class="mono" style="margin-right: 6px" v-text="placeholder(f)" />
            </p>
            <div v-for="(c, i) in selected.columns" :key="i" class="col-row">
              <el-input v-model="c.title" :placeholder="t('print.colTitle')" />
              <el-input-number v-model="(c as TableColumn).width" :min="2" :controls="false" style="width: 56px" />
              <el-input v-model="c.text" :placeholder="t('print.colText')" />
              <el-select v-model="c.align" style="width: 70px">
                <el-option value="left" :label="t('print.left')" /><el-option value="center" :label="t('print.center')" /><el-option value="right" :label="t('print.right')" />
              </el-select>
              <el-button link type="danger" icon="Delete" @click="selected.columns!.splice(i, 1)" />
            </div>
            <el-button size="small" icon="Plus" @click="addColumn">{{ t('print.addColumn') }}</el-button>
          </template>
          <div style="margin-top: 12px">
            <el-button size="small" icon="CopyDocument" @click="duplicate">{{ t('print.duplicate') }}</el-button>
            <el-button size="small" type="danger" icon="Delete" @click="remove">{{ t('common.delete') }}</el-button>
          </div>
          <p class="hint">{{ t('print.keyHint') }}</p>
        </el-form>
      </div>
    </div>

    <PrintPreview v-model="previewVisible" :template="tpl" :content="previewContent" />
    <el-drawer v-model="historyVisible" :title="t('print.history')" size="560px">
      <el-table :data="historyRows" border>
        <el-table-column :label="t('print.revision')" prop="revision" width="80" />
        <el-table-column :label="t('print.paper')" width="130"><template #default="{ row }">{{ Number(row.paperWidth) }} × {{ Number(row.paperHeight) }}</template></el-table-column>
        <el-table-column :label="t('print.savedAt')" min-width="150"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
        <el-table-column :label="t('common.actions')" width="130">
          <template #default="{ row }">
            <el-button link type="primary" @click="preview(row.content)">{{ t('print.preview') }}</el-button>
            <el-button link type="warning" @click="restore(row)">{{ t('print.restore') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <p class="hint">{{ t('print.historyHint') }}</p>
    </el-drawer>
  </div>
</template>

<style scoped>
.designer { display: flex; flex-direction: column; height: calc(100vh - 56px); }
.topbar { display: flex; align-items: center; gap: 8px; padding: 8px 16px; background: #fff; border-bottom: 1px solid #e5e7eb; }
.topbar .spacer { flex: 1; }
.body { flex: 1; display: flex; min-height: 0; gap: 8px; padding: 8px; }
.left { width: 240px; overflow: auto; padding: 12px; }
.right { width: 340px; overflow: auto; padding: 12px; }
.section-title { font-weight: 600; margin: 4px 0 8px; }
.palette { display: grid; grid-template-columns: 1fr 1fr; gap: 6px; margin-bottom: 12px; }
.palette .el-button { margin: 0; }
.fields { border: 1px solid #ebeef5; border-radius: 4px; max-height: 45vh; overflow: auto; }
.field { display: flex; flex-direction: column; padding: 4px 8px; cursor: pointer; border-bottom: 1px solid #f2f3f5; }
.field:hover { background: #ecf5ff; }
.canvas { flex: 1; overflow: auto; background: #e5e7eb; padding: 24px; border-radius: 6px; }
.sizer { position: relative; margin: 0 auto; }
.paper { transform-origin: top left; box-shadow: 0 1px 6px rgba(0, 0, 0, 0.25);
  background-color: #fff;
  background-image: linear-gradient(#f0f0f0 1px, transparent 1px), linear-gradient(90deg, #f0f0f0 1px, transparent 1px);
  background-size: 5mm 5mm; }
.designer .d-el { cursor: move; outline: 1px dashed rgba(64, 158, 255, 0.35); overflow: visible; }
.d-el.sel { outline: 1px solid #409eff; z-index: 2; }
.d-el.thin { outline-offset: 2px; }
.inner { width: 100%; height: 100%; overflow: hidden; pointer-events: none; }
.handle { position: absolute; right: -5px; bottom: -5px; width: 10px; height: 10px; border-radius: 2px; z-index: 3; background: #409eff; cursor: nwse-resize; }
.col-row { display: flex; gap: 4px; align-items: center; margin-bottom: 4px; }
.col-row > .el-input { flex: 1; min-width: 0; }
.col-row > .el-input-number, .col-row > .el-select { flex: none; }
</style>

<style>
/* 设计器画布使用与打印一致的元素样式 */
.designer .page { position: relative; overflow: hidden; color: #000; font-family: "PingFang SC", "Microsoft YaHei", "Noto Sans CJK SC", SimSun, sans-serif; }
.designer .el { position: absolute; box-sizing: border-box; overflow: hidden; line-height: 1.25; }
</style>
