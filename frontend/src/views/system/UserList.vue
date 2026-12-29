<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { orgApi, systemApi } from '@/api'
import type { Staff, UserRow } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'

const { t, locale } = useI18n()
const { ln } = useLocaleName()
const { dateTime, enumLabel } = useFormat()
const q = reactive({ keyword: '', status: '', page: 1, size: 20 })
const rows = ref<UserRow[]>([])
const total = ref(0)
const staff = ref<Staff[]>([])
const visible = ref(false)
const editId = ref<string>()
const form = reactive({ username: '', displayName: '', staffId: undefined as string | undefined, initialPassword: '' })
const pwdVisible = ref(false)
const pwdUser = ref<UserRow>()
const newPassword = ref('')

async function load() { const r = await systemApi.users(q); rows.value = r.records; total.value = r.total }
const statusType = (s: string) => ({ ACTIVE: 'success', LOCKED: 'warning', DISABLED: 'info' })[s] as 'success'

function open(u?: UserRow) {
  editId.value = u?.id
  Object.assign(form, { username: u?.username ?? '', displayName: u?.displayName ?? '', staffId: u?.staffId, initialPassword: '' })
  visible.value = true
}
function onStaff(id?: string) {
  const s = staff.value.find((x) => x.id === id)
  if (s && !form.displayName) form.displayName = s.name
}
async function save() {
  if (editId.value) await systemApi.updateUser(editId.value, { displayName: form.displayName, staffId: form.staffId })
  else await systemApi.createUser(form)
  ElMessage.success(t('common.saved'))
  visible.value = false
  load()
}
async function toggle(u: UserRow) {
  if (u.status !== 'DISABLED') {
    await ElMessageBox.confirm(t('system.disableConfirm'), t('common.confirmTitle'), { type: 'warning' })
    await systemApi.disableUser(u.id)
  } else await systemApi.enableUser(u.id)
  load()
}
function openPwd(u: UserRow) { pwdUser.value = u; newPassword.value = ''; pwdVisible.value = true }
async function resetPwd() {
  await systemApi.resetPassword(pwdUser.value!.id, newPassword.value)
  ElMessage.success(t('common.operationDone'))
  pwdVisible.value = false
  load()
}
onMounted(async () => { staff.value = await orgApi.staffOptions(); load() })
</script>

<template>
  <div class="page">
    <div class="card">
      <el-alert :title="t('system.roleHint')" type="info" :closable="false" show-icon style="margin-bottom: 12px" />
      <div class="toolbar">
        <el-input v-model="q.keyword" :placeholder="`${t('system.username')} / ${t('system.displayName')}`" clearable style="width: 220px" @keyup.enter="load" />
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 120px">
          <el-option v-for="s in ['ACTIVE', 'LOCKED', 'DISABLED']" :key="s" :value="s" :label="enumLabel('userStatus', s)" />
        </el-select>
        <el-button type="primary" @click="q.page = 1; load()">{{ t('common.search') }}</el-button>
        <span class="spacer" />
        <el-button type="primary" icon="Plus" @click="open()">{{ t('system.newUser') }}</el-button>
      </div>
      <el-table :data="rows" border stripe>
        <el-table-column :label="t('system.username')" prop="username" width="130" class-name="mono" />
        <el-table-column :label="t('system.displayName')" prop="displayName" width="120" />
        <el-table-column :label="t('system.staff')" width="160"><template #default="{ row }">{{ row.staffCode }} {{ ln({ name: row.deptName, nameEn: row.deptNameEn }) }}</template></el-table-column>
        <el-table-column :label="t('system.roles')" min-width="160"><template #default="{ row }">{{ locale === 'en-US' ? row.roleNamesEn : row.roleNames }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="140">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ enumLabel('userStatus', row.status) }}</el-tag>
            <el-tag v-if="row.mustChangePwd" type="warning" size="small" effect="plain" style="margin-left: 4px">{{ t('system.mustChange') }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('system.lastLogin')" width="230"><template #default="{ row }">{{ dateTime(row.lastLoginAt) }} <span class="hint">{{ row.lastLoginIp }}</span></template></el-table-column>
        <el-table-column :label="t('common.actions')" width="200" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="open(row)">{{ t('common.edit') }}</el-button>
            <el-button link type="primary" @click="openPwd(row)">{{ t('system.resetPassword') }}</el-button>
            <el-button link :type="row.status === 'DISABLED' ? 'success' : 'danger'" @click="toggle(row)">{{ row.status === 'DISABLED' ? t('common.enable') : t('common.disable') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager"><el-pagination v-model:current-page="q.page" v-model:page-size="q.size" :total="total" layout="total, prev, pager, next" @change="load" /></div>
    </div>
    <el-dialog v-model="visible" :title="editId ? t('common.edit') : t('system.newUser')" width="520px">
      <el-form :model="form" label-width="120px">
        <el-form-item :label="t('system.username')" required><el-input v-model="form.username" :disabled="!!editId" /></el-form-item>
        <el-form-item :label="t('system.staff')">
          <el-select v-model="form.staffId" filterable clearable style="width: 100%" @change="onStaff">
            <el-option v-for="s in staff" :key="s.id" :value="s.id" :label="`${s.code} ${ln(s)} · ${enumLabel('staffType', s.staffType)}`" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('system.displayName')" required><el-input v-model="form.displayName" /></el-form-item>
        <el-form-item v-if="!editId" :label="t('system.initialPassword')" required>
          <el-input v-model="form.initialPassword" type="password" show-password autocomplete="new-password" />
          <div class="hint">{{ t('password.rule') }}</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="pwdVisible" :title="`${t('system.resetPassword')} · ${pwdUser?.username}`" width="460px">
      <el-input v-model="newPassword" type="password" show-password :placeholder="t('system.newPassword')" autocomplete="new-password" />
      <p class="hint">{{ t('password.rule') }}</p>
      <p class="hint">{{ t('system.resetHint') }}</p>
      <template #footer>
        <el-button @click="pwdVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :disabled="!newPassword" @click="resetPwd">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
