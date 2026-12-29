<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ipdApi } from '@/api'
import type { Bed, BedItem, Dept } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import { money } from './useIpd'

/** 床位维护（IPD-03）：新增 / 修改 / 批量新增 / 启用停用；床位费项目取费用类别为"床位费"的收费项目。 */
const { t } = useI18n()
const { dictLabel } = useFormat()
const { ln } = useLocaleName()
const dict = useDictStore()
const auth = useAuthStore()

const KEY = 'his.ipd.ward'
const wards = ref<Dept[]>([])
const wardId = ref('')
const rows = ref<Bed[]>([])
const items = ref<BedItem[]>([])
const loading = ref(false)
const GENDERS = ['1', '2']

async function load() {
  if (!wardId.value) return
  loading.value = true
  try { rows.value = await ipdApi.beds(wardId.value) } finally { loading.value = false }
}
watch(wardId, load)
const itemLabel = (i: BedItem) => `${ln({ name: i.name, nameEn: i.nameEn ?? undefined })}  ${i.price != null ? `${money(i.price)}/${i.unit}` : t('ipd.noPrice')}`
const itemName = (b: Bed) => (b.chargeItemName ? ln({ name: b.chargeItemName, nameEn: b.chargeItemNameEn ?? undefined }) : b.chargeItemCode)
const counts = computed(() => ({ free: rows.value.filter((b) => b.status === 'FREE').length, occupied: rows.value.filter((b) => b.status === 'OCCUPIED').length }))

// ---------------- 单张
const edit = reactive({ visible: false, id: '' as string | undefined, bedNo: '', roomNo: '', chargeItemCode: '', genderLimit: '' as string, sortNo: undefined as number | undefined, remark: '', busy: false })
function openEdit(b?: Bed) {
  Object.assign(edit, { visible: true, id: b?.id, bedNo: b?.bedNo ?? '', roomNo: b?.roomNo ?? '', chargeItemCode: b?.chargeItemCode ?? items.value[0]?.code ?? '',
    genderLimit: b?.genderLimit ?? '', sortNo: b?.sortNo ?? undefined, remark: b?.remark ?? '', busy: false })
}
async function saveEdit() {
  edit.busy = true
  try {
    await ipdApi.saveBed(edit.id, { wardId: wardId.value, bedNo: edit.bedNo.trim(), roomNo: edit.roomNo.trim() || null, chargeItemCode: edit.chargeItemCode,
      genderLimit: edit.genderLimit || null, sortNo: edit.sortNo ?? null, remark: edit.remark.trim() || null })
    edit.visible = false
    ElMessage.success(t('common.saved'))
    load()
  } finally { edit.busy = false }
}

// ---------------- 批量
const batch = reactive({ visible: false, fromNo: 1, toNo: 1, roomNo: '', chargeItemCode: '', genderLimit: '', busy: false })
function openBatch() {
  const max = Math.max(0, ...rows.value.map((b) => Number(b.bedNo)).filter((n) => Number.isFinite(n)))
  Object.assign(batch, { visible: true, fromNo: max + 1, toNo: max + 2, roomNo: '', chargeItemCode: items.value[0]?.code ?? '', genderLimit: '', busy: false })
}
async function saveBatch() {
  batch.busy = true
  try {
    const r = await ipdApi.batchBeds({ wardId: wardId.value, fromNo: batch.fromNo, toNo: batch.toNo, roomNo: batch.roomNo.trim() || null,
      chargeItemCode: batch.chargeItemCode, genderLimit: batch.genderLimit || null })
    batch.visible = false
    ElMessage.success(t('ipd.batchOk', { n: r.length }))
    load()
  } finally { batch.busy = false }
}

async function toggle(b: Bed) {
  const on = b.status === 'DISABLED'
  if (!on) await ElMessageBox.confirm(t('ipd.disableBedConfirm', { no: b.bedNo }), t('common.confirm'), { type: 'warning' })
  await ipdApi.bedEnabled(b.id, on)
  ElMessage.success(t('common.operationDone'))
  load()
}

onMounted(async () => {
  dict.load(['GENDER'])
  const [all, it] = await Promise.all([ipdApi.wards(), ipdApi.bedItems()])
  items.value = it
  const scope = auth.me?.scopeDeptIds ?? []
  wards.value = scope.length ? all.filter((w) => scope.includes(w.id!)) : all
  const saved = localStorage.getItem(KEY)
  wardId.value = wards.value.find((w) => w.id === saved)?.id ?? wards.value[0]?.id ?? ''
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="wardId" style="width: 160px" data-test="bed-ward">
          <el-option v-for="w in wards" :key="w.id" :value="w.id!" :label="ln(w)" />
        </el-select>
        <span class="hint">{{ t('ipd.bedCount', { n: rows.length, free: counts.free, occupied: counts.occupied }) }}</span>
        <span style="flex: 1" />
        <el-button type="primary" icon="Plus" :disabled="!wardId" data-test="bed-add" @click="openEdit()">{{ t('ipd.addBed') }}</el-button>
        <el-button icon="Files" :disabled="!wardId" data-test="bed-batch" @click="openBatch">{{ t('ipd.batchBeds') }}</el-button>
      </div>
      <el-table v-loading="loading" :data="rows" size="small" stripe data-test="bed-table">
        <el-table-column :label="t('ipd.bedNo')" prop="bedNo" width="80" />
        <el-table-column :label="t('ipd.roomNo')" prop="roomNo" width="80" />
        <el-table-column :label="t('ipd.bedItem')" min-width="160"><template #default="{ row }">{{ itemName(row) }}</template></el-table-column>
        <el-table-column :label="t('ipd.price')" width="90" align="right"><template #default="{ row }">{{ row.price != null ? money(row.price) : '' }}</template></el-table-column>
        <el-table-column :label="t('ipd.genderLimit')" width="90"><template #default="{ row }">{{ row.genderLimit ? dictLabel('GENDER', row.genderLimit) : t('ipd.noLimit') }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="80">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 'FREE' ? 'success' : row.status === 'OCCUPIED' ? 'primary' : 'info'">{{ t(`ipd.bedStatus.${row.status}`) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.sort')" prop="sortNo" width="70" />
        <el-table-column :label="t('common.remarks')" prop="remark" min-width="120" show-overflow-tooltip />
        <el-table-column :label="t('common.actions')" width="130">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">{{ t('common.edit') }}</el-button>
            <el-button link :type="row.status === 'DISABLED' ? 'success' : 'warning'" :disabled="row.status === 'OCCUPIED'" @click="toggle(row)">
              {{ row.status === 'DISABLED' ? t('common.enable') : t('common.disable') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="edit.visible" :title="edit.id ? t('ipd.editBed') : t('ipd.addBed')" width="480px">
      <el-form label-width="96px">
        <el-form-item :label="t('ipd.bedNo')" required><el-input v-model="edit.bedNo" maxlength="10" data-test="bed-no" /></el-form-item>
        <el-form-item :label="t('ipd.roomNo')"><el-input v-model="edit.roomNo" maxlength="10" /></el-form-item>
        <el-form-item :label="t('ipd.bedItem')" required>
          <el-select v-model="edit.chargeItemCode" style="width: 100%"><el-option v-for="i in items" :key="i.code" :value="i.code" :label="itemLabel(i)" /></el-select>
        </el-form-item>
        <el-form-item :label="t('ipd.genderLimit')">
          <el-radio-group v-model="edit.genderLimit">
            <el-radio value="">{{ t('ipd.noLimit') }}</el-radio>
            <el-radio v-for="g in GENDERS" :key="g" :value="g">{{ dictLabel('GENDER', g) }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('common.sort')"><el-input-number v-model="edit.sortNo" :min="0" :max="9999" controls-position="right" /></el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="edit.remark" maxlength="200" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="edit.visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="edit.busy" :disabled="!edit.bedNo.trim() || !edit.chargeItemCode" data-test="bed-save" @click="saveEdit">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="batch.visible" :title="t('ipd.batchBeds')" width="480px">
      <el-form label-width="96px">
        <el-form-item :label="t('ipd.bedNoRange')" required>
          <el-input-number v-model="batch.fromNo" :min="1" :max="9999" controls-position="right" style="width: 120px" />
          <span style="margin: 0 8px">～</span>
          <el-input-number v-model="batch.toNo" :min="1" :max="9999" controls-position="right" style="width: 120px" />
        </el-form-item>
        <el-form-item :label="t('ipd.roomNo')"><el-input v-model="batch.roomNo" maxlength="10" /></el-form-item>
        <el-form-item :label="t('ipd.bedItem')" required>
          <el-select v-model="batch.chargeItemCode" style="width: 100%"><el-option v-for="i in items" :key="i.code" :value="i.code" :label="itemLabel(i)" /></el-select>
        </el-form-item>
        <el-form-item :label="t('ipd.genderLimit')">
          <el-radio-group v-model="batch.genderLimit">
            <el-radio value="">{{ t('ipd.noLimit') }}</el-radio>
            <el-radio v-for="g in GENDERS" :key="g" :value="g">{{ dictLabel('GENDER', g) }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <div class="hint">{{ t('ipd.batchHint', { n: Math.max(0, batch.toNo - batch.fromNo + 1) }) }}</div>
      </el-form>
      <template #footer>
        <el-button @click="batch.visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="batch.busy" :disabled="batch.toNo < batch.fromNo || !batch.chargeItemCode" @click="saveBatch">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 12px; }
</style>
