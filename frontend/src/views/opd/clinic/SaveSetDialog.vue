<script setup lang="ts">
import { computed, reactive } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { clinicApi } from '@/api'
import { useAuthStore } from '@/stores/auth'
import { useFormat } from '@/composables/useFormat'

/** 把当前处方 / 申请存为组套。科室、全院组套需要"维护共享组套"权限。 */
const { t } = useI18n()
const { enumLabel } = useFormat()
const auth = useAuthStore()
const scopes = computed(() => (auth.has('opd:orderset:shared') ? ['PERSONAL', 'DEPT', 'HOSPITAL'] : ['PERSONAL']))
const dlg = reactive({ show: false, kind: '', content: '', name: '', scope: 'PERSONAL', busy: false })

function open(kind: string, content: string) {
  Object.assign(dlg, { show: true, kind, content, name: '', scope: 'PERSONAL' })
}
defineExpose({ open })

async function save() {
  if (!dlg.name.trim()) return ElMessage.warning(t('common.required', { field: t('clinic.setName') }))
  dlg.busy = true
  try {
    await clinicApi.saveOrderSet(undefined, { kind: dlg.kind, name: dlg.name.trim(), scope: dlg.scope, content: dlg.content })
    ElMessage.success(t('clinic.setSaved'))
    dlg.show = false
  } finally { dlg.busy = false }
}
</script>

<template>
  <el-dialog v-model="dlg.show" :title="t('clinic.saveAsSet')" width="420px" append-to-body data-test="save-set">
    <el-form label-width="90px">
      <el-form-item :label="t('clinic.setName')" required><el-input v-model="dlg.name" maxlength="50" data-test="set-name" /></el-form-item>
      <el-form-item :label="t('clinic.setScope')">
        <el-radio-group v-model="dlg.scope">
          <el-radio v-for="s in scopes" :key="s" :value="s">{{ enumLabel('orderSetScope', s) }}</el-radio>
        </el-radio-group>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dlg.show = false">{{ t('common.cancel') }}</el-button>
      <el-button type="primary" :loading="dlg.busy" data-test="set-save" @click="save">{{ t('common.save') }}</el-button>
    </template>
  </el-dialog>
</template>
