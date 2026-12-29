<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { patientApi } from '@/api'
import type { Patient } from '@/api/types'

const emit = defineEmits<{ merged: [] }>()
const { t } = useI18n()
const visible = ref(false)
const keepId = ref<string>()
const mergeId = ref<string>()
const reason = ref('')
const options = ref<Patient[]>([])
const loading = ref(false)

async function remote(k: string) {
  if (!k) return
  loading.value = true
  try { options.value = (await patientApi.search({ keyword: k, size: 20 })).records } finally { loading.value = false }
}

function open() {
  keepId.value = undefined
  mergeId.value = undefined
  reason.value = ''
  options.value = []
  visible.value = true
}

async function submit() {
  if (!keepId.value || !mergeId.value || !reason.value) return
  await ElMessageBox.confirm(t('patient.mergeConfirm'), t('common.confirmTitle'), { type: 'warning' })
  await patientApi.merge(keepId.value, mergeId.value, reason.value)
  ElMessage.success(t('common.operationDone'))
  visible.value = false
  emit('merged')
}
defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" :title="t('patient.merge')" width="560px">
    <el-form label-width="180px">
      <el-form-item :label="t('patient.mergeKeep')" required>
        <el-select v-model="keepId" filterable remote :remote-method="remote" :loading="loading" style="width: 100%" :placeholder="t('patient.searchPlaceholder')">
          <el-option v-for="p in options" :key="p.id" :value="p.id" :label="`${p.patientNo} ${p.name} ${p.idNoMasked ?? ''}`" />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('patient.mergeRemove')" required>
        <el-select v-model="mergeId" filterable remote :remote-method="remote" :loading="loading" style="width: 100%" :placeholder="t('patient.searchPlaceholder')">
          <el-option v-for="p in options" :key="p.id" :value="p.id" :label="`${p.patientNo} ${p.name} ${p.idNoMasked ?? ''}`" />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('common.reason')" required><el-input v-model="reason" maxlength="200" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
      <el-button type="danger" :disabled="!keepId || !mergeId || !reason" @click="submit">{{ t('patient.merge') }}</el-button>
    </template>
  </el-dialog>
</template>
