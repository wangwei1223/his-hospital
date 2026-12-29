<script setup lang="ts">
import { roundCent } from '@/utils/money'
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { billingApi } from '@/api'
import type { SettlementVO } from '@/api/types'
import { money } from './useBilling'

/**
 * 折扣：折扣率不低于参数下限时收费员直接给；更低时需主管当场输入自己的账号口令授权（授权人记入单据和审计），
 * 且不能低于授权下限。折扣率 1 = 取消折扣。
 */
const emit = defineEmits<{ done: [s: SettlementVO] }>()
const { t } = useI18n()

const visible = ref(false)
const busy = ref(false)
const s = ref<SettlementVO>()
const limits = ref({ discountMinRate: 0.9, discountAuthMinRate: 0.5 })
const form = reactive({ rate: 1, reason: '', authUsername: '', authPassword: '' })

const needsAuth = computed(() => form.rate < Number(limits.value.discountMinRate))
const tooLow = computed(() => form.rate < Number(limits.value.discountAuthMinRate))
// 与后端一致：合计 × 折扣率四舍五入到分（DEF-023：4.50 × 0.95 应为 4.28）
const after = computed(() => (s.value ? roundCent(Number(s.value.totalAmount) * form.rate) : 0))

async function open(v: SettlementVO) {
  s.value = v
  limits.value = await billingApi.chargeSettings()
  Object.assign(form, { rate: v.discountRate ? Number(v.discountRate) : 1, reason: v.discountReason ?? '', authUsername: '', authPassword: '' })
  visible.value = true
}

async function submit() {
  if (!s.value) return
  if (form.rate < 1 && !form.reason.trim()) { ElMessage.warning(t('common.required', { field: t('billing.discountReason') })); return }
  if (tooLow.value) { ElMessage.warning(t('billing.discountTooLow', { rate: Number(limits.value.discountAuthMinRate).toFixed(2) })); return }
  if (needsAuth.value && (!form.authUsername.trim() || !form.authPassword)) { ElMessage.warning(t('billing.authRequired')); return }
  busy.value = true
  try {
    const r = await billingApi.discount(s.value.id, {
      rate: form.rate, reason: form.reason.trim() || undefined,
      ...(needsAuth.value ? { authUsername: form.authUsername.trim(), authPassword: form.authPassword } : {}),
    })
    ElMessage.success(t('common.operationDone'))
    visible.value = false
    emit('done', r)
  } finally {
    form.authPassword = ''
    busy.value = false
  }
}

defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" :title="t('billing.discount')" width="520px" :close-on-click-modal="false" @closed="form.authPassword = ''">
    <el-form v-if="s" label-width="160px" @submit.prevent>
      <el-form-item :label="t('billing.total')">{{ money(s.totalAmount) }}</el-form-item>
      <el-form-item :label="t('billing.discountRate')">
        <el-input-number v-model="form.rate" :min="0.01" :max="1" :step="0.05" :precision="2" data-test="discount-rate" />
        <span class="hint">{{ t('billing.discountRateHint') }}</span>
      </el-form-item>
      <el-form-item :label="t('billing.afterDiscount')">
        <b>{{ money(after) }}</b>
        <span class="hint">{{ t('billing.discountAmount') }} {{ money(Number(s.totalAmount) - after) }}</span>
      </el-form-item>
      <el-form-item :label="t('billing.discountReason')" :required="form.rate < 1">
        <el-input v-model="form.reason" maxlength="200" data-test="discount-reason" />
      </el-form-item>
      <el-alert v-if="tooLow" type="error" :closable="false" show-icon :title="t('billing.discountTooLow', { rate: Number(limits.discountAuthMinRate).toFixed(2) })" />
      <template v-else-if="needsAuth">
        <el-alert type="warning" :closable="false" show-icon :title="t('billing.discountAuthHint', { rate: Number(limits.discountMinRate).toFixed(2) })" style="margin-bottom: 12px" />
        <el-form-item :label="t('billing.authUser')" required>
          <el-input v-model="form.authUsername" autocomplete="off" data-test="auth-user" />
        </el-form-item>
        <el-form-item :label="t('billing.authPassword')" required>
          <el-input v-model="form.authPassword" type="password" show-password autocomplete="new-password" data-test="auth-pass" @keyup.enter="submit" />
        </el-form-item>
      </template>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
      <el-button type="primary" :loading="busy" :disabled="tooLow" data-test="discount-ok" @click="submit">{{ t('common.confirm') }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.hint { margin-left: 8px; color: var(--el-text-color-secondary); font-size: 12px; }
</style>
