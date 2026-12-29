<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { printTemplateApi } from '@/api'
import type { PrintTemplateDto } from '@/print/types'
import { useDictStore } from '@/stores/dict'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import DictSelect from '@/components/DictSelect.vue'
import PrintPreview from '@/components/print/PrintPreview.vue'

/** 打印模板管理（PLT-08）。 */
const { t } = useI18n()
const router = useRouter()
const dict = useDictStore()
const { dictLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const bizType = ref<string>()
const rows = ref<PrintTemplateDto[]>([])
const PAPERS = [
  { key: 'A4', w: 210, h: 297 }, { key: 'A5', w: 148, h: 210 }, { key: 'thermal80', w: 80, h: 120 },
  { key: 'label50x30', w: 50, h: 30 }, { key: 'label60x40', w: 60, h: 40 }, { key: 'wristband', w: 200, h: 25 },
]
const visible = ref(false)
const editId = ref<string>()
const form = reactive<Partial<PrintTemplateDto>>({})
const previewVisible = ref(false)
const previewTpl = ref<PrintTemplateDto>()

async function load() { rows.value = await printTemplateApi.list(bizType.value) }
onMounted(() => { dict.load(['PRINT_BIZ_TYPE']); load() })

function open(r?: PrintTemplateDto) {
  editId.value = r?.id
  Object.assign(form, { code: r?.code ?? '', name: r?.name ?? '', nameEn: r?.nameEn ?? '', bizType: r?.bizType ?? bizType.value,
    paperWidth: r ? Number(r.paperWidth) : 80, paperHeight: r ? Number(r.paperHeight) : 120, remark: r?.remark ?? '' })
  visible.value = true
}
function applyPaper(p: { w: number; h: number }) { form.paperWidth = p.w; form.paperHeight = p.h }
async function save() {
  if (editId.value) await printTemplateApi.updateMeta(editId.value, form)
  else {
    const created = await printTemplateApi.create(form)
    visible.value = false
    router.push(`/system/print-templates/${created.id}/design`)
    return
  }
  ElMessage.success(t('common.saved'))
  visible.value = false
  load()
}
async function copy(r: PrintTemplateDto) {
  const { value } = await ElMessageBox.prompt(t('print.copyCode'), t('print.copy'), { inputValue: `${r.code}_COPY`, inputPattern: /^[A-Za-z][A-Za-z0-9_]{1,49}$/, inputErrorMessage: t('print.codeRule') })
  await printTemplateApi.copy(r.id!, value, `${r.name} ${t('print.copySuffix')}`)
  ElMessage.success(t('common.saved'))
  load()
}
async function setDefault(r: PrintTemplateDto) { await printTemplateApi.setDefault(r.id!); load() }
async function toggle(r: PrintTemplateDto) { await printTemplateApi.status(r.id!, r.status === 1 ? 0 : 1); load() }
async function preview(r: PrintTemplateDto) { previewTpl.value = await printTemplateApi.get(r.id!); previewVisible.value = true }
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <div style="width: 200px"><DictSelect v-model="bizType" type="PRINT_BIZ_TYPE" :placeholder="t('print.bizType')" /></div>
        <el-button type="primary" @click="load">{{ t('common.search') }}</el-button>
        <span class="spacer" />
        <span class="hint">{{ t('print.listHint') }}</span>
        <el-button type="primary" icon="Plus" @click="open()">{{ t('print.new') }}</el-button>
      </div>
      <el-table :data="rows" border stripe>
        <el-table-column :label="t('print.bizType')" width="150"><template #default="{ row }">{{ dictLabel('PRINT_BIZ_TYPE', row.bizType) }}</template></el-table-column>
        <el-table-column :label="t('common.code')" prop="code" width="210" class-name="mono" />
        <el-table-column :label="t('common.name')" min-width="200">
          <template #default="{ row }">{{ ln(row) }} <el-tag v-if="row.isDefault === 1" size="small" type="success">{{ t('print.default') }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('print.paper')" width="130"><template #default="{ row }">{{ Number(row.paperWidth) }} × {{ Number(row.paperHeight) }} mm</template></el-table-column>
        <el-table-column :label="t('print.revision')" prop="revision" width="80" align="center" />
        <el-table-column :label="t('print.updatedAt')" width="160"><template #default="{ row }">{{ dateTime(row.updatedAt) }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="80">
          <template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" width="330" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="router.push(`/system/print-templates/${row.id}/design`)">{{ t('print.design') }}</el-button>
            <el-button link type="primary" @click="preview(row)">{{ t('print.preview') }}</el-button>
            <el-button link type="primary" @click="open(row)">{{ t('common.edit') }}</el-button>
            <el-button link type="primary" @click="copy(row)">{{ t('print.copy') }}</el-button>
            <el-button v-if="row.isDefault !== 1 && row.status === 1" link type="success" @click="setDefault(row)">{{ t('print.setDefault') }}</el-button>
            <el-button v-if="row.isDefault !== 1" link :type="row.status === 1 ? 'danger' : 'success'" @click="toggle(row)">{{ row.status === 1 ? t('common.disable') : t('common.enable') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="visible" :title="editId ? t('common.edit') : t('print.new')" width="620px">
      <el-form :model="form" label-width="140px">
        <el-form-item :label="t('common.code')" required><el-input v-model="form.code" :disabled="!!editId" :placeholder="t('print.codeRule')" /></el-form-item>
        <el-form-item :label="t('common.name')" required><el-input v-model="form.name" /></el-form-item>
        <el-form-item :label="t('common.nameEn')"><el-input v-model="form.nameEn" /></el-form-item>
        <el-form-item :label="t('print.bizType')" required><DictSelect v-model="form.bizType" type="PRINT_BIZ_TYPE" :clearable="false" :disabled="!!editId" /></el-form-item>
        <template v-if="!editId">
          <el-form-item :label="t('print.paper')" required>
            <el-input-number v-model="form.paperWidth" :min="10" :max="1000" :precision="1" controls-position="right" style="width: 130px" />
            <span style="margin: 0 8px">×</span>
            <el-input-number v-model="form.paperHeight" :min="10" :max="1000" :precision="1" controls-position="right" style="width: 130px" />
            <span style="margin-left: 8px">mm</span>
          </el-form-item>
          <el-form-item label=" ">
            <el-button v-for="p in PAPERS" :key="p.key" size="small" @click="applyPaper(p)">{{ t(`print.papers.${p.key}`) }}</el-button>
          </el-form-item>
        </template>
        <el-form-item :label="t('catalog.remark')"><el-input v-model="form.remark" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" @click="save">{{ editId ? t('common.save') : t('print.createAndDesign') }}</el-button>
      </template>
    </el-dialog>
    <PrintPreview v-model="previewVisible" :template="previewTpl" />
  </div>
</template>
