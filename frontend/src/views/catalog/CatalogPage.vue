<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { catalogApi, orgApi } from '@/api'
import type { CatalogRow, Dept } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { useDictStore } from '@/stores/dict'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'
import DictSelect from '@/components/DictSelect.vue'
import DeptSelect from '@/components/DeptSelect.vue'
import CatalogSelect from '@/components/catalog/CatalogSelect.vue'
import CodeMapDrawer from '@/components/catalog/CodeMapDrawer.vue'
import ItemChargeDialog from '@/components/catalog/ItemChargeDialog.vue'
import { CONFIGS, type Field, type Row } from './configs'

/** 医疗字典通用页面（PLT-05）：按路由 meta.kind 取配置渲染列表、筛选与维护表单。 */
const route = useRoute()
const { t } = useI18n()
const auth = useAuthStore()
const dict = useDictStore()
const { ln, locale } = useLocaleName()
const { dictLabel, enumLabel } = useFormat()

const cfg = computed(() => CONFIGS[route.meta.kind as string]!)
const api = computed(() => catalogApi(cfg.value.kind))
const canEdit = computed(() => auth.has(cfg.value.editPerm))
const canMap = computed(() => auth.has('catalog:mapping:edit'))
const actionWidth = computed(() => (locale.value === 'en-US' ? 120 : 70) * (cfg.value.mapEntity ? 1 : 0) + (canEdit.value ? (locale.value === 'en-US' ? 130 : 110) : 0) + 20)

const q = reactive<Record<string, unknown>>({ keyword: '', status: undefined, page: 1, size: 20 })
const rows = ref<CatalogRow[]>([])
const total = ref(0)
const depts = ref<Dept[]>([])
const visible = ref(false)
const form = reactive<Row>({})
const current = ref<CatalogRow>()
const mapVisible = ref(false)
const chargeVisible = ref(false)

async function load() {
  const r = await api.value.page(q)
  rows.value = r.records
  total.value = r.total
}
function reset() {
  Object.keys(q).forEach((k) => { if (!['page', 'size'].includes(k)) q[k] = undefined })
  q.keyword = ''
  q.page = 1
}
async function init() {
  reset()
  rows.value = []
  dict.load(cfg.value.dicts)
  load()
}
onMounted(async () => { depts.value = await orgApi.depts({ activeOnly: false }); init() })
watch(() => route.meta.kind, init)

const visibleFields = (fields: Field[]) => fields.filter((f) => !f.show || f.show(form))
function open(r?: CatalogRow) {
  Object.keys(form).forEach((k) => delete form[k])
  Object.assign(form, r ? { ...r } : { ...cfg.value.defaults, code: '', name: '', nameEn: '' })
  visible.value = true
}
async function save() {
  for (const s of cfg.value.sections) {
    for (const f of visibleFields(s.fields)) {
      const v = form[f.key]
      if (f.required && (v === undefined || v === null || v === '') && !(f.key === 'code' && form.id)) {
        ElMessage.warning(t('common.required', { field: t(f.label) }))
        return
      }
    }
  }
  await api.value.save(form as CatalogRow)
  ElMessage.success(t('common.saved'))
  visible.value = false
  load()
}
async function toggle(r: CatalogRow) {
  if (r.status === 1) await ElMessageBox.confirm(t('catalog.disableConfirm'), t('common.confirmTitle'), { type: 'warning' })
  await api.value.status(r.id!, r.status === 1 ? 0 : 1)
  load()
}

const deptName = (id?: unknown) => ln(depts.value.find((d) => d.id === id))
const scenes = (r: Row) => (['forOutpatient', 'forEmergency', 'forInpatient', 'forCheckup'] as const)
  .filter((k) => r[k] === 1).map((k) => t(`catalog.${k}`)).join(' / ')
const drugFlags = (r: Row) => (['otc', 'highAlert', 'skinTest'] as const).filter((k) => r[k] === 1).map((k) => t(`catalog.${k}`))
const fmtNum = (v: unknown) => (v == null ? '' : String(Number(v)))
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-input v-model="q.keyword as string" :placeholder="t(cfg.searchPh)" clearable style="width: 260px" @keyup.enter="q.page = 1; load()" />
        <template v-for="f in cfg.filters" :key="f.key">
          <div style="width: 160px">
            <DictSelect v-if="f.type === 'dict'" v-model="q[f.key] as string" :type="f.dict!" :placeholder="t(f.label)" />
            <el-select v-else v-model="q[f.key]" clearable :placeholder="t(f.label)">
              <el-option v-for="o in f.options" :key="o" :value="o" :label="enumLabel(f.enumGroup!, o)" />
            </el-select>
          </div>
        </template>
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 110px">
          <el-option :value="1" :label="t('common.enabled')" /><el-option :value="0" :label="t('common.disabled')" />
        </el-select>
        <el-button type="primary" @click="q.page = 1; load()">{{ t('common.search') }}</el-button>
        <el-button @click="reset(); load()">{{ t('common.reset') }}</el-button>
        <span class="spacer" />
        <el-button v-if="canEdit" type="primary" icon="Plus" @click="open()">{{ t('catalog.new') }}</el-button>
      </div>
      <el-table :data="rows" border stripe>
        <el-table-column v-for="c in cfg.columns" :key="c.key" :label="t(c.label)" :width="c.width" :min-width="c.minWidth"
                         :class-name="c.mono ? 'mono' : ''" :align="c.type === 'price' ? 'right' : undefined">
          <template #default="{ row }">
            <template v-if="c.type === 'name'">
              <span>{{ ln(row) }}</span>
              <div v-if="row.nameEn && ln(row) !== row.nameEn" class="hint">{{ row.nameEn }}</div>
              <div v-else-if="row.nameEn" class="hint">{{ row.name }}</div>
            </template>
            <template v-else-if="c.type === 'dict'">{{ dictLabel(c.dict!, row[c.key]) }}</template>
            <template v-else-if="c.type === 'enum'">{{ enumLabel(c.enumGroup!, row[c.key]) }}</template>
            <template v-else-if="c.type === 'external'"><span class="mono">{{ row.externalCode }}</span></template>
            <template v-else-if="c.type === 'execDept'">{{ row.execMode === 'ORDERING' ? enumLabel('execMode', 'ORDERING') : deptName(row.execDeptId) }}</template>
            <template v-else-if="c.type === 'scenes'">{{ scenes(row) }}</template>
            <template v-else-if="c.type === 'level'">{{ row.opLevel ? t('catalog.levelN', { n: row.opLevel }) : '' }}</template>
            <template v-else-if="c.type === 'flag'">{{ row[c.key] === 1 ? t('common.yes') : t('common.no') }}</template>
            <template v-else-if="c.type === 'pack'">{{ t('catalog.packText', { pack: row.packUnit, qty: fmtNum(row.packQty), unit: row.unit }) }}</template>
            <template v-else-if="c.type === 'price'">
              <span v-if="row.currentPrice != null">{{ fmtNum(row.currentPrice) }}<span v-if="cfg.kind === 'drugs' || cfg.kind === 'materials'" class="hint"> /{{ row.unit }}</span></span>
              <el-tag v-else type="danger" size="small">{{ t('catalog.noPrice') }}</el-tag>
            </template>
            <template v-else-if="c.type === 'charges'">
              <el-button link type="primary" @click="current = row; chargeVisible = true">
                {{ row.chargeLines ? row.chargeLines : t('catalog.notConfigured') }}
              </el-button>
            </template>
            <template v-else-if="c.type === 'drugFlags'">
              <el-tag v-for="f in drugFlags(row)" :key="f" size="small" type="warning" style="margin-right: 4px">{{ f }}</el-tag>
            </template>
            <template v-else>{{ row[c.key] }}</template>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="80">
          <template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" :width="actionWidth" fixed="right">
          <template #default="{ row }">
            <el-button v-if="canEdit" link type="primary" @click="open(row)">{{ t('common.edit') }}</el-button>
            <el-button v-if="cfg.mapEntity" link type="primary" @click="current = row; mapVisible = true">{{ t('catalog.mappings') }}</el-button>
            <el-button v-if="canEdit" link :type="row.status === 1 ? 'danger' : 'success'" @click="toggle(row)">{{ row.status === 1 ? t('common.disable') : t('common.enable') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <el-pagination v-model:current-page="q.page as number" v-model:page-size="q.size as number" :total="total"
                       layout="total, prev, pager, next" @change="load" />
      </div>
    </div>

    <el-dialog v-model="visible" :title="form.id ? t('common.edit') : t('catalog.new')" :width="cfg.dialogWidth ?? '700px'">
      <el-form :model="form" label-width="140px">
        <template v-for="(s, si) in cfg.sections" :key="si">
          <el-divider v-if="s.title" content-position="left">{{ t(s.title) }}</el-divider>
          <el-row :gutter="12">
            <el-col v-for="f in visibleFields(s.fields)" :key="f.key" :span="f.span ?? 12">
              <el-form-item :label="t(f.label)" :required="f.required && !(f.key === 'code' && form.id)">
                <template v-if="f.key === 'code'">
                  <el-input v-model="form.code as string" :disabled="!!form.id" :placeholder="f.placeholder ? t(f.placeholder) : ''" />
                </template>
                <el-input v-else-if="f.type === 'text'" v-model="form[f.key] as string" :placeholder="f.placeholder ? t(f.placeholder) : ''" />
                <el-input v-else-if="f.type === 'textarea'" v-model="form[f.key] as string" type="textarea" :rows="2" />
                <el-input-number v-else-if="f.type === 'number'" v-model="form[f.key] as number" :precision="f.precision" :min="f.min" :max="f.max"
                                 controls-position="right" :value-on-clear="null" style="width: 100%" />
                <DictSelect v-else-if="f.type === 'dict'" v-model="form[f.key] as string" :type="f.dict!" />
                <el-select v-else-if="f.type === 'enum'" v-model="form[f.key]" style="width: 100%">
                  <el-option v-for="o in f.options" :key="o" :value="o" :label="enumLabel(f.enumGroup!, o)" />
                </el-select>
                <el-select v-else-if="f.type === 'level'" v-model="form[f.key]" clearable style="width: 100%">
                  <el-option v-for="n in 4" :key="n" :value="n" :label="t('catalog.levelN', { n })" />
                </el-select>
                <DeptSelect v-else-if="f.type === 'dept'" v-model="form[f.key] as string" />
                <CatalogSelect v-else-if="f.type === 'procedure'" v-model="form[f.key] as string" kind="procedures" />
                <CatalogSelect v-else-if="f.type === 'frequency'" v-model="form[f.key] as string" kind="frequencies" />
                <el-switch v-else-if="f.type === 'flag'" v-model="form[f.key]" :active-value="1" :inactive-value="0" />
              </el-form-item>
            </el-col>
          </el-row>
        </template>
        <p v-if="!cfg.manualCode" class="hint">{{ t('catalog.codeImmutable') }}</p>
        <p v-if="['items', 'charges', 'drugs', 'materials'].includes(cfg.kind)" class="hint">{{ t('catalog.priceHint') }}</p>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>

    <CodeMapDrawer v-if="cfg.mapEntity" v-model="mapVisible" :entity-type="cfg.mapEntity" :code="current?.code"
                   :name="ln(current)" :can-edit="canMap" />
    <ItemChargeDialog v-if="cfg.charges" v-model="chargeVisible" :item="current" :can-edit="canEdit" @saved="load" />
  </div>
</template>
