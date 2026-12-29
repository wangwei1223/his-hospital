<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import type { IpOrder } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useClinic } from '@/views/opd/clinic/useClinic'
import { EXAM_TAG, useExam } from '@/views/exam/useExam'
import { ORDER_TAG, PHARM_TAG, ended, useOrders } from './useOrders'

/** 医嘱表格：成组标记、内容 + 用法两行、状态 / 审核 / 用药提示。医生站、护士校对、药师审核共用。 */
const props = defineProps<{ orders: IpOrder[]; selectable?: (o: IpOrder) => boolean; showType?: boolean; showStop?: boolean; showExec?: boolean }>()
const emit = defineEmits<{ selection: [rows: IpOrder[]]; report: [row: IpOrder] }>()
defineSlots<{ actions?: (p: { row: IpOrder }) => unknown }>()
const { t } = useI18n()
const { enumLabel } = useFormat()
const { statusText } = useExam()
/** 检查检验报告已出（或已签收 / 已检查）时可点开查看。 */
const hasReport = (o: IpOrder) => o.examStatus === 'REPORTED'
const { alertText, ALERT_TAG } = useClinic()
const { content, usage, qtyText, execDept, short, note, groupMark } = useOrders()
const nameOf = (code: string) => props.orders.find((o) => o.itemCode === code)?.itemName
const rowClass = ({ row }: { row: IpOrder }) => (ended(row) ? 'ended' : row.status === 'REJECTED' ? 'rejected' : '')
</script>

<template>
  <el-table :data="orders" size="small" border row-key="id" :row-class-name="rowClass" class="order-table" data-test="order-table"
            @selection-change="(r: IpOrder[]) => emit('selection', r)">
    <el-table-column v-if="selectable" type="selection" width="36" :selectable="selectable" />
    <el-table-column width="26" align="center" class-name="gm">
      <template #default="{ $index }"><span class="gmark">{{ groupMark(orders, $index) }}</span></template>
    </el-table-column>
    <el-table-column v-if="showType" :label="t('ipo.orderType')" width="70">
      <template #default="{ row }"><el-tag size="small" :type="row.orderType === 'LONG' ? 'primary' : 'info'" effect="plain">{{ enumLabel('orderType', row.orderType) }}</el-tag></template>
    </el-table-column>
    <el-table-column :label="t('ipo.startAt')" width="92">
      <template #default="{ row }">{{ short(row.startAt) }}</template>
    </el-table-column>
    <el-table-column :label="t('ipo.content')" min-width="260">
      <template #default="{ row }">
        <div class="c1">
          <el-tag size="small" effect="plain" type="info">{{ enumLabel('orderCategory', row.category) }}</el-tag>
          <span :class="{ herb: row.category === 'HERBAL' }">{{ content(row) }}</span>
          <el-tag v-if="row.skinTest" type="danger" size="small">{{ t('clinic.skinTest') }}</el-tag>
          <el-tag v-if="row.abxLevel && row.abxLevel !== 'NONE'" type="warning" size="small">{{ enumLabel('antibacterial', row.abxLevel) }}</el-tag>
        </div>
        <div v-if="usage(row)" class="c2">{{ usage(row) }}</div>
        <div v-if="row.remark" class="c2">{{ t('common.remarks') }}：{{ row.remark }}</div>
        <div v-if="row.examStatus || row.execDone || row.execPending" class="c2 exec">
          <el-tag v-if="row.examStatus" size="small" effect="plain" :type="EXAM_TAG[row.examStatus] ?? 'info'" :class="{ pointer: hasReport(row) }"
            data-test="exam-status" @click="hasReport(row) && emit('report', row)">
            {{ statusText(row.examStatus, row.examType) }}<template v-if="row.examCritical"> ⚠</template></el-tag>
          <span v-if="row.execDone || row.execPending" data-test="exec-summary">
          {{ t('ipe.orderExecSummary', { done: row.execDone ?? 0, pending: row.execPending ?? 0 }) }}
          <template v-if="row.lastExecAt"> · {{ row.lastExecName }} {{ short(row.lastExecAt) }}</template>
          </span>
        </div>
      </template>
    </el-table-column>
    <el-table-column :label="t('clinic.qty')" width="70">
      <template #default="{ row }">{{ qtyText(row) }}</template>
    </el-table-column>
    <el-table-column v-if="showExec" :label="t('clinic.execDept')" width="96">
      <template #default="{ row }">{{ execDept(row) }}</template>
    </el-table-column>
    <el-table-column :label="t('clinic.doctor')" width="74">
      <template #default="{ row }">{{ row.doctorName }}</template>
    </el-table-column>
    <el-table-column :label="t('clinic.status')" min-width="180">
      <template #default="{ row }">
        <div class="tags">
          <el-tag size="small" :type="ORDER_TAG[row.status as keyof typeof ORDER_TAG]" data-test="order-status">{{ enumLabel('orderStatus', row.status) }}</el-tag>
          <el-tag v-if="row.pharmStatus" size="small" effect="plain" :type="PHARM_TAG[row.pharmStatus]">{{ enumLabel('ipoPharm', row.pharmStatus) }}</el-tag>
          <el-tag v-if="row.pharmPost && row.pharmStatus === 'PENDING'" size="small" effect="plain" type="warning">{{ t('ipo.postReview') }}</el-tag>
          <el-tag v-if="row.revision" size="small" effect="plain">{{ t('ipo.revisionN', { n: row.revision }) }}</el-tag>
          <el-popover v-if="row.alerts.length" trigger="hover" width="380">
            <template #reference><el-tag size="small" type="danger" effect="dark" class="pointer">{{ t('ipo.alertsN', { n: row.alerts.length }) }}</el-tag></template>
            <div v-for="a in (row.alerts as IpOrder['alerts'])" :key="a.key" class="alert">
              <el-tag :type="ALERT_TAG[a.level]" size="small" effect="dark">{{ enumLabel('alertLevel', a.level) }}</el-tag>
              <span>{{ alertText(a, nameOf) }}<template v-if="a.reason"><br><i>{{ t('clinic.doctorReason', { reason: a.reason }) }}</i></template></span>
            </div>
          </el-popover>
        </div>
        <div v-if="note(row)" class="c2 note">{{ note(row) }}</div>
      </template>
    </el-table-column>
    <el-table-column v-if="showStop" :label="t('ipo.stopAt')" width="92">
      <template #default="{ row }">{{ short(row.stopAt) }}</template>
    </el-table-column>
    <el-table-column v-if="$slots.actions" :label="t('common.actions')" width="150" fixed="right">
      <template #default="{ row }"><slot name="actions" :row="row" /></template>
    </el-table-column>
  </el-table>
</template>

<style scoped>
.c1 { display: flex; gap: 6px; align-items: center; flex-wrap: wrap; }
.c2 { font-size: 12px; color: var(--el-text-color-secondary); margin-top: 2px; }
.herb { white-space: normal; }
.note { color: var(--el-color-danger); }
.tags { display: flex; gap: 4px; flex-wrap: wrap; }
.gmark { font-size: 16px; color: var(--el-color-primary); line-height: 1; }
.alert { display: flex; gap: 8px; align-items: flex-start; font-size: 13px; margin: 4px 0; }
.pointer { cursor: pointer; }
.order-table :deep(.ended) { color: var(--el-text-color-placeholder); }
.order-table :deep(.ended .c1 span) { text-decoration: line-through; }
.order-table :deep(.rejected) { background: var(--el-color-danger-light-9); }
.order-table :deep(td.gm .cell) { padding: 0; }
.exec { display: flex; gap: 6px; align-items: center; flex-wrap: wrap; }
</style>
