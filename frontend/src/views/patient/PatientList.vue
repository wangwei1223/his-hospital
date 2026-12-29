<script setup lang="ts">
import { useScanner } from '@/agent/useScanner'
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { patientApi } from '@/api'
import type { Patient } from '@/api/types'
import { useDictStore } from '@/stores/dict'
import { useFormat } from '@/composables/useFormat'
import PatientFormDialog from './PatientFormDialog.vue'
import PatientDetailDrawer from './PatientDetailDrawer.vue'
import PatientMergeDialog from './PatientMergeDialog.vue'

const { t } = useI18n()
const dict = useDictStore()
const { date, age, dictLabel } = useFormat()
const q = reactive({ keyword: '', page: 1, size: 20 })
const rows = ref<Patient[]>([])
const total = ref(0)
const loading = ref(false)
const formDialog = ref<InstanceType<typeof PatientFormDialog>>()
const detail = ref<InstanceType<typeof PatientDetailDrawer>>()
const mergeDialog = ref<InstanceType<typeof PatientMergeDialog>>()

async function load() {
  loading.value = true
  try {
    const r = await patientApi.search(q)
    rows.value = r.records
    total.value = r.total
  } finally {
    loading.value = false
  }
}
function search() { q.page = 1; load() }
/** 扫患者条码标签（或就诊卡）直接查找。 */
useScanner((code) => { q.keyword = code; search() })
onMounted(() => { dict.load(['GENDER', 'INSURANCE_TYPE']); load() })
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-input v-model="q.keyword" :placeholder="t('patient.searchPlaceholder')" clearable style="width: 360px"
                  prefix-icon="Search" @keyup.enter="search" @clear="search" />
        <el-button type="primary" @click="search">{{ t('common.search') }}</el-button>
        <span class="spacer" />
        <el-button v-perm="'patient:merge'" @click="mergeDialog?.open()">{{ t('patient.merge') }}</el-button>
        <el-button v-perm="'patient:edit'" type="primary" icon="Plus" @click="formDialog?.open()">{{ t('patient.new') }}</el-button>
      </div>
      <el-table v-loading="loading" :data="rows" stripe border @row-dblclick="(r: Patient) => detail?.open(r.id)">
        <el-table-column :label="t('patient.patientNo')" prop="patientNo" width="120" class-name="mono" />
        <el-table-column :label="t('patient.name')" min-width="120">
          <template #default="{ row }">
            <el-link type="primary" @click="detail?.open(row.id)">{{ row.name }}</el-link>
            <el-tag v-if="row.allergy" type="danger" size="small" style="margin-left: 6px">{{ t('patient.allergy') }}</el-tag>
            <el-tag v-if="row.temporary" type="warning" size="small" style="margin-left: 6px">{{ t('patient.temporary') }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('patient.sex')" width="80">
          <template #default="{ row }">{{ dictLabel('GENDER', row.genderCode) }}</template>
        </el-table-column>
        <el-table-column :label="t('patient.age')" width="90">
          <template #default="{ row }">{{ age(row.age) }}</template>
        </el-table-column>
        <el-table-column :label="t('patient.birthDate')" width="120">
          <template #default="{ row }">{{ date(row.birthDate) }}</template>
        </el-table-column>
        <el-table-column :label="t('patient.idNo')" prop="idNoMasked" width="190" class-name="mono" />
        <el-table-column :label="t('patient.phone')" prop="phoneMasked" width="140" class-name="mono" />
        <el-table-column :label="t('patient.insuranceType')" min-width="140">
          <template #default="{ row }">{{ dictLabel('INSURANCE_TYPE', row.insuranceType) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" width="140" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="detail?.open(row.id)">{{ t('common.detail') }}</el-button>
            <el-button v-perm="'patient:edit'" link type="primary" @click="formDialog?.open(row.id)">{{ t('common.edit') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" :total="total"
                       layout="total, sizes, prev, pager, next" @change="load" />
      </div>
    </div>
    <PatientFormDialog ref="formDialog" @saved="() => load()" @use-existing="(id: string) => detail?.open(id)" />
    <PatientDetailDrawer ref="detail" @edit="(id: string) => formDialog?.open(id)" />
    <PatientMergeDialog ref="mergeDialog" @merged="load" />
  </div>
</template>
