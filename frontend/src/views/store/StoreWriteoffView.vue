<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { storeApi } from '@/api'
import type { StoreXDoc } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { useDictStore } from '@/stores/dict'
import XDocDialog from './XDocDialog.vue'
import { XDOC_TAG, money, useStores } from './useStore'

/** 退供应商、报损：按批次出账，制单 + 审核两步，审核后扣减库房批次。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const dict = useDictStore()
const canEdit = computed(() => auth.has('store:writeoff:edit'))
const canReview = computed(() => auth.has('store:writeoff:review'))
const { list: stores, current, kind, kinds, load: loadStores } = useStores()

const tab = ref<'SRET' | 'LOSS'>('SRET')
const q = reactive({ status: '', keyword: '', range: [] as string[], page: 1, size: 20 })
const rows = ref<StoreXDoc[]>([])
const total = ref(0)
const loading = ref(false)
const reasonLabel = (code?: string | null) => {
  const i = (dict.items.STO_LOSS_REASON ?? []).find((r) => r.itemCode === code)
  return i ? ln(i) : (code ?? '')
}

async function load() {
  if (!current.value) return
  loading.value = true
  try {
    const r = await storeApi.writeoffs({ storeId: current.value, docType: tab.value, status: q.status || undefined, keyword: q.keyword.trim() || undefined,
      from: q.range[0], to: q.range[1], page: q.page, size: q.size })
    rows.value = r.records
    total.value = r.total
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }
watch([current, tab], search)

const sret = ref<InstanceType<typeof XDocDialog>>()
const loss = ref<InstanceType<typeof XDocDialog>>()
const dlg = () => (tab.value === 'SRET' ? sret.value : loss.value)

onMounted(async () => { dict.load(['STO_LOSS_REASON']); await loadStores(); load() })
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" style="width: 140px" data-test="wo-store">
          <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="ln(s)" />
        </el-select>
        <el-radio-group v-model="tab" data-test="wo-tabs">
          <el-radio-button value="SRET">{{ t('store.tabSret') }}</el-radio-button>
          <el-radio-button value="LOSS">{{ t('store.tabLoss') }}</el-radio-button>
        </el-radio-group>
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 120px" data-test="wo-status" @change="search">
          <el-option v-for="s in ['DRAFT', 'SUBMITTED', 'REVIEWED', 'CANCELLED']" :key="s" :value="s" :label="enumLabel('storeDocStatus', s)" />
        </el-select>
        <el-input v-model="q.keyword" :placeholder="t('store.docKeyword')" clearable style="width: 200px" @keyup.enter="search" />
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="search" />
        <el-button type="primary" @click="search">{{ t('common.search') }}</el-button>
        <span class="flex1" />
        <template v-if="canEdit && kinds.length">
          <el-select v-if="kinds.length > 1" v-model="kind" style="width: 100px">
            <el-option v-for="k in kinds" :key="k" :value="k" :label="enumLabel('storeKind', k)" />
          </el-select>
          <el-button type="primary" data-test="wo-new" @click="dlg()?.openNew()">{{ t(`store.newDoc.${tab}`) }}</el-button>
        </template>
      </div>
      <el-alert v-if="!stores.length" type="info" :closable="false" :title="t('store.noStore')" />
      <el-table v-loading="loading" :data="rows" border stripe data-test="wo-table">
        <el-table-column :label="t('store.docNo')" width="150">
          <template #default="{ row }"><el-link v-if="row?.id" type="primary" data-test="wo-open" @click="dlg()?.open(row.id)">{{ row.docNo }}</el-link></template>
        </el-table-column>
        <el-table-column :label="t('store.itemKind')" width="80"><template #default="{ row }">{{ row?.id ? enumLabel('storeKind', row.itemKind) : '' }}</template></el-table-column>
        <el-table-column v-if="tab === 'SRET'" :label="t('store.supplier')" prop="supplierName" min-width="170" />
        <el-table-column v-else :label="t('store.lossReason')" width="110"><template #default="{ row }">{{ row?.id ? reasonLabel(row.reasonCode) : '' }}</template></el-table-column>
        <el-table-column :label="t('store.lineCount')" prop="itemCount" width="70" align="right" />
        <el-table-column :label="t('store.costAmount')" width="110" align="right"><template #default="{ row }">{{ row?.id ? money(row.costAmount) : '' }}</template></el-table-column>
        <el-table-column :label="t('store.retailAmount')" width="110" align="right">
          <template #default="{ row }">{{ row?.id && row.status === 'REVIEWED' ? money(row.retailAmount) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="130">
          <template #default="{ row }">
            <template v-if="row?.id">
              <el-tag :type="XDOC_TAG[row.status]" size="small" data-test="wo-row-status">{{ enumLabel('storeDocStatus', row.status) }}</el-tag>
              <el-tooltip v-if="row.status === 'DRAFT' && row.rejectReason" :content="row.rejectReason">
                <el-tag type="danger" size="small" effect="plain" class="ml4">{{ t('store.rejected') }}</el-tag>
              </el-tooltip>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.remarks')" prop="remark" min-width="120" show-overflow-tooltip />
        <el-table-column :label="t('store.maker')" prop="makerName" width="90" />
        <el-table-column :label="t('store.reviewer')" prop="reviewerName" width="90" />
        <el-table-column :label="t('common.createdAt')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.createdAt) : '' }}</template></el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next"
                     :total="total" :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
    </div>
    <template v-if="current">
      <XDocDialog ref="sret" doc-type="SRET" :store-id="current" :kind="kind" :can-edit="canEdit" :can-review="canReview" @changed="load" />
      <XDocDialog ref="loss" doc-type="LOSS" :store-id="current" :kind="kind" :can-edit="canEdit" :can-review="canReview" @changed="load" />
    </template>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.pager { margin-top: 12px; justify-content: flex-end; }
.ml4 { margin-left: 4px; }
</style>
