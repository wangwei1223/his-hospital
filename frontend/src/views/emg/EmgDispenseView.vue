<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { emgApi } from '@/api'
import type { EmgBill, EmgOptions } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'
import { useAuthStore } from '@/stores/auth'

/**
 * 应急发药（EMG-02）：按收费单发药，只记录在应急服务器上；回传入账时由主系统按批次先进先出补扣药房库存（EMG_DISPENSE）。
 * 只能为自己可操作的药房发药。
 */
const { t } = useI18n()
const { ln } = useLocaleName()
const { dateTime } = useFormat()
const auth = useAuthStore()

const opts = ref<EmgOptions>()
const pharmacyId = ref('')
const mode = ref<'PENDING' | 'DONE'>('PENDING')
const keyword = ref('')
const bills = ref<EmgBill[]>([])
const current = ref<EmgBill | null>(null)
const busy = ref(false)

const pharmacies = computed(() => (opts.value?.pharmacies ?? []).filter((p) => auth.me?.scopeDeptIds.includes(p.id)))
const lines = computed(() => (current.value?.items ?? []).filter((i) => i.kind === 'DRUG' && i.pharmacyId === pharmacyId.value))
const pendingHere = computed(() => lines.value.some((i) => !i.dispensed))

onMounted(async () => {
  opts.value = await emgApi.options()
  pharmacyId.value = pharmacies.value[0]?.id ?? ''
})
watch([pharmacyId, mode], load)

async function load() {
  current.value = null
  if (!pharmacyId.value) { bills.value = []; return }
  const list = await emgApi.bills({ pharmacyId: pharmacyId.value, status: 'PAID', keyword: keyword.value.trim() || undefined })
  bills.value = list.filter((b) => (b.items ?? []).some((i) => i.kind === 'DRUG' && i.pharmacyId === pharmacyId.value && (mode.value === 'PENDING' ? !i.dispensed : i.dispensed)))
}
async function open(b: EmgBill) { current.value = await emgApi.bill(b.id) }

async function dispense() {
  if (!current.value) return
  busy.value = true
  try {
    const b = await emgApi.dispense(current.value.id, pharmacyId.value)
    ElMessage.success(t('emg.dispensed', { billNo: b.billNo }))
    if (b.warnings?.length) ElMessage.warning(t('emg.stockWarned', { n: b.warnings.length }))
    await load()
  } finally { busy.value = false }
}
</script>

<template>
  <div class="page">
    <div class="card">
      <el-form inline class="bar" @submit.prevent="load">
        <el-form-item :label="t('emg.f.pharmacy')">
          <el-select v-model="pharmacyId" style="width: 160px" data-test="emg-disp-pharm">
            <el-option v-for="p in pharmacies" :key="p.id" :value="p.id" :label="ln(p)" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-radio-group v-model="mode" data-test="emg-disp-mode">
            <el-radio-button value="PENDING">{{ t('emg.dispStatus.PENDING') }}</el-radio-button>
            <el-radio-button value="DONE">{{ t('emg.dispStatus.DONE') }}</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item><el-input v-model="keyword" clearable :placeholder="t('emg.billKwHint')" style="width: 180px" data-test="emg-disp-kw" /></el-form-item>
        <el-form-item><el-button type="primary" native-type="submit">{{ t('common.search') }}</el-button></el-form-item>
      </el-form>
      <el-empty v-if="!pharmacies.length" :description="t('emg.noPharmacyScope')" />
      <div v-else class="split">
        <el-table :data="bills" size="small" highlight-current-row max-height="520" class="list" data-test="emg-disp-bills" @row-click="open">
          <el-table-column prop="billNo" :label="t('emg.f.billNo')" width="130" />
          <el-table-column prop="patientName" :label="t('emg.f.name')" width="90" />
          <el-table-column :label="t('emg.f.paidAt')" width="150"><template #default="{ row }">{{ dateTime(row.paidAt) }}</template></el-table-column>
        </el-table>
        <div class="detail">
          <el-empty v-if="!current" :description="t('emg.pickBill')" />
          <template v-else>
            <el-descriptions :column="3" border size="small">
              <el-descriptions-item :label="t('emg.f.billNo')">{{ current.billNo }}</el-descriptions-item>
              <el-descriptions-item :label="t('emg.f.name')">{{ current.patientName }}</el-descriptions-item>
              <el-descriptions-item :label="t('emg.f.dept')">{{ current.deptName ? ln({ name: current.deptName, nameEn: current.deptNameEn }) : '' }}</el-descriptions-item>
            </el-descriptions>
            <el-table :data="lines" size="small" class="lines" data-test="emg-disp-lines">
              <el-table-column :label="t('emg.f.item')" min-width="160"><template #default="{ row }">{{ ln(row) }} <span class="muted">{{ row.spec }}</span></template></el-table-column>
              <el-table-column :label="t('emg.f.qty')" width="100"><template #default="{ row }">{{ row.qty }} {{ row.unit }}</template></el-table-column>
              <el-table-column :label="t('common.status')" width="200">
                <template #default="{ row }">
                  <el-tag v-if="row.dispensed" size="small" type="success">{{ t('emg.dispensedBy', { name: row.dispensedByName ?? '', at: dateTime(row.dispensedAt) }) }}</el-tag>
                  <el-tag v-else size="small" type="warning">{{ t('emg.dispStatus.PENDING') }}</el-tag>
                </template>
              </el-table-column>
            </el-table>
            <div class="ops">
              <el-button v-if="pendingHere" type="primary" :loading="busy" data-test="emg-disp-do" @click="dispense">{{ t('emg.doDispense') }}</el-button>
              <span class="muted">{{ t('emg.dispenseNote') }}</span>
            </div>
          </template>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.split { display: flex; gap: 12px; }
.list { width: 390px; flex: none; }
.detail { flex: 1; min-width: 0; }
.lines { margin-top: 10px; }
.ops { margin-top: 12px; display: flex; gap: 12px; align-items: center; }
.muted { color: #909399; font-size: 12px; }
</style>
