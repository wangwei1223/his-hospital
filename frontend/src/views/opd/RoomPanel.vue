<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { opdApi } from '@/api'
import type { Dept, OpdRoom } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'

/** 诊室维护：叫号屏和叫号语音显示诊室名称。 */
const props = defineProps<{ depts: Dept[]; deptId?: string; canEdit: boolean }>()
const emit = defineEmits<{ changed: [] }>()
const { t } = useI18n()
const { ln } = useLocaleName()

const rooms = ref<OpdRoom[]>([])
const loading = ref(false)
async function load() {
  loading.value = true
  try { rooms.value = await opdApi.rooms(props.deptId) } finally { loading.value = false }
}
watch(() => props.deptId, load, { immediate: true })
const deptName = (id: string) => { const d = props.depts.find((x) => x.id === id); return d ? ln(d) : '' }

const visible = ref(false)
const saving = ref(false)
const editId = ref<string>()
const form = reactive<Partial<OpdRoom>>({})
function open(row?: OpdRoom) {
  editId.value = row?.id
  Object.assign(form, { deptId: props.deptId, code: '', name: '', nameEn: '', location: '', sortNo: 0 }, row ?? {})
  visible.value = true
}
async function save() {
  for (const [k, label] of [['deptId', 'opd.dept'], ['code', 'opd.roomCode'], ['name', 'opd.roomName']] as const) {
    if (!String(form[k] ?? '').trim()) { ElMessage.warning(t('common.required', { field: t(label) })); return }
  }
  saving.value = true
  try {
    await opdApi.saveRoom(editId.value, { deptId: form.deptId, code: form.code, name: form.name, nameEn: form.nameEn, location: form.location, sortNo: form.sortNo })
    ElMessage.success(t('common.saved'))
    visible.value = false
    load()
    emit('changed')
  } finally { saving.value = false }
}
async function toggle(row: OpdRoom) { await opdApi.roomStatus(row.id, row.status === 1 ? 0 : 1); load(); emit('changed') }

defineExpose({ open, load })
</script>

<template>
  <el-table v-loading="loading" :data="rooms" size="small" border>
    <el-table-column :label="t('opd.dept')" width="120"><template #default="{ row }">{{ deptName(row.deptId) }}</template></el-table-column>
    <el-table-column :label="t('opd.roomCode')" prop="code" width="110" />
    <el-table-column :label="t('opd.roomName')" min-width="140"><template #default="{ row }">{{ ln(row) }}</template></el-table-column>
    <el-table-column :label="t('opd.location')" prop="location" min-width="140" />
    <el-table-column :label="t('common.sort')" prop="sortNo" width="80" />
    <el-table-column :label="t('common.status')" width="80">
      <template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag></template>
    </el-table-column>
    <el-table-column v-if="canEdit" :label="t('common.actions')" width="130" fixed="right">
      <template #default="{ row }">
        <el-button link type="primary" @click="open(row)">{{ t('common.edit') }}</el-button>
        <el-button link @click="toggle(row)">{{ row.status === 1 ? t('common.disable') : t('common.enable') }}</el-button>
      </template>
    </el-table-column>
  </el-table>

  <el-dialog v-model="visible" :title="t(editId ? 'opd.editRoom' : 'opd.addRoom')" width="480px" :close-on-click-modal="false">
    <el-form label-width="100px">
      <el-form-item :label="t('opd.dept')" required>
        <el-select v-model="form.deptId" filterable :disabled="!!editId" style="width: 100%">
          <el-option v-for="d in depts" :key="d.id" :value="d.id!" :label="ln(d)" />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('opd.roomCode')" required><el-input v-model="form.code" maxlength="20" :disabled="!!editId" /></el-form-item>
      <el-form-item :label="t('opd.roomName')" required><el-input v-model="form.name" maxlength="50" /></el-form-item>
      <el-form-item :label="t('common.nameEn')"><el-input v-model="form.nameEn" maxlength="100" /></el-form-item>
      <el-form-item :label="t('opd.location')"><el-input v-model="form.location" maxlength="100" /></el-form-item>
      <el-form-item :label="t('common.sort')"><el-input-number v-model="form.sortNo" :min="0" :max="9999" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
      <el-button type="primary" :loading="saving" @click="save">{{ t('common.save') }}</el-button>
    </template>
  </el-dialog>
</template>
