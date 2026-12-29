<script setup lang="ts">
import { nextTick, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage, type FormInstance } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { useEmgStore } from '@/stores/emg'
import LangSwitch from '@/components/LangSwitch.vue'
import type { LoginResult } from '@/api/types'

const { t } = useI18n()
const auth = useAuthStore()
const emg = useEmgStore()
const router = useRouter()
const route = useRoute()
const form = reactive({ username: '', password: '' })
const formRef = ref<FormInstance>()
const loading = ref(false)
const error = ref('')

// 第二步：双因素认证（口令已通过）
const ticket = ref('')
const code = ref('')
const useRecovery = ref(false)
const codeInput = ref<{ focus: () => void }>()

function go(r: LoginResult) {
  if (r.mustChangePassword) router.push('/change-password')
  else if (r.mustEnrollMfa) router.push('/mfa')
  else router.push((route.query.redirect as string) || '/home')
}

function showError(e: unknown) {
  const err = e as { response?: { status?: number; data?: { message?: string } } }
  error.value = err.response?.data?.message ?? t('error.network')
  if (!err.response) ElMessage.error(error.value)
  return err.response?.status
}

async function submit() {
  if (!(await formRef.value?.validate().catch(() => false))) return
  loading.value = true
  error.value = ''
  try {
    const r = await auth.login(form.username, form.password)
    if (r.mfaRequired) {
      ticket.value = r.mfaTicket!
      code.value = ''
      useRecovery.value = false
      await nextTick()
      codeInput.value?.focus()
    } else go(r)
  } catch (e: unknown) {
    showError(e)
  } finally {
    loading.value = false
    form.password = ''
  }
}

async function submitCode() {
  if (!code.value.trim()) { error.value = t(useRecovery.value ? 'login.recoveryRequired' : 'login.mfaCodeRequired'); return }
  loading.value = true
  error.value = ''
  try {
    go(await auth.loginMfa(ticket.value, code.value.trim()))
  } catch (e: unknown) {
    // 401 = 票据过期或账号被锁：回到第一步（400 = 动态码错误，可再输）
    if (showError(e) === 401) backToPassword(false)
  } finally {
    loading.value = false
    code.value = ''
  }
}

function backToPassword(clearError = true) {
  ticket.value = ''
  code.value = ''
  if (clearError) error.value = ''
}

function toggleRecovery() {
  useRecovery.value = !useRecovery.value
  code.value = ''
  error.value = ''
  nextTick(() => codeInput.value?.focus())
}
</script>

<template>
  <div class="login-bg">
    <div class="lang"><LangSwitch /></div>
    <div class="box">
      <div class="head">
        <el-icon size="36" color="var(--his-primary)"><FirstAidKit /></el-icon>
        <div>
          <div class="welcome">{{ t('login.welcome') }}</div>
          <div class="app">{{ t('app.name') }}</div>
        </div>
      </div>
      <el-alert v-if="emg.emergency" type="warning" :closable="false" show-icon class="emg-alert"
                :title="t('emg.loginBanner', { code: emg.serverCode ?? '' })" />
      <el-form v-if="ticket" size="large" data-test="mfa-form" @submit.prevent="submitCode">
        <div class="mfa-head">
          <el-icon size="20" color="var(--his-primary)"><Lock /></el-icon>
          <span>{{ t(useRecovery ? 'login.recoveryTitle' : 'login.mfaTitle') }}</span>
        </div>
        <p class="hint">{{ t(useRecovery ? 'login.recoveryHint' : 'login.mfaHint') }}</p>
        <el-form-item>
          <el-input ref="codeInput" v-model="code" data-test="mfa-code" :maxlength="useRecovery ? 11 : 6"
                    :placeholder="t(useRecovery ? 'login.recoveryPlaceholder' : 'login.mfaPlaceholder')"
                    :inputmode="useRecovery ? 'text' : 'numeric'" autocomplete="one-time-code" class="code-input" />
        </el-form-item>
        <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon style="margin-bottom: 16px" />
        <el-button type="primary" :loading="loading" style="width: 100%" native-type="submit" data-test="mfa-submit">{{ t('login.verify') }}</el-button>
        <div class="mfa-links">
          <el-button link type="primary" data-test="mfa-toggle" @click="toggleRecovery">{{ t(useRecovery ? 'login.useTotp' : 'login.useRecovery') }}</el-button>
          <el-button link @click="backToPassword()">{{ t('login.backToPassword') }}</el-button>
        </div>
      </el-form>
      <el-form v-else ref="formRef" :model="form" size="large" @submit.prevent="submit">
        <el-form-item prop="username" :rules="{ required: true, message: t('login.usernameRequired') }">
          <el-input v-model="form.username" :placeholder="t('login.username')" prefix-icon="User" autocomplete="username" />
        </el-form-item>
        <el-form-item prop="password" :rules="{ required: true, message: t('login.passwordRequired') }">
          <el-input v-model="form.password" type="password" show-password :placeholder="t('login.password')"
                    prefix-icon="Lock" autocomplete="current-password" />
        </el-form-item>
        <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon style="margin-bottom: 16px" />
        <el-button type="primary" :loading="loading" style="width: 100%" native-type="submit">{{ t('login.submit') }}</el-button>
      </el-form>
      <p class="hint demo">{{ t('login.demoHint') }}</p>
    </div>
  </div>
</template>

<style scoped>
.emg-alert { margin-bottom: 16px; }
.login-bg { min-height: 100%; display: flex; align-items: center; justify-content: center; background: linear-gradient(135deg, #10294a, #1f5fa8); position: relative; }
.lang { position: absolute; top: 20px; right: 28px; color: #fff; }
.box { width: 380px; background: #fff; border-radius: 10px; padding: 36px 32px 24px; box-shadow: 0 12px 40px rgba(0, 0, 0, 0.25); }
.head { display: flex; gap: 12px; align-items: center; margin-bottom: 28px; }
.welcome { color: #8a919f; font-size: 13px; }
.app { font-size: 20px; font-weight: 600; }
.demo { margin-top: 16px; }
.mfa-head { display: flex; align-items: center; gap: 8px; font-size: 16px; font-weight: 600; }
.mfa-links { display: flex; justify-content: space-between; margin-top: 12px; }
.code-input :deep(input) { letter-spacing: 4px; font-family: var(--el-font-family-mono, monospace); text-align: center; font-size: 20px; }
.code-input :deep(input::placeholder) { letter-spacing: normal; font-size: 14px; }
</style>
