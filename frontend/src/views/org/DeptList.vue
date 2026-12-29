<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { orgApi } from '@/api'
import type { Dept, Staff } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'

const { t } = useI18n()
const { ln } = useLocaleName()
const { enumLabel } = useFormat()
const rows = ref<Dept[]>([])
const filter = ref('')
const visible = ref(false)
const form = reactive<Dept>({ name: '', deptCategory: 'CLINICAL', unitType: 'DEPT' })
const CATS = ['CLINICAL', 'MEDTECH', 'ADMIN', 'LOGISTICS']
/** 科主任候选：本科室医生；危急值超时未处理时推送给科主任。 */
const directors = ref<Staff[]>([])
const UNITS = ['DEPT', 'WARD', 'PHARMACY', 'WAREHOUSE', 'CASHIER', 'EXEC']

async function load() { rows.value = await orgApi.depts({ activeOnly: false }) }
const shown = computed(() => rows.value.filter((d) => !filter.value || d.unitType === filter.value))
const parentName = (id?: string | null) => ln(rows.value.find((d) => d.id === id))

function open(d?: Dept) {
  Object.assign(form, { id: undefined, code: '', name: '', nameEn: '', deptCategory: 'CLINICAL', unitType: 'DEPT', parentId: null,
    outpatient: 0, inpatient: 0, location: '', phone: '', sortNo: 0, directorId: null }, d ?? {})
  directors.value = []
  if (d?.id && d.unitType === 'DEPT') orgApi.staffOptions({ staffType: 'DOCTOR', deptId: d.id }).then((r) => { directors.value = r })
  visible.value = true
}
async function save() {
  await orgApi.saveDept({ ...form })
  ElMessage.success(t('common.saved'))
  visible.value = false
  load()
}
async function toggle(d: Dept) {
  await orgApi.deptStatus(d.id!, d.status === 1 ? 0 : 1)
  load()
}
onMounted(load)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-radio-group v-model="filter">
          <el-radio-button value="">{{ t('common.all') }}</el-radio-button>
          <el-radio-button v-for="u in UNITS" :key="u" :value="u">{{ enumLabel('unitType', u) }}</el-radio-button>
        </el-radio-group>
        <span class="spacer" />
        <el-button type="primary" icon="Plus" @click="open()">{{ t('org.newDept') }}</el-button>
      </div>
      <el-table :data="shown" border stripe>
        <el-table-column :label="t('common.code')" prop="code" width="100" class-name="mono" />
        <el-table-column :label="t('org.deptName')" min-width="140"><template #default="{ row }">{{ ln(row) }}</template></el-table-column>
        <el-table-column :label="t('common.nameEn')" prop="nameEn" min-width="160" />
        <el-table-column label="PY" prop="pinyin" width="80" class-name="mono" />
        <el-table-column :label="t('org.category')" width="110"><template #default="{ row }">{{ enumLabel('deptCategory', row.deptCategory) }}</template></el-table-column>
        <el-table-column :label="t('org.unitType')" width="120"><template #default="{ row }">{{ enumLabel('unitType', row.unitType) }}</template></el-table-column>
        <el-table-column :label="t('org.parent')" width="120"><template #default="{ row }">{{ parentName(row.parentId) }}</template></el-table-column>
        <el-table-column :label="t('org.outpatient')" width="90" align="center"><template #default="{ row }"><el-icon v-if="row.outpatient"><Check /></el-icon></template></el-table-column>
        <el-table-column :label="t('org.inpatient')" width="90" align="center"><template #default="{ row }"><el-icon v-if="row.inpatient"><Check /></el-icon></template></el-table-column>
        <el-table-column :label="t('common.status')" width="90"><template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag></template></el-table-column>
        <el-table-column :label="t('common.actions')" width="140" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="open(row)">{{ t('common.edit') }}</el-button>
            <el-button link :type="row.status === 1 ? 'danger' : 'success'" @click="toggle(row)">{{ row.status === 1 ? t('common.disable') : t('common.enable') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
    <el-dialog v-model="visible" :title="form.id ? t('common.edit') : t('org.newDept')" width="600px">
      <el-form :model="form" label-width="120px">
        <el-form-item :label="t('common.code')"><el-input v-model="form.code" :disabled="!!form.id" placeholder="Auto" /></el-form-item>
        <el-form-item :label="t('org.deptName')" required><el-input v-model="form.name" /></el-form-item>
        <el-form-item :label="t('common.nameEn')"><el-input v-model="form.nameEn" /></el-form-item>
        <el-form-item :label="t('org.category')"><el-select v-model="form.deptCategory"><el-option v-for="c in CATS" :key="c" :value="c" :label="enumLabel('deptCategory', c)" /></el-select></el-form-item>
        <el-form-item :label="t('org.unitType')"><el-select v-model="form.unitType"><el-option v-for="u in UNITS" :key="u" :value="u" :label="enumLabel('unitType', u)" /></el-select></el-form-item>
        <el-form-item :label="t('org.parent')"><el-select v-model="form.parentId" clearable filterable><el-option v-for="d in rows.filter((x) => x.id !== form.id)" :key="d.id" :value="d.id!" :label="ln(d)" /></el-select></el-form-item>
        <el-form-item :label="t('org.outpatient')"><el-switch v-model="form.outpatient" :active-value="1" :inactive-value="0" /></el-form-item>
        <el-form-item :label="t('org.inpatient')"><el-switch v-model="form.inpatient" :active-value="1" :inactive-value="0" /></el-form-item>
        <el-form-item v-if="form.unitType === 'DEPT'" :label="t('org.director')">
          <el-select v-model="form.directorId" clearable filterable :placeholder="form.id ? '' : t('org.directorAfterSave')" :disabled="!form.id" data-test="dept-director">
            <el-option v-for="s in directors" :key="s.id" :value="s.id" :label="ln(s)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('org.location')"><el-input v-model="form.location" /></el-form-item>
        <el-form-item :label="t('org.phone')"><el-input v-model="form.phone" /></el-form-item>
        <el-form-item :label="t('common.sort')"><el-input-number v-model="form.sortNo" :min="0" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
