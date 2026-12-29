<script setup lang="ts">
import { nextTick, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, type ElTree } from 'element-plus'
import { systemApi } from '@/api'
import type { MenuNode, Role } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'

const { t } = useI18n()
const { ln } = useLocaleName()
const { enumLabel } = useFormat()
const rows = ref<Role[]>([])
const visible = ref(false)
const form = reactive({ id: '', code: '', name: '', nameEn: '', remark: '', status: 1 })
const permVisible = ref(false)
const permRole = ref<Role>()
const tree = ref<MenuNode[]>([])
const treeRef = ref<InstanceType<typeof ElTree>>()

async function load() { rows.value = await systemApi.roles() }
function open(r?: Role) {
  Object.assign(form, { id: r?.id ?? '', code: r?.code ?? '', name: r?.name ?? '', nameEn: r?.nameEn ?? '', remark: r?.remark ?? '', status: r?.status ?? 1 })
  visible.value = true
}
async function save() {
  if (form.id) await systemApi.updateRole(form.id, form)
  else await systemApi.createRole(form)
  ElMessage.success(t('common.saved'))
  visible.value = false
  load()
}
async function openPerms(r: Role) {
  permRole.value = r
  if (!tree.value.length) tree.value = await systemApi.permissionTree()
  const codes = await systemApi.rolePermissions(r.id)
  permVisible.value = true
  await nextTick()
  // 只勾选叶子节点，父节点由树自动计算半选/全选
  const leaves = new Set<string>()
  const walk = (ns: MenuNode[]) => ns.forEach((n) => (n.children.length ? walk(n.children) : leaves.add(n.code)))
  walk(tree.value)
  treeRef.value?.setCheckedKeys(codes.filter((c) => leaves.has(c)))
}
async function savePerms() {
  const keys = [...(treeRef.value?.getCheckedKeys() ?? []), ...(treeRef.value?.getHalfCheckedKeys() ?? [])] as string[]
  await systemApi.setRolePermissions(permRole.value!.id, keys)
  ElMessage.success(t('common.saved'))
  permVisible.value = false
}
onMounted(load)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <span class="hint">{{ t('system.adminRoleReadonly') }}</span>
        <span class="spacer" />
        <el-button type="primary" icon="Plus" @click="open()">{{ t('system.newRole') }}</el-button>
      </div>
      <el-table :data="rows" border stripe>
        <el-table-column :label="t('system.roleCode')" prop="code" width="150" class-name="mono" />
        <el-table-column :label="t('system.roleName')" min-width="140"><template #default="{ row }">{{ ln(row) }}</template></el-table-column>
        <el-table-column :label="t('system.roleKind')" width="150">
          <template #default="{ row }"><el-tag :type="row.roleKind === 'BUSINESS' ? 'primary' : 'danger'" size="small">{{ enumLabel('roleKind', row.roleKind) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('system.builtin')" width="80" align="center"><template #default="{ row }"><el-icon v-if="row.builtin"><Check /></el-icon></template></el-table-column>
        <el-table-column :label="t('common.remarks')" prop="remark" min-width="200" />
        <el-table-column :label="t('common.status')" width="80"><template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag></template></el-table-column>
        <el-table-column :label="t('common.actions')" width="160" fixed="right">
          <template #default="{ row }">
            <template v-if="row.roleKind === 'BUSINESS'">
              <el-button link type="primary" @click="open(row)">{{ t('common.edit') }}</el-button>
              <el-button link type="primary" @click="openPerms(row)">{{ t('system.setPermissions') }}</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </div>
    <el-dialog v-model="visible" :title="form.id ? t('common.edit') : t('system.newRole')" width="500px">
      <el-form :model="form" label-width="110px">
        <el-form-item :label="t('system.roleCode')" required><el-input v-model="form.code" :disabled="!!form.id" /></el-form-item>
        <el-form-item :label="t('system.roleName')" required><el-input v-model="form.name" /></el-form-item>
        <el-form-item :label="t('common.nameEn')"><el-input v-model="form.nameEn" /></el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="form.remark" /></el-form-item>
        <el-form-item v-if="form.id" :label="t('common.status')"><el-switch v-model="form.status" :active-value="1" :inactive-value="0" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="permVisible" :title="`${t('system.setPermissions')} · ${ln(permRole)}`" width="480px">
      <el-tree ref="treeRef" :data="tree" node-key="code" show-checkbox default-expand-all :props="{ label: (d: MenuNode) => ln(d), children: 'children' }" />
      <template #footer>
        <el-button @click="permVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" @click="savePerms">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
