<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage, type FormInstance } from 'element-plus'
import { authApi } from '@/api'
import { useAuthStore } from '@/stores/auth'
import LangSwitch from '@/components/LangSwitch.vue'

const { t } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const formRef = ref<FormInstance>()
const form = reactive({ oldPassword: '', newPassword: '', confirm: '' })
const saving = ref(false)

const rules = {
  oldPassword: [{ required: true, message: () => t('common.required', { field: t('password.old') }) }],
  newPassword: [{ required: true, message: () => t('common.required', { field: t('password.new') }) }],
  confirm: [{
    validator: (_r: unknown, v: string, cb: (e?: Error) => void) =>
      v === form.newPassword ? cb() : cb(new Error(t('password.mismatch'))),
  }],
}

async function submit() {
  if (!(await formRef.value?.validate().catch(() => false))) return
  saving.value = true
  try {
    await authApi.changePassword(form.oldPassword, form.newPassword)
    ElMessage.success(t('password.changed'))
    await auth.fetchMe()
    router.push('/home')
  } finally {
    saving.value = false
  }
}

async function logout() {
  await auth.logout()
  router.push('/login')
}
</script>

<template>
  <div class="wrap">
    <div class="lang"><LangSwitch /></div>
    <div class="card box">
      <h2>{{ t('password.title') }}</h2>
      <el-alert v-if="auth.me?.mustChangePassword" :title="t('password.mustChange')" type="warning" :closable="false" show-icon />
      <p class="hint">{{ t('password.rule') }}</p>
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @submit.prevent="submit">
        <el-form-item :label="t('password.old')" prop="oldPassword">
          <el-input v-model="form.oldPassword" type="password" show-password autocomplete="current-password" />
        </el-form-item>
        <el-form-item :label="t('password.new')" prop="newPassword">
          <el-input v-model="form.newPassword" type="password" show-password autocomplete="new-password" />
        </el-form-item>
        <el-form-item :label="t('password.confirm')" prop="confirm">
          <el-input v-model="form.confirm" type="password" show-password autocomplete="new-password" />
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="saving">{{ t('common.save') }}</el-button>
        <el-button v-if="!auth.me?.mustChangePassword" @click="router.back()">{{ t('common.back') }}</el-button>
        <el-button v-else link @click="logout">{{ t('layout.logout') }}</el-button>
      </el-form>
    </div>
  </div>
</template>

<style scoped>
.wrap { min-height: 100%; display: flex; align-items: center; justify-content: center; position: relative; }
.lang { position: absolute; top: 20px; right: 28px; }
.box { width: 420px; }
h2 { margin-top: 0; }
</style>
