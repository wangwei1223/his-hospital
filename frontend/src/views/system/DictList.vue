<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { dictApi } from '@/api'
import type { DictItem, DictType } from '@/api/types'
import { useDictStore } from '@/stores/dict'
import { useLocaleName } from '@/composables/useLocaleName'

const { t } = useI18n()
const { ln } = useLocaleName()
const dictStore = useDictStore()
const types = ref<DictType[]>([])
const current = ref<DictType>()
const items = ref<DictItem[]>([])
const visible = ref(false)
const form = reactive<Partial<DictItem>>({})
const standard = computed(() => current.value?.editable === 0)

async function select(tp: DictType) { current.value = tp; items.value = await dictApi.items(tp.typeCode) }
function open(i?: DictItem) {
  Object.assign(form, { id: i?.id, itemCode: i?.itemCode ?? '', name: i?.name ?? '', nameEn: i?.nameEn ?? '', sortNo: i?.sortNo ?? 0, status: i?.status ?? 1 })
  visible.value = true
}
async function save() {
  if (form.id) await dictApi.updateItem(form.id, form)
  else await dictApi.createItem(current.value!.typeCode, form)
  ElMessage.success(t('common.saved'))
  visible.value = false
  dictStore.invalidate(current.value!.typeCode)
  select(current.value!)
}
onMounted(async () => { types.value = await dictApi.types(); if (types.value[0]) select(types.value[0]) })
</script>

<template>
  <div class="page">
    <el-row :gutter="16">
      <el-col :span="6">
        <div class="card">
          <div v-for="tp in types" :key="tp.typeCode" class="type" :class="{ active: tp.typeCode === current?.typeCode }" @click="select(tp)">
            <div>{{ ln(tp) }}</div>
            <div class="hint mono">{{ tp.typeCode }} · {{ tp.standardRef }}</div>
          </div>
        </div>
      </el-col>
      <el-col :span="18">
        <div class="card">
          <div class="toolbar">
            <strong>{{ ln(current) }}</strong>
            <span v-if="standard" class="hint">{{ t('system.standardReadonly') }}</span>
            <span class="spacer" />
            <el-button v-if="current && !standard" type="primary" icon="Plus" @click="open()">{{ t('system.newItem') }}</el-button>
          </div>
          <el-table :data="items" border stripe max-height="640">
            <el-table-column :label="t('system.itemCode')" prop="itemCode" width="100" class-name="mono" />
            <el-table-column :label="t('common.name')" prop="name" min-width="160" />
            <el-table-column :label="t('common.nameEn')" prop="nameEn" min-width="200" />
            <el-table-column :label="t('common.sort')" prop="sortNo" width="70" />
            <el-table-column :label="t('common.status')" width="80"><template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag></template></el-table-column>
            <el-table-column :label="t('common.actions')" width="80"><template #default="{ row }"><el-button link type="primary" @click="open(row)">{{ t('common.edit') }}</el-button></template></el-table-column>
          </el-table>
        </div>
      </el-col>
    </el-row>
    <el-dialog v-model="visible" :title="form.id ? t('common.edit') : t('system.newItem')" width="480px">
      <el-form :model="form" label-width="100px">
        <el-form-item :label="t('system.itemCode')" required><el-input v-model="form.itemCode" :disabled="!!form.id" /></el-form-item>
        <el-form-item :label="t('common.name')" required><el-input v-model="form.name" :disabled="standard" /></el-form-item>
        <el-form-item :label="t('common.nameEn')"><el-input v-model="form.nameEn" /></el-form-item>
        <el-form-item :label="t('common.sort')"><el-input-number v-model="form.sortNo" :min="0" /></el-form-item>
        <el-form-item v-if="form.id && !standard" :label="t('common.status')"><el-switch v-model="form.status" :active-value="1" :inactive-value="0" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.type { padding: 10px 12px; border-radius: 6px; cursor: pointer; }
.type:hover { background: #f3f6fa; }
.type.active { background: #e8f0fb; color: var(--his-primary); }
</style>
