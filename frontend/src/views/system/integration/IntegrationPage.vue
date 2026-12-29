<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import ExtOverview from './ExtOverview.vue'
import ExtLogs from './ExtLogs.vue'
import SimInsurance from './SimInsurance.vue'
import SimPayment from './SimPayment.vue'
import SimEInvoice from './SimEInvoice.vue'
import SimExam from './SimExam.vue'

/** 接口管理（INT-01/02/03/04）：外部系统接入状态、接口日志、模拟服务数据与联调演练。 */
const { t } = useI18n()
const tab = ref('overview')
const overview = ref<InstanceType<typeof ExtOverview>>()
const logs = ref<InstanceType<typeof ExtLogs>>()
function onTab(name: string | number) {
  if (name === 'overview') overview.value?.load()
  if (name === 'logs') logs.value?.load()
}
</script>

<template>
  <el-card shadow="never">
    <el-tabs v-model="tab" @tab-change="onTab">
      <el-tab-pane name="overview" :label="t('ext.tabOverview')"><ExtOverview ref="overview" /></el-tab-pane>
      <el-tab-pane name="logs" :label="t('ext.tabLogs')" lazy><ExtLogs ref="logs" /></el-tab-pane>
      <el-tab-pane name="ins" :label="t('ext.sys.INSURANCE')" lazy><SimInsurance /></el-tab-pane>
      <el-tab-pane name="pay" :label="t('ext.sys.PAYMENT')" lazy><SimPayment /></el-tab-pane>
      <el-tab-pane name="einv" :label="t('ext.sys.EINVOICE')" lazy><SimEInvoice /></el-tab-pane>
      <el-tab-pane name="lis" :label="t('ext.sys.LIS')" lazy><SimExam system="LIS" /></el-tab-pane>
      <el-tab-pane name="pacs" :label="t('ext.sys.PACS')" lazy><SimExam system="PACS" /></el-tab-pane>
    </el-tabs>
  </el-card>
</template>
