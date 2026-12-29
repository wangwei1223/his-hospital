<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { drugReqApi } from '@/api'
import type { DrugReqDetail, DrugReturnDetail } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { money } from '@/views/ipd/useIpd'
import { ITEM_TAG, REQ_TAG, RET_TAG, nq, useDrugReq } from '@/views/ipd/useDrugReq'
import LotUseText from './LotUseText.vue'

/** 领药单 / 退药单明细（只读），病区与药房共用。 */
const reqId = defineModel<string>('reqId', { default: '' })
const returnId = defineModel<string>('returnId', { default: '' })
const { t } = useI18n()
const { enumLabel } = useFormat()
const { ln } = useLocaleName()
const { printReq, drugText } = useDrugReq()

const req = ref<DrugReqDetail | null>(null)
const ret = ref<DrugReturnDetail | null>(null)
watch(reqId, async (v) => { req.value = v ? await drugReqApi.detail(v) : null })
watch(returnId, async (v) => { ret.value = v ? await drugReqApi.returnDetail(v) : null })
const fmt = (v?: string | null) => (v ? dayjs(v).format('YYYY-MM-DD HH:mm') : '')
const lnn = (n?: string | null, e?: string | null) => ln({ name: n ?? '', nameEn: e ?? undefined })
</script>

<template>
  <el-dialog :model-value="!!reqId && !!req" :title="t('ipr.reqDetail')" width="980px" data-test="req-detail" @close="reqId = ''">
    <template v-if="req">
      <el-descriptions :column="4" size="small" border>
        <el-descriptions-item :label="t('ipr.reqNo')">{{ req.req.reqNo }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipr.kind')">{{ enumLabel('drugReqKind', req.req.kind) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipr.planDate')">{{ req.req.planDate }}</el-descriptions-item>
        <el-descriptions-item :label="t('common.status')">
          <el-tag size="small" :type="REQ_TAG[req.req.status]">{{ enumLabel('drugReqStatus', req.req.status) }}</el-tag></el-descriptions-item>
        <el-descriptions-item :label="t('ipr.ward')">{{ lnn(req.req.wardName, req.req.wardNameEn) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipr.pharmacy')">{{ lnn(req.req.pharmacyName, req.req.pharmacyNameEn) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipr.submitted')">{{ req.req.submittedName }} {{ fmt(req.req.submittedAt) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipr.dispensed')">{{ req.req.dispensedName }} {{ fmt(req.req.dispensedAt) }}{{ req.req.cancelReason ?? '' }}</el-descriptions-item>
      </el-descriptions>
      <el-table :data="req.items" size="small" border max-height="420" style="margin-top: 10px">
        <el-table-column :label="t('ipr.patient')" width="120">
          <template #default="{ row }"><b>{{ row.bedNo }}</b> {{ row.patientName }}</template>
        </el-table-column>
        <el-table-column :label="t('ipr.drug')" min-width="200"><template #default="{ row }">{{ drugText(row) }}</template></el-table-column>
        <el-table-column :label="t('ipr.usage')" min-width="140" prop="usage" />
        <el-table-column :label="t('ipr.reqQty')" width="86" align="right"><template #default="{ row }">{{ nq(row.qty) }}{{ row.unit }}</template></el-table-column>
        <el-table-column v-if="req.items.some((i) => i.lots?.length)" :label="t('pharmacy.batchNo')" min-width="130">
          <template #default="{ row }"><LotUseText :lots="row.lots" :unit="row.unit" /></template>
        </el-table-column>
        <el-table-column :label="t('ipr.returnedQty')" width="80" align="right">
          <template #default="{ row }">{{ Number(row.returnedQty) ? nq(row.returnedQty) + (row.unit ?? '') : '' }}</template></el-table-column>
        <el-table-column :label="t('ipr.amount')" width="86" align="right"><template #default="{ row }">{{ row.amount != null ? money(row.amount) : '' }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="92">
          <template #default="{ row }"><el-tag v-if="row.status" size="small" :type="ITEM_TAG[row.status]">{{ enumLabel('drugReqItemStatus', row.status) }}</el-tag></template>
        </el-table-column>
      </el-table>
    </template>
    <template #footer>
      <el-button v-if="req" @click="printReq(req, false)">{{ t('ipr.printSummary') }}</el-button>
      <el-button v-if="req" @click="printReq(req, true)">{{ t('ipr.printDetail') }}</el-button>
      <el-button type="primary" @click="reqId = ''">{{ t('common.close') }}</el-button>
    </template>
  </el-dialog>

  <el-dialog :model-value="!!returnId && !!ret" :title="t('ipr.returnDetail')" width="860px" data-test="ret-detail" @close="returnId = ''">
    <template v-if="ret">
      <el-descriptions :column="3" size="small" border>
        <el-descriptions-item :label="t('ipr.returnNo')">{{ ret.ret.returnNo }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipr.pharmacy')">{{ lnn(ret.ret.pharmacyName, ret.ret.pharmacyNameEn) }}</el-descriptions-item>
        <el-descriptions-item :label="t('common.status')">
          <el-tag size="small" :type="RET_TAG[ret.ret.status]">{{ enumLabel('drugReturnStatus', ret.ret.status) }}</el-tag></el-descriptions-item>
        <el-descriptions-item :label="t('ipr.submitted')">{{ ret.ret.submittedName }} {{ fmt(ret.ret.submittedAt) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipr.confirmed')">{{ ret.ret.confirmedName }} {{ fmt(ret.ret.confirmedAt) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipr.rejectReason')">{{ ret.ret.rejectReason }}</el-descriptions-item>
      </el-descriptions>
      <el-table :data="ret.items" size="small" border style="margin-top: 10px">
        <el-table-column :label="t('ipr.patient')" width="120"><template #default="{ row }"><b>{{ row.bedNo }}</b> {{ row.patientName }}</template></el-table-column>
        <el-table-column :label="t('ipr.drug')" min-width="200"><template #default="{ row }">{{ drugText(row) }}</template></el-table-column>
        <el-table-column :label="t('ipr.returnQty')" width="90" align="right"><template #default="{ row }">{{ nq(row.qty) }}{{ row.unit }}</template></el-table-column>
        <el-table-column :label="t('ipr.amount')" width="90" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
        <el-table-column :label="t('ipr.returnReason')" min-width="140" prop="reason" />
        <el-table-column v-if="ret.items.some((i) => i.lots?.length)" :label="t('pharmacy.dispensedLots')" min-width="140">
          <template #default="{ row }"><LotUseText :lots="row.lots" :unit="row.unit" /></template>
        </el-table-column>
      </el-table>
    </template>
    <template #footer><el-button type="primary" @click="returnId = ''">{{ t('common.close') }}</el-button></template>
  </el-dialog>
</template>
