<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { orgApi } from '@/api'
import type { Institution } from '@/api/types'

const { t } = useI18n()
const form = reactive<Partial<Institution>>({})
const saving = ref(false)
onMounted(async () => Object.assign(form, await orgApi.institution()))
async function save() {
  saving.value = true
  try { await orgApi.updateInstitution(form); ElMessage.success(t('common.saved')) } finally { saving.value = false }
}
</script>

<template>
  <div class="page">
    <div class="card" style="max-width: 720px">
      <el-form :model="form" label-width="140px">
        <el-form-item :label="t('common.code')"><el-input v-model="form.code" disabled /></el-form-item>
        <el-form-item :label="t('org.instName')" required><el-input v-model="form.name" /></el-form-item>
        <el-form-item :label="t('common.nameEn')"><el-input v-model="form.nameEn" /></el-form-item>
        <el-form-item :label="t('org.shortName')"><el-input v-model="form.shortName" /></el-form-item>
        <el-form-item :label="t('org.grade')"><el-input v-model="form.grade" /></el-form-item>
        <el-form-item :label="t('org.hospType')"><el-input v-model="form.hospType" /></el-form-item>
        <el-form-item :label="t('org.ownership')"><el-input v-model="form.ownership" /></el-form-item>
        <el-form-item :label="t('org.address')"><el-input v-model="form.address" /></el-form-item>
        <el-form-item :label="t('org.phone')"><el-input v-model="form.phone" /></el-form-item>
        <el-form-item><el-button type="primary" :loading="saving" @click="save">{{ t('common.save') }}</el-button></el-form-item>
      </el-form>
    </div>
  </div>
</template>
