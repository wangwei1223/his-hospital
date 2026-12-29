<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { buildDocument, parseLayout, printHtml, renderPages } from '@/print/engine'
import { BIZ_FIELDS, sampleOrg } from '@/print/fields'
import type { PrintTemplateDto } from '@/print/types'

/** 用示例数据预览模板（iframe 隔离样式）。 */
const props = defineProps<{ template?: PrintTemplateDto; content?: string }>()
const visible = defineModel<boolean>({ default: false })
const { t } = useI18n()
const doc = ref('')

watch(visible, async (v) => {
  if (!v || !props.template) return
  const tpl = props.template
  const paper = { w: Number(tpl.paperWidth), h: Number(tpl.paperHeight) }
  const sample = BIZ_FIELDS[tpl.bizType]?.sample() ?? {}
  const html = buildDocument(await renderPages(parseLayout(props.content ?? tpl.content), paper, { org: sampleOrg, ...sample }), paper, tpl.name)
  // 小纸张（标签、腕带）在屏幕上放大显示；@media screen 不影响打印
  const zoom = Math.max(1, Math.min(3, 640 / (paper.w * 96 / 25.4)))
  doc.value = html.replace('</head>', `<style>@media screen{body{zoom:${zoom.toFixed(2)}}}</style></head>`)
})
</script>

<template>
  <el-dialog v-model="visible" :title="`${t('print.preview')}: ${template?.name ?? ''}`" width="900px" top="4vh">
    <p class="hint">{{ t('print.previewHint') }}</p>
    <iframe :srcdoc="doc" sandbox="allow-same-origin allow-modals" style="width: 100%; height: 70vh; border: 1px solid #dcdfe6; background: #e5e7eb" />
    <template #footer>
      <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
      <el-button type="primary" icon="Printer" @click="printHtml(doc)">{{ t('print.testPrint') }}</el-button>
    </template>
  </el-dialog>
</template>
