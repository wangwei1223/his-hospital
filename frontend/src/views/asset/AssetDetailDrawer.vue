<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { assetApi } from '@/api'
import type { AssetCardDetail } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { ASSET_TAG, REPAIR_TAG, SCRAP_TAG, amt, pct } from './useAsset'

/** 设备卡片详情：基本信息、折旧、变动记录、维修、报废、（设备科一侧）折旧明细。deptSide 走科室接口。 */
const props = defineProps<{ deptSide?: boolean }>()
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const show = ref(false)
const d = ref<AssetCardDetail>()
const tab = ref('moves')
const loading = ref(false)

async function open(id: string) {
  show.value = true
  tab.value = 'moves'
  loading.value = true
  try { d.value = props.deptSide ? await assetApi.deptCard(id) : await assetApi.card(id) } finally { loading.value = false }
}
defineExpose({ open })
</script>

<template>
  <el-drawer v-model="show" :title="t('asset.detailTitle')" size="62%" data-test="asset-detail">
    <div v-loading="loading">
      <template v-if="d">
        <div class="head">
          <b class="no">{{ d.card.assetNo }}</b>
          <span class="nm">{{ ln(d.card) }}</span>
          <el-tag :type="ASSET_TAG[d.card.status]" size="small">{{ enumLabel('assetStatus', d.card.status) }}</el-tag>
          <el-tag v-if="d.card.repairing" type="warning" size="small">{{ t('asset.repairing') }}</el-tag>
          <el-tag v-if="d.card.scrapPending" type="danger" size="small" effect="plain">{{ t('asset.scrapPending') }}</el-tag>
        </div>
        <el-descriptions :column="3" border size="small" class="mb12">
          <el-descriptions-item :label="t('asset.category')">{{ d.card.categoryName }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.model')">{{ d.card.model }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.brand')">{{ d.card.brand }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.serialNo')">{{ d.card.serialNo }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.supplier')">{{ d.card.supplierName }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.invoiceNo')">{{ d.card.invoiceNo }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.useDept')">{{ d.card.useDeptName ?? t('asset.inStore') }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.keeper')">{{ d.card.keeper }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.location')">{{ d.card.location }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.purchaseDate')">{{ d.card.purchaseDate }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.startDate')">{{ d.card.startDate }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.warrantyUntil')">
            {{ d.card.warrantyUntil }}
            <el-tag v-if="d.card.warrantyUntil" :type="d.card.warrantyValid ? 'success' : 'info'" size="small">{{ d.card.warrantyValid ? t('asset.inWarranty') : t('asset.outWarranty') }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('asset.originalValue')"><b>{{ amt(d.card.originalValue) }}</b></el-descriptions-item>
          <el-descriptions-item :label="t('asset.residualRate')">{{ pct(d.card.residualRate) }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.lifeMonths')">{{ d.card.lifeMonths }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.monthlyDep')">{{ amt(d.card.monthlyDep) }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.depProgress')">{{ d.card.depMonths }} / {{ d.card.lifeMonths }}<span v-if="d.card.lastDepPeriod" class="muted">（{{ t('asset.lastDep', { p: d.card.lastDepPeriod }) }}）</span></el-descriptions-item>
          <el-descriptions-item :label="t('asset.accDep')">{{ amt(d.card.accDep) }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.netValue')"><b data-test="asset-detail-net">{{ amt(d.card.netValue) }}</b></el-descriptions-item>
          <el-descriptions-item v-if="d.card.initDepMonths > 0" :label="t('asset.initDep')">{{ t('asset.initDepText', { m: d.card.initDepMonths, a: amt(d.card.initDepAmount), p: d.card.initDepPeriod }) }}</el-descriptions-item>
          <el-descriptions-item :label="t('asset.repairCost')">{{ amt(d.repairCost) }}</el-descriptions-item>
          <el-descriptions-item v-if="d.card.scrapDate" :label="t('asset.scrapDate')">{{ d.card.scrapDate }} · {{ t('asset.scrapNet') }} {{ amt(d.card.scrapNetValue) }}</el-descriptions-item>
          <el-descriptions-item v-if="d.card.remark" :label="t('common.remarks')">{{ d.card.remark }}</el-descriptions-item>
        </el-descriptions>
        <el-tabs v-model="tab">
          <el-tab-pane :label="t('asset.tabMoves') + ` (${d.moves.length})`" name="moves">
            <el-table :data="d.moves" size="small" border max-height="360">
              <el-table-column :label="t('asset.moveDate')" prop="moveDate" width="110" />
              <el-table-column :label="t('asset.moveType')" width="100"><template #default="{ row }">{{ row ? enumLabel('assetMoveType', row.moveType) : '' }}</template></el-table-column>
              <el-table-column :label="t('asset.fromDept')" min-width="120"><template #default="{ row }">{{ row?.fromDeptName }}<span v-if="row?.fromKeeper" class="muted"> {{ row.fromKeeper }}</span></template></el-table-column>
              <el-table-column :label="t('asset.toDept')" min-width="120"><template #default="{ row }">{{ row?.toDeptName }}<span v-if="row?.toKeeper" class="muted"> {{ row.toKeeper }}</span></template></el-table-column>
              <el-table-column :label="t('common.remarks')" prop="remark" min-width="120" show-overflow-tooltip />
              <el-table-column :label="t('asset.operator')" prop="operatorName" width="90" />
              <el-table-column :label="t('asset.recordedAt')" width="160"><template #default="{ row }">{{ dateTime(row?.createdAt) }}</template></el-table-column>
            </el-table>
          </el-tab-pane>
          <el-tab-pane :label="t('asset.tabRepairs') + ` (${d.repairs.length})`" name="repairs">
            <el-table :data="d.repairs" size="small" border max-height="360">
              <el-table-column :label="t('asset.repairNo')" prop="repairNo" width="130" />
              <el-table-column :label="t('common.status')" width="90"><template #default="{ row }"><el-tag v-if="row" :type="REPAIR_TAG[row.status]" size="small">{{ enumLabel('repairStatus', row.status) }}</el-tag></template></el-table-column>
              <el-table-column :label="t('asset.faultDesc')" prop="faultDesc" min-width="160" show-overflow-tooltip />
              <el-table-column :label="t('asset.reportedAt')" width="150"><template #default="{ row }">{{ dateTime(row?.reportedAt) }}</template></el-table-column>
              <el-table-column :label="t('asset.repairMode')" width="100"><template #default="{ row }">{{ row?.repairMode ? enumLabel('repairMode', row.repairMode) : '' }}</template></el-table-column>
              <el-table-column :label="t('asset.cost')" width="90" align="right"><template #default="{ row }">{{ amt(row?.cost) }}</template></el-table-column>
              <el-table-column :label="t('asset.resultDesc')" prop="resultDesc" min-width="140" show-overflow-tooltip />
            </el-table>
          </el-tab-pane>
          <el-tab-pane :label="t('asset.tabScraps') + ` (${d.scraps.length})`" name="scraps">
            <el-table :data="d.scraps" size="small" border max-height="360">
              <el-table-column :label="t('asset.scrapNo')" prop="scrapNo" width="130" />
              <el-table-column :label="t('common.status')" width="90"><template #default="{ row }"><el-tag v-if="row" :type="SCRAP_TAG[row.status]" size="small">{{ enumLabel('scrapStatus', row.status) }}</el-tag></template></el-table-column>
              <el-table-column :label="t('asset.scrapReason')" prop="reason" min-width="160" show-overflow-tooltip />
              <el-table-column :label="t('asset.applicant')" prop="applicantName" width="90" />
              <el-table-column :label="t('asset.reviewer')" prop="reviewerName" width="90" />
              <el-table-column :label="t('asset.reviewRemark')" prop="reviewRemark" min-width="120" show-overflow-tooltip />
            </el-table>
          </el-tab-pane>
          <el-tab-pane v-if="!deptSide" :label="t('asset.tabDeps') + ` (${d.deps.length})`" name="deps">
            <el-table :data="d.deps" size="small" border max-height="360">
              <el-table-column :label="t('asset.period')" prop="period" width="100" />
              <el-table-column :label="t('asset.depAmount')" width="110" align="right"><template #default="{ row }">{{ amt(row?.amount) }}</template></el-table-column>
              <el-table-column :label="t('asset.accDep')" width="130" align="right"><template #default="{ row }">{{ amt(row?.accAfter) }}</template></el-table-column>
              <el-table-column :label="t('asset.netValue')" width="130" align="right"><template #default="{ row }">{{ amt(row?.netAfter) }}</template></el-table-column>
              <el-table-column :label="t('asset.monthNo')" width="100" align="center"><template #default="{ row }">{{ row?.monthNo }}</template></el-table-column>
            </el-table>
          </el-tab-pane>
        </el-tabs>
      </template>
    </div>
  </el-drawer>
</template>

<style scoped>
.head { display: flex; gap: 10px; align-items: center; margin-bottom: 12px; }
.no { font-size: 16px; }
.nm { font-size: 15px; }
.mb12 { margin-bottom: 12px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
