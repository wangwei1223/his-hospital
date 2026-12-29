<script setup lang="ts">
/**
 * 从医疗字典选择（药品、诊断、手术操作），也允许直接输入字典里没有的内容（如"青霉素类"）。
 * 选中字典项时同时带出院内码（v-model:code）；手工改动文字后院内码清空，避免名称与编码不一致。
 * 不传 kind 时用 suggestions 作为常用项提示。
 */
import { useI18n } from 'vue-i18n'
import { catalogApi } from '@/api'

const props = defineProps<{
  kind?: 'drugs' | 'diagnoses' | 'procedures'
  suggestions?: string[]
  placeholder?: string
  maxlength?: number
}>()
const name = defineModel<string>({ default: '' })
const code = defineModel<string | null | undefined>('code')
const { t } = useI18n()

type Item = { value: string; code?: string; sub?: string }
async function fetch(q: string, cb: (items: Item[]) => void) {
  if (props.kind) {
    if (!q?.trim()) return cb([])
    const rows = await catalogApi(props.kind).options({ keyword: q.trim(), limit: 15 })
    cb(rows.map((r) => ({ value: r.name, code: r.code, sub: [r.code, r.externalCode, r.spec as string | undefined].filter(Boolean).join(' · ') })))
  } else {
    const k = (q ?? '').trim()
    cb((props.suggestions ?? []).filter((s) => !k || s.includes(k)).map((s) => ({ value: s })))
  }
}
function onSelect(item: Record<string, unknown>) {
  const it = item as Item
  name.value = it.value
  code.value = it.code ?? null
}
function onInput(v: string) {
  name.value = v
  code.value = null
}
</script>

<template>
  <el-autocomplete :model-value="name" :fetch-suggestions="fetch" :placeholder="placeholder" :maxlength="maxlength ?? 100"
                   :trigger-on-focus="!kind" :debounce="250" clearable style="width: 100%" @select="onSelect" @update:model-value="onInput">
    <template #default="{ item }">
      <div class="opt">
        <span>{{ item.value }}</span>
        <span v-if="item.sub" class="sub">{{ item.sub }}</span>
      </div>
    </template>
    <template v-if="kind" #suffix>
      <el-tooltip :content="code ? t('patient.linkedCatalog', { code }) : t('patient.freeText')">
        <el-icon :class="code ? 'linked' : 'free'"><component :is="code ? 'Link' : 'EditPen'" /></el-icon>
      </el-tooltip>
    </template>
  </el-autocomplete>
</template>

<style scoped>
.opt { display: flex; justify-content: space-between; gap: 12px; }
.sub { color: var(--el-text-color-secondary); font-size: 12px; }
.linked { color: var(--el-color-success); }
.free { color: var(--el-text-color-placeholder); }
</style>
