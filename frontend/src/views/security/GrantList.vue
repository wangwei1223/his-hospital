<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { securityApi, systemApi } from '@/api'
import type { Role, UserRow } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'
import DeptSelect from '@/components/DeptSelect.vue'

const { t, locale } = useI18n()
const { ln } = useLocaleName()
const { dateTime, enumLabel } = useFormat()
const q = reactive({ keyword: '', status: '', page: 1, size: 20 })
const rows = ref<UserRow[]>([])
const total = ref(0)
const roles = ref<Role[]>([])
const visible = ref(false)
const user = ref<UserRow>()
const roleIds = ref<string[]>([])
const scopeIds = ref<string[]>([])
const groupedRoles = computed(() => ({
  admin: roles.value.filter((r) => r.roleKind !== 'BUSINESS'),
  business: roles.value.filter((r) => r.roleKind === 'BUSINESS' && r.status === 1),
}))

async function load() { const r = await securityApi.users(q); rows.value = r.records; total.value = r.total }
async function open(u: UserRow) {
  user.value = u
  const g = await securityApi.grant(u.id)
  roleIds.value = g.roleIds
  scopeIds.value = g.scopeDeptIds
  visible.value = true
}
async function save() {
  await securityApi.setRoles(user.value!.id, roleIds.value)
  await securityApi.setScopes(user.value!.id, scopeIds.value)
  ElMessage.success(t('common.saved'))
  visible.value = false
  load()
}
async function resetMfa(u: UserRow) {
  await ElMessageBox.confirm(t('security.mfaResetConfirm', { name: u.displayName }), t('security.mfaReset'), { type: 'warning' })
  await securityApi.resetMfa(u.id)
  ElMessage.success(t('security.mfaResetDone'))
  load()
}

async function unlock(u: UserRow) {
  await securityApi.unlock(u.id)
  ElMessage.success(t('security.unlocked'))
  load()
}
onMounted(async () => { roles.value = await systemApi.roles(); load() })
</script>

<template>
  <div class="page">
    <div class="card">
      <el-alert :title="t('security.rules')" type="warning" :closable="false" show-icon style="margin-bottom: 12px" />
      <div class="toolbar">
        <el-input v-model="q.keyword" :placeholder="`${t('system.username')} / ${t('system.displayName')}`" clearable style="width: 220px" @keyup.enter="load" />
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 120px">
          <el-option v-for="s in ['ACTIVE', 'LOCKED', 'DISABLED']" :key="s" :value="s" :label="enumLabel('userStatus', s)" />
        </el-select>
        <el-button type="primary" @click="q.page = 1; load()">{{ t('common.search') }}</el-button>
      </div>
      <el-table :data="rows" border stripe>
        <el-table-column :label="t('system.username')" prop="username" width="130" class-name="mono" />
        <el-table-column :label="t('system.displayName')" prop="displayName" width="120" />
        <el-table-column :label="t('org.dept_')" width="130"><template #default="{ row }">{{ ln({ name: row.deptName, nameEn: row.deptNameEn }) }}</template></el-table-column>
        <el-table-column :label="t('system.roles')" min-width="180"><template #default="{ row }">{{ locale === 'en-US' ? row.roleNamesEn : row.roleNames }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="220">
          <template #default="{ row }">
            <el-tag :type="row.status === 'ACTIVE' ? 'success' : row.status === 'LOCKED' ? 'warning' : 'info'" size="small">{{ enumLabel('userStatus', row.status) }}</el-tag>
            <span v-if="row.lockedUntil" class="hint"> {{ t('security.lockedUntil') }} {{ dateTime(row.lockedUntil) }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('security.mfa')" width="110">
          <template #default="{ row }">
            <el-tag v-if="row.mfaEnabled" type="success" size="small" effect="plain">{{ t('mfa.enabled') }}</el-tag>
            <span v-else class="hint">{{ t('mfa.disabled') }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" width="220" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="open(row)">{{ t('security.grantRoles') }}</el-button>
            <el-button v-if="row.status === 'LOCKED' || row.lockedUntil" v-perm="'security:unlock'" link type="warning" @click="unlock(row)">{{ t('security.unlock') }}</el-button>
            <el-button v-if="row.mfaEnabled" v-perm="'security:mfa:reset'" link type="danger" data-test="mfa-reset" @click="resetMfa(row)">{{ t('security.mfaReset') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager"><el-pagination v-model:current-page="q.page" v-model:page-size="q.size" :total="total" layout="total, prev, pager, next" @change="load" /></div>
    </div>
    <el-dialog v-model="visible" :title="`${t('security.grantRoles')} · ${user?.username}`" width="640px">
      <el-form label-width="110px">
        <el-form-item :label="t('enums.roleKind.BUSINESS')">
          <el-checkbox-group v-model="roleIds">
            <el-checkbox v-for="r in groupedRoles.business" :key="r.id" :value="r.id">{{ ln(r) }}</el-checkbox>
          </el-checkbox-group>
        </el-form-item>
        <el-form-item :label="t('system.roleKind')">
          <el-checkbox-group v-model="roleIds">
            <el-checkbox v-for="r in groupedRoles.admin" :key="r.id" :value="r.id"><span style="color: var(--el-color-danger)">{{ ln(r) }}</span></el-checkbox>
          </el-checkbox-group>
        </el-form-item>
        <el-form-item :label="t('security.grantScopes')">
          <DeptSelect v-model="scopeIds" multiple />
          <div class="hint">{{ t('security.scopeHint') }}</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
