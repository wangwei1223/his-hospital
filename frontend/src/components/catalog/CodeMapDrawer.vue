<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { codeMapApi } from '@/api'
import type { CodeMap } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useDictStore } from '@/stores/dict'
import DictSelect from '@/components/DictSelect.vue'

/** 编码映射（PLT-06）：院内码 ↔ 国标/ICD/医保编码，带生效、失效日期。 */
const props = defineProps<{ entityType: string; code?: string; name?: string; canEdit: boolean }>()
const visible = defineModel<boolean>({ default: false })
const { t } = useI18n()
const { dictLabel, enumLabel, date } = useFormat()
const dict = useDictStore()
const rows = ref<CodeMap[]>([])
const formVisible = ref(false)
const form = reactive<CodeMap>({ entityType: '', internalCode: '', codeSystem: '', codeVersion: '', externalCode: '' })
const RELATIONS = ['EQUIVALENT', 'BROADER', 'NARROWER', 'NAME_CHANGED']
const title = computed(() => t('mapping.title', { name: props.name ?? '' }))

async function load() { if (props.code) rows.value = await codeMapApi.list(props.entityType, props.code) }
watch(visible, (v) => { if (v) { dict.load(['CODE_SYSTEM']); load() } })

function open(m?: CodeMap) {
  Object.assign(form, {
    id: m?.id, entityType: props.entityType, internalCode: props.code ?? '', codeSystem: m?.codeSystem ?? '',
    codeVersion: m?.codeVersion ?? '', externalCode: m?.externalCode ?? '', externalName: m?.externalName ?? '',
    relation: m?.relation ?? 'EQUIVALENT', needsReview: m?.needsReview ?? 0, isDefault: m?.isDefault ?? (rows.value.length ? 0 : 1),
    effectiveFrom: m?.effectiveFrom ?? null, effectiveTo: m?.effectiveTo ?? null, remark: m?.remark ?? '',
  })
  formVisible.value = true
}
async function save() {
  await codeMapApi.save({ ...form })
  ElMessage.success(t('common.saved'))
  formVisible.value = false
  load()
}
async function toggle(m: CodeMap) { await codeMapApi.status(m.id!, m.status === 1 ? 0 : 1); load() }
</script>

<template>
  <el-drawer v-model="visible" :title="title" size="900px">
    <div class="toolbar">
      <span class="hint">{{ t('mapping.hint') }}</span>
      <span class="spacer" />
      <el-button v-if="canEdit" type="primary" icon="Plus" @click="open()">{{ t('mapping.add') }}</el-button>
    </div>
    <el-table :data="rows" border stripe>
      <el-table-column :label="t('mapping.codeSystem')" min-width="150"><template #default="{ row }">{{ dictLabel('CODE_SYSTEM', row.codeSystem) }}</template></el-table-column>
      <el-table-column :label="t('mapping.codeVersion')" prop="codeVersion" width="80" />
      <el-table-column :label="t('mapping.externalCode')" prop="externalCode" width="110" class-name="mono" />
      <el-table-column :label="t('mapping.externalName')" prop="externalName" min-width="160" />
      <el-table-column :label="t('mapping.relation')" width="130">
        <template #default="{ row }">
          {{ enumLabel('mapRelation', row.relation) }}
          <el-tag v-if="row.needsReview === 1" type="warning" size="small">{{ t('mapping.needsReview') }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column :label="t('mapping.isDefault')" width="70"><template #default="{ row }"><el-tag v-if="row.isDefault === 1" size="small">{{ t('common.yes') }}</el-tag></template></el-table-column>
      <el-table-column :label="t('mapping.effectiveFrom')" width="110"><template #default="{ row }">{{ date(row.effectiveFrom) }}</template></el-table-column>
      <el-table-column :label="t('mapping.effectiveTo')" width="130"><template #default="{ row }">{{ date(row.effectiveTo) }}</template></el-table-column>
      <el-table-column :label="t('common.status')" width="70"><template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag></template></el-table-column>
      <el-table-column v-if="canEdit" :label="t('common.actions')" width="110" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="open(row)">{{ t('common.edit') }}</el-button>
          <el-button link :type="row.status === 1 ? 'danger' : 'success'" @click="toggle(row)">{{ row.status === 1 ? t('common.disable') : t('common.enable') }}</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="formVisible" :title="form.id ? t('common.edit') : t('mapping.add')" width="640px" append-to-body>
      <el-form :model="form" label-width="140px">
        <el-row :gutter="12">
          <el-col :span="12"><el-form-item :label="t('mapping.codeSystem')" required><DictSelect v-model="form.codeSystem" type="CODE_SYSTEM" :clearable="false" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('mapping.codeVersion')" required><el-input v-model="form.codeVersion" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('mapping.externalCode')" required><el-input v-model="form.externalCode" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('mapping.externalName')"><el-input v-model="form.externalName" /></el-form-item></el-col>
          <el-col :span="12">
            <el-form-item :label="t('mapping.relation')">
              <el-select v-model="form.relation"><el-option v-for="r in RELATIONS" :key="r" :value="r" :label="enumLabel('mapRelation', r)" /></el-select>
            </el-form-item>
          </el-col>
          <el-col :span="6"><el-form-item :label="t('mapping.isDefault')" label-width="80px"><el-switch v-model="form.isDefault" :active-value="1" :inactive-value="0" /></el-form-item></el-col>
          <el-col :span="6"><el-form-item :label="t('mapping.needsReview')" label-width="80px"><el-switch v-model="form.needsReview" :active-value="1" :inactive-value="0" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('mapping.effectiveFrom')"><el-date-picker v-model="form.effectiveFrom" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item :label="t('mapping.effectiveTo')"><el-date-picker v-model="form.effectiveTo" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="24"><el-form-item :label="t('catalog.remark')"><el-input v-model="form.remark" /></el-form-item></el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </el-drawer>
</template>
