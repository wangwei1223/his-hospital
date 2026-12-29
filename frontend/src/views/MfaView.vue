<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import QRCode from 'qrcode'
import { authApi } from '@/api'
import type { MfaSetup, MfaStatus } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { useFormat } from '@/composables/useFormat'
import LangSwitch from '@/components/LangSwitch.vue'

/** 双因素认证：绑定手机认证器（TOTP）、换绑、重新生成恢复码。三员账号须启用时登录后强制进入本页。 */
const { t } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const { dateTime } = useFormat()

const status = ref<MfaStatus | null>(null)
const forced = computed(() => !!auth.me?.mustEnrollMfa)
type Step = 'status' | 'password' | 'scan' | 'codes' | 'regen'
const step = ref<Step>('status')
const busy = ref(false)
const password = ref('')
const setup = ref<MfaSetup | null>(null)
const qr = ref('')
const code = ref('')
const codes = ref<string[]>([])
const saved = ref(false)

const groupedSecret = computed(() => (setup.value?.secret ?? '').replace(/(.{4})/g, '$1 ').trim())

async function load() {
  status.value = await authApi.mfaStatus()
  if (forced.value && !status.value.enabled) step.value = 'password'
}

async function startSetup() {
  if (!password.value) return
  busy.value = true
  try {
    setup.value = await authApi.mfaSetup(password.value)
    qr.value = await QRCode.toDataURL(setup.value.uri, { width: 200, margin: 1 })
    code.value = ''
    step.value = 'scan'
  } finally {
    busy.value = false
    password.value = ''
  }
}

async function enable() {
  if (!/^\d{6}$/.test(code.value.trim())) { ElMessage.warning(t('mfa.codeFormat')); return }
  busy.value = true
  try {
    codes.value = (await authApi.mfaEnable(code.value.trim())).codes
    saved.value = false
    step.value = 'codes'
    setup.value = null
    qr.value = ''
  } finally {
    busy.value = false
    code.value = ''
  }
}

async function regenerate() {
  if (!/^\d{6}$/.test(code.value.trim())) { ElMessage.warning(t('mfa.codeFormat')); return }
  busy.value = true
  try {
    codes.value = (await authApi.mfaRecovery(code.value.trim())).codes
    saved.value = false
    step.value = 'codes'
  } finally {
    busy.value = false
    code.value = ''
  }
}

async function copyCodes() {
  try {
    await navigator.clipboard.writeText(codes.value.join('\n'))
    ElMessage.success(t('mfa.copied'))
  } catch {
    ElMessage.warning(t('mfa.copyFailed'))
  }
}

function printCodes() {
  const w = window.open('', '_blank', 'width=420,height=560')
  if (!w) return
  const doc = w.document
  doc.title = t('mfa.recoveryTitle')
  const h = doc.createElement('h3')
  h.textContent = `${t('mfa.recoveryTitle')} · ${auth.me?.username ?? ''}`
  doc.body.appendChild(h)
  const pre = doc.createElement('pre')
  pre.style.fontSize = '18px'
  pre.textContent = codes.value.join('\n')
  doc.body.appendChild(pre)
  const p = doc.createElement('p')
  p.textContent = t('mfa.recoveryHint')
  doc.body.appendChild(p)
  w.print()
}

async function finish() {
  codes.value = []
  if (forced.value) {
    await auth.fetchMe()
    router.push('/home')
    return
  }
  step.value = 'status'
  await load()
}

function cancel() {
  setup.value = null
  qr.value = ''
  code.value = ''
  password.value = ''
  step.value = 'status'
}

async function logout() {
  await auth.logout()
  router.push('/login')
}

onMounted(load)
</script>

<template>
  <div class="wrap">
    <div class="lang"><LangSwitch /></div>
    <div class="card box" data-test="mfa-page">
      <h2>{{ t('mfa.title') }}</h2>
      <el-alert v-if="forced" :title="t('mfa.forced')" type="warning" :closable="false" show-icon class="gap" />
      <p class="hint">{{ t('mfa.intro') }}</p>

      <!-- 当前状态 -->
      <template v-if="step === 'status' && status">
        <el-descriptions :column="1" border size="small" class="gap">
          <el-descriptions-item :label="t('mfa.state')">
            <el-tag :type="status.enabled ? 'success' : status.required ? 'danger' : 'info'" data-test="mfa-state">
              {{ status.enabled ? t('mfa.enabled') : t('mfa.disabled') }}
            </el-tag>
            <span v-if="status.required" class="hint inline">{{ t('mfa.requiredByPolicy') }}</span>
          </el-descriptions-item>
          <el-descriptions-item v-if="status.enabled" :label="t('mfa.enabledAt')">{{ dateTime(status.enabledAt) }}</el-descriptions-item>
          <el-descriptions-item v-if="status.enabled" :label="t('mfa.recoveryLeft')">
            <span :class="{ warn: status.recoveryLeft <= 2 }">{{ status.recoveryLeft }}</span>
          </el-descriptions-item>
        </el-descriptions>
        <el-button type="primary" data-test="mfa-start" @click="step = 'password'">{{ status.enabled ? t('mfa.rebind') : t('mfa.bind') }}</el-button>
        <el-button v-if="status.enabled" data-test="mfa-regen" @click="step = 'regen'">{{ t('mfa.regenerate') }}</el-button>
        <el-button @click="router.back()">{{ t('common.back') }}</el-button>
      </template>

      <!-- 1. 再次输入登录口令 -->
      <el-form v-else-if="step === 'password'" label-position="top" @submit.prevent="startSetup">
        <el-form-item :label="t('mfa.confirmPassword')">
          <el-input v-model="password" type="password" show-password autocomplete="current-password" data-test="mfa-password" />
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="busy" :disabled="!password" data-test="mfa-next">{{ t('mfa.next') }}</el-button>
        <el-button v-if="!forced" @click="cancel">{{ t('common.cancel') }}</el-button>
        <el-button v-else link @click="logout">{{ t('layout.logout') }}</el-button>
      </el-form>

      <!-- 2. 扫码并输入动态码 -->
      <el-form v-else-if="step === 'scan' && setup" label-position="top" @submit.prevent="enable">
        <ol class="steps">
          <li>{{ t('mfa.step1') }}</li>
          <li>{{ t('mfa.step2') }}</li>
          <li>{{ t('mfa.step3') }}</li>
        </ol>
        <div class="qr-row">
          <img :src="qr" alt="QR" class="qr" data-test="mfa-qr" />
          <div class="manual">
            <div class="hint">{{ t('mfa.manual') }}</div>
            <div class="kv"><span>{{ t('mfa.account') }}</span><b>{{ setup.account }}</b></div>
            <div class="kv"><span>{{ t('mfa.issuer') }}</span><b>{{ setup.issuer }}</b></div>
            <div class="kv"><span>{{ t('mfa.secret') }}</span></div>
            <code class="secret" data-test="mfa-secret">{{ groupedSecret }}</code>
            <div class="hint">{{ t('mfa.algo') }}</div>
          </div>
        </div>
        <el-form-item :label="t('mfa.code')">
          <el-input v-model="code" maxlength="6" inputmode="numeric" autocomplete="one-time-code" class="code-input" data-test="mfa-enable-code" />
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="busy" data-test="mfa-enable">{{ t('mfa.enable') }}</el-button>
        <el-button v-if="!forced" @click="cancel">{{ t('common.cancel') }}</el-button>
        <el-button v-else link @click="logout">{{ t('layout.logout') }}</el-button>
      </el-form>

      <!-- 重新生成恢复码：输入当前动态码 -->
      <el-form v-else-if="step === 'regen'" label-position="top" @submit.prevent="regenerate">
        <el-alert :title="t('mfa.regenWarn')" type="warning" :closable="false" show-icon class="gap" />
        <el-form-item :label="t('mfa.code')">
          <el-input v-model="code" maxlength="6" inputmode="numeric" autocomplete="one-time-code" class="code-input" data-test="mfa-regen-code" />
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="busy" data-test="mfa-regen-submit">{{ t('mfa.regenerate') }}</el-button>
        <el-button @click="cancel">{{ t('common.cancel') }}</el-button>
      </el-form>

      <!-- 3. 恢复码（只显示一次） -->
      <template v-else-if="step === 'codes'">
        <el-alert :title="t('mfa.recoveryTitle')" :description="t('mfa.recoveryHint')" type="success" :closable="false" show-icon class="gap" />
        <div class="codes" data-test="mfa-codes">
          <code v-for="c in codes" :key="c">{{ c }}</code>
        </div>
        <div class="gap">
          <el-button icon="CopyDocument" @click="copyCodes">{{ t('mfa.copy') }}</el-button>
          <el-button icon="Printer" @click="printCodes">{{ t('common.print') }}</el-button>
        </div>
        <el-checkbox v-model="saved" data-test="mfa-saved">{{ t('mfa.saved') }}</el-checkbox>
        <div class="gap">
          <el-button type="primary" :disabled="!saved" data-test="mfa-finish" @click="finish">{{ t('mfa.finish') }}</el-button>
        </div>
      </template>
    </div>
  </div>
</template>

<style scoped>
.wrap { min-height: 100%; display: flex; align-items: center; justify-content: center; position: relative; padding: 24px 0; }
.lang { position: absolute; top: 20px; right: 28px; }
.box { width: 560px; }
h2 { margin-top: 0; }
.gap { margin: 12px 0; }
.inline { margin-left: 8px; }
.warn { color: var(--el-color-danger); font-weight: 600; }
.steps { padding-left: 20px; line-height: 1.8; margin: 8px 0 12px; }
.qr-row { display: flex; gap: 20px; align-items: flex-start; margin-bottom: 12px; }
.qr { width: 200px; height: 200px; border: 1px solid var(--el-border-color); border-radius: 6px; }
.manual { flex: 1; min-width: 0; }
.kv { display: flex; gap: 8px; margin: 4px 0; font-size: 13px; }
.kv span { color: var(--el-text-color-secondary); min-width: 64px; }
.secret { display: block; font-size: 15px; letter-spacing: 1px; background: var(--el-fill-color-light); padding: 6px 8px; border-radius: 4px; word-break: break-all; margin: 4px 0 8px; }
.codes { display: grid; grid-template-columns: repeat(2, 1fr); gap: 8px; margin: 12px 0; }
.codes code { font-size: 16px; letter-spacing: 1px; background: var(--el-fill-color-light); padding: 6px 10px; border-radius: 4px; text-align: center; }
.code-input { max-width: 200px; }
.code-input :deep(input) { letter-spacing: 4px; text-align: center; font-size: 18px; }
.code-input :deep(input::placeholder) { letter-spacing: normal; font-size: 14px; }
</style>
