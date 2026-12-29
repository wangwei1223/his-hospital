<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { refundApi } from '@/api'
import type { ChargeRowVO, RefundRequest, SettlementVO } from '@/api/types'
import { money } from './useBilling'

/** 退费申请：勾选要退的已缴费项目、填写原因，提交财务审批。有进行中申请的项目不能再选。 */
const emit = defineEmits<{ done: [r: RefundRequest] }>()
const { t } = useI18n()

const visible = ref(false)
const busy = ref(false)
const s = ref<SettlementVO>()
const locked = ref(new Set<string>())
const picked = ref<ChargeRowVO[]>([])
const reason = ref('')
const table = ref<{ toggleAllSelection: () => void }>()

const rows = computed(() => (s.value?.charges ?? []).filter((c) => c.status === 'PAID'))
const amount = computed(() => picked.value.reduce((a, c) => a + Number(c.amount), 0))
const selectable = (c: ChargeRowVO) => !locked.value.has(c.id)

async function open(v: SettlementVO, open: RefundRequest[] = []) {
  s.value = v
  locked.value = new Set(open.filter((r) => r.status === 'PENDING' || r.status === 'APPROVED').flatMap((r) => r.items.map((i) => i.chargeId)))
  picked.value = []
  reason.value = ''
  visible.value = true
}

async function submit() {
  if (!s.value) return
  if (!picked.value.length) { ElMessage.warning(t('billing.selectRefundItems')); return }
  if (!reason.value.trim()) { ElMessage.warning(t('common.required', { field: t('billing.refundReason') })); return }
  busy.value = true
  try {
    const r = await refundApi.apply({ settlementId: s.value.id, chargeIds: picked.value.map((c) => c.id), reason: reason.value.trim() })
    ElMessage.success(t('billing.refundApplied', { no: r.requestNo }))
    visible.value = false
    emit('done', r)
  } finally { busy.value = false }
}

defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" :title="t('billing.refundApply')" width="680px" :close-on-click-modal="false">
    <template v-if="s">
      <div class="sub">{{ t('billing.settleNo') }} {{ s.settleNo }}<span v-if="Number(s.discountAmount) > 0"> · {{ t('billing.refundDiscountHint') }}</span></div>
      <el-table ref="table" :data="rows" size="small" border max-height="320" data-test="refund-items" @selection-change="(v: ChargeRowVO[]) => (picked = v)">
        <el-table-column type="selection" width="40" :selectable="selectable" />
        <el-table-column :label="t('billing.item')" min-width="180">
          <template #default="{ row }">{{ row.itemName }} <span class="hint">{{ row.spec }}</span>
            <el-tag v-if="locked.has(row.id)" size="small" type="warning">{{ t('billing.refundInProgress') }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('billing.qty')" width="80" align="right"><template #default="{ row }">{{ row.qty }} {{ row.unit }}</template></el-table-column>
        <el-table-column :label="t('billing.amount')" width="90" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
      </el-table>
      <el-form label-width="90px" style="margin-top: 12px" @submit.prevent>
        <el-form-item :label="t('billing.refundAmount')"><b>{{ money(amount) }}</b><span class="hint">{{ t('billing.refundAmountHint') }}</span></el-form-item>
        <el-form-item :label="t('billing.refundReason')" required><el-input v-model="reason" maxlength="200" data-test="refund-reason" /></el-form-item>
      </el-form>
    </template>
    <template #footer>
      <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
      <el-button type="primary" :loading="busy" data-test="refund-submit" @click="submit">{{ t('billing.submitApply') }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.sub { margin-bottom: 8px; color: var(--el-text-color-secondary); }
.hint { margin-left: 6px; color: var(--el-text-color-secondary); font-size: 12px; }
</style>
