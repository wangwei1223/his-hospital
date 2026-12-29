<script setup lang="ts">
import { roundCent } from '@/utils/money'
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { itemChargeApi } from '@/api'
import type { CatalogRow, ChargeLineVO } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'
import CatalogSelect from './CatalogSelect.vue'

/** 诊疗项目的收费组成：收费项目 + 耗材，按数量计费。 */
const props = defineProps<{ item?: CatalogRow; canEdit: boolean }>()
const visible = defineModel<boolean>({ default: false })
const emit = defineEmits<{ saved: [] }>()
const { t } = useI18n()
const { ln } = useLocaleName()
const { enumLabel } = useFormat()
const lines = ref<ChargeLineVO[]>([])
const pickType = ref<'CHARGE' | 'MATERIAL'>('CHARGE')
const pickCode = ref<string>()

watch(visible, async (v) => { if (v && props.item?.id) lines.value = await itemChargeApi.list(props.item.id) })
const total = computed(() => lines.value.some((l) => l.unitPrice == null) ? null
  : lines.value.reduce((s, l) => s + roundCent(Number(l.unitPrice) * Number(l.qty)), 0))

function onPicked(row?: CatalogRow) {
  if (!row || lines.value.some((l) => l.chargeType === pickType.value && l.chargeCode === row.code)) return
  lines.value.push({ chargeType: pickType.value, chargeCode: row.code!, name: row.name, nameEn: row.nameEn ?? undefined,
    unit: row.unit as string, qty: 1, unitPrice: row.currentPrice ?? null, status: 1 })
  pickCode.value = undefined
}
async function save() {
  await itemChargeApi.save(props.item!.id!, lines.value.map((l) => ({ chargeType: l.chargeType, chargeCode: l.chargeCode, qty: l.qty })))
  ElMessage.success(t('common.saved'))
  visible.value = false
  emit('saved')
}
</script>

<template>
  <el-dialog v-model="visible" :title="t('itemCharge.title', { name: ln(item) })" width="820px">
    <p class="hint">{{ t('itemCharge.hint') }}</p>
    <div v-if="canEdit" class="toolbar">
      <el-radio-group v-model="pickType" size="small">
        <el-radio-button value="CHARGE">{{ enumLabel('itemType', 'CHARGE') }}</el-radio-button>
        <el-radio-button value="MATERIAL">{{ enumLabel('itemType', 'MATERIAL') }}</el-radio-button>
      </el-radio-group>
      <CatalogSelect :key="pickType" v-model="pickCode" :kind="pickType === 'CHARGE' ? 'charges' : 'materials'"
                     :placeholder="t('itemCharge.pick')" style="width: 360px" @picked="onPicked" />
    </div>
    <el-table :data="lines" border>
      <el-table-column :label="t('itemCharge.type')" width="100"><template #default="{ row }">{{ enumLabel('itemType', row.chargeType) }}</template></el-table-column>
      <el-table-column :label="t('catalog.code')" prop="chargeCode" width="100" class-name="mono" />
      <el-table-column :label="t('itemCharge.item')" min-width="200"><template #default="{ row }">{{ ln(row) }}</template></el-table-column>
      <el-table-column :label="t('catalog.unit')" prop="unit" width="80" />
      <el-table-column :label="t('itemCharge.qty')" width="140">
        <template #default="{ row }">
          <el-input-number v-if="canEdit" v-model="row.qty" :min="0.0001" :precision="4" :step="1" controls-position="right" size="small" style="width: 120px" />
          <span v-else>{{ row.qty }}</span>
        </template>
      </el-table-column>
      <el-table-column :label="t('itemCharge.unitPrice')" width="110" align="right">
        <template #default="{ row }"><span v-if="row.unitPrice != null">{{ row.unitPrice }}</span><el-tag v-else type="danger" size="small">{{ t('catalog.noPrice') }}</el-tag></template>
      </el-table-column>
      <el-table-column v-if="canEdit" width="70"><template #default="{ $index }"><el-button link type="danger" @click="lines.splice($index, 1)">{{ t('common.delete') }}</el-button></template></el-table-column>
    </el-table>
    <p style="text-align: right">{{ t('itemCharge.total') }}: <b>{{ total == null ? t('catalog.noPrice') : total.toFixed(2) }}</b></p>
    <template #footer>
      <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
      <el-button v-if="canEdit" type="primary" :disabled="!lines.length" @click="save">{{ t('common.save') }}</el-button>
    </template>
  </el-dialog>
</template>
