<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage } from 'element-plus'
import { feeApi, ipdApi } from '@/api'
import type { Admission, Dept } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import FeePanel from './FeePanel.vue'
import { money } from './useIpd'
import { useFees } from './useFees'

/** 病区记账（IPD-08）：左侧病区患者（在院、已出院待结算）及余额，右侧费用明细、补记账、冲账；批量打印一日清单。 */
const { t } = useI18n()
const { dictLabel, age, enumLabel } = useFormat()
const { ln } = useLocaleName()
const dict = useDictStore()
const auth = useAuthStore()
const { printDailyLists } = useFees()

const KEY = 'his.ipd.ward'
const wards = ref<Dept[]>([])
const wardId = ref('')
const patients = ref<Admission[]>([])
const current = ref<Admission | null>(null)
const keyword = ref('')
const panel = ref<InstanceType<typeof FeePanel>>()

async function load() {
  if (!wardId.value) return
  patients.value = await feeApi.patients(wardId.value)
  if (current.value) current.value = patients.value.find((p) => p.id === current.value!.id) ?? null
  if (!current.value) current.value = patients.value[0] ?? null
}
watch(wardId, (v) => { localStorage.setItem(KEY, v); current.value = null; load() })
const shown = computed(() => patients.value.filter((p) => !keyword.value || p.patientName.includes(keyword.value) || (p.bedNo ?? '') === keyword.value))

// 批量打印一日清单
const listDate = ref(dayjs().subtract(1, 'day').format('YYYY-MM-DD'))
const printing = ref(false)
async function printWard() {
  printing.value = true
  try {
    const lists = await feeApi.dailyList({ wardId: wardId.value, date: listDate.value })
    if (!lists.length) { ElMessage.warning(t('ipc.noList')); return }
    await printDailyLists(lists)
    ElMessage.success(t('ipc.printedN', { n: lists.length }))
  } finally { printing.value = false }
}

onMounted(async () => {
  dict.load(['GENDER', 'FEE_CATEGORY'])
  const all = await ipdApi.wards()
  const scope = auth.me?.scopeDeptIds ?? []
  wards.value = scope.length ? all.filter((w) => scope.includes(w.id!)) : all
  const saved = localStorage.getItem(KEY)
  wardId.value = wards.value.find((w) => w.id === saved)?.id ?? wards.value[0]?.id ?? ''
})
</script>

<template>
  <div class="page fees">
    <div class="card side">
      <el-select v-model="wardId" size="small" data-test="ward-select">
        <el-option v-for="w in wards" :key="w.id" :value="w.id!" :label="ln(w)" />
      </el-select>
      <el-input v-model="keyword" size="small" :placeholder="t('nur.searchPh')" clearable />
      <div class="batch">
        <el-date-picker v-model="listDate" type="date" value-format="YYYY-MM-DD" size="small" :clearable="false" style="width: 118px" data-test="ward-list-date" />
        <el-button size="small" type="primary" plain :loading="printing" data-test="ward-print" @click="printWard">{{ t('ipc.printWard') }}</el-button>
      </div>
      <div class="plist">
        <div v-for="p in shown" :key="p.id" :class="['pitem', { on: current?.id === p.id }]" :data-test="`fee-${p.admissionNo}`" @click="current = p">
          <b class="bno">{{ p.bedNo ?? '-' }}</b>
          <div class="pinfo">
            <b>{{ p.patientName }} <el-tag v-if="p.status !== 'IN_WARD'" size="small" type="info">{{ enumLabel('admissionStatus', p.status) }}</el-tag></b>
            <span class="hint">{{ dictLabel('GENDER', p.genderCode) }} {{ age(p.age) }}</span>
            <span :class="['bal', { low: p.lowBalance }]">{{ t('ipd.balance') }} {{ money(p.balance) }}</span>
          </div>
        </div>
        <el-empty v-if="!shown.length" :image-size="60" :description="t('ipc.noPatients')" />
      </div>
    </div>
    <div class="card main">
      <template v-if="current">
        <div class="phead">
          <b class="bno">{{ current.bedNo }}</b> <b>{{ current.patientName }}</b>
          <span class="hint">{{ dictLabel('GENDER', current.genderCode) }} {{ age(current.age) }} · {{ current.admissionNo }} · {{ enumLabel('settleType', current.settleType) }}
            · {{ t('ipd.days') }} {{ current.days }} · {{ current.diagName }}</span>
          <el-tag v-if="current.nursingLevelName" size="small" effect="plain">{{ ln({ name: current.nursingLevelName, nameEn: current.nursingLevelNameEn ?? undefined }) }}</el-tag>
        </div>
        <FeePanel ref="panel" :admission-id="current.id" editable @changed="load" />
      </template>
      <el-empty v-else :description="t('nur.pickPatient')" />
    </div>
  </div>
</template>

<style scoped>
.fees { display: flex; gap: 12px; align-items: flex-start; }
.side { width: 240px; flex-shrink: 0; display: flex; flex-direction: column; gap: 8px; }
.main { flex: 1; min-width: 0; }
.batch { display: flex; gap: 6px; }
.plist { max-height: calc(100vh - 280px); overflow: auto; }
.pitem { display: flex; gap: 10px; align-items: center; padding: 6px 8px; border-radius: 6px; cursor: pointer; }
.pitem:hover { background: var(--el-fill-color-light); }
.pitem.on { background: var(--el-color-primary-light-9); }
.pinfo { display: flex; flex-direction: column; }
.bal { font-size: 12px; color: var(--el-text-color-secondary); }
.bal.low { color: var(--el-color-danger); }
.bno { color: var(--el-color-primary); font-size: 16px; min-width: 24px; }
.phead { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 10px; }
</style>
