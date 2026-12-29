import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { useEmgStore } from '@/stores/emg'

declare module 'vue-router' {
  interface RouteMeta { perm?: string; title?: string; public?: boolean; kind?: string; emgLocal?: boolean }
}

const routes: RouteRecordRaw[] = [
  { path: '/login', component: () => import('@/views/LoginView.vue'), meta: { public: true } },
  { path: '/change-password', component: () => import('@/views/ChangePasswordView.vue') },
  { path: '/mfa', component: () => import('@/views/MfaView.vue') },
  // 叫号屏：全屏，不套主框架
  { path: '/opd/screen', component: () => import('@/views/opd/QueueScreen.vue'), meta: { perm: 'opd:screen', title: 'opd.screen' } },
  {
    path: '/',
    component: () => import('@/layout/MainLayout.vue'),
    redirect: '/home',
    children: [
      { path: 'home', component: () => import('@/views/HomeView.vue'), meta: { title: 'layout.home' } },
      { path: 'patients', component: () => import('@/views/patient/PatientList.vue'), meta: { perm: 'patient:list', title: 'patient.title' } },
      { path: 'org/institution', component: () => import('@/views/org/InstitutionView.vue'), meta: { perm: 'org:institution', title: 'org.institution' } },
      { path: 'org/depts', component: () => import('@/views/org/DeptList.vue'), meta: { perm: 'org:dept', title: 'org.dept' } },
      { path: 'org/staff', component: () => import('@/views/org/StaffList.vue'), meta: { perm: 'org:staff', title: 'org.staff' } },
      { path: 'system/users', component: () => import('@/views/system/UserList.vue'), meta: { perm: 'system:user', title: 'system.users' } },
      { path: 'system/roles', component: () => import('@/views/system/RoleList.vue'), meta: { perm: 'system:role', title: 'system.rolesTitle' } },
      { path: 'system/dicts', component: () => import('@/views/system/DictList.vue'), meta: { perm: 'system:dict', title: 'system.dicts' } },
      { path: 'system/params', component: () => import('@/views/system/ParamList.vue'), meta: { perm: 'system:param', title: 'system.params' } },
      { path: 'system/import', component: () => import('@/views/system/ImportPage.vue'), meta: { perm: 'system:import', title: 'import.systemTitle', group: 'ORG' } },
      { path: 'system/integration', component: () => import('@/views/system/integration/IntegrationPage.vue'), meta: { perm: 'system:integration', title: 'ext.title' } },
      { path: 'system/print-templates', component: () => import('@/views/system/PrintTemplateList.vue'), meta: { perm: 'system:print', title: 'print.title' } },
      { path: 'system/print-templates/:id/design', component: () => import('@/views/system/PrintDesigner.vue'), meta: { perm: 'system:print', title: 'print.designer' } },
      { path: 'security/grants', component: () => import('@/views/security/GrantList.vue'), meta: { perm: 'security:grant', title: 'security.grants' } },
      { path: 'security/policy', component: () => import('@/views/security/PolicyView.vue'), meta: { perm: 'security:policy', title: 'security.policy' } },
      { path: 'catalog/diagnoses', component: () => import('@/views/catalog/CatalogPage.vue'), meta: { perm: 'catalog:diagnosis', title: 'catalog.diagnoses', kind: 'diagnoses' } },
      { path: 'catalog/procedures', component: () => import('@/views/catalog/CatalogPage.vue'), meta: { perm: 'catalog:procedure', title: 'catalog.procedures', kind: 'procedures' } },
      { path: 'catalog/items', component: () => import('@/views/catalog/CatalogPage.vue'), meta: { perm: 'catalog:item', title: 'catalog.items', kind: 'items' } },
      { path: 'catalog/charges', component: () => import('@/views/catalog/CatalogPage.vue'), meta: { perm: 'catalog:charge', title: 'catalog.charges', kind: 'charges' } },
      { path: 'catalog/drugs', component: () => import('@/views/catalog/CatalogPage.vue'), meta: { perm: 'catalog:drug', title: 'catalog.drugs', kind: 'drugs' } },
      { path: 'catalog/materials', component: () => import('@/views/catalog/CatalogPage.vue'), meta: { perm: 'catalog:material', title: 'catalog.materials', kind: 'materials' } },
      { path: 'catalog/frequencies', component: () => import('@/views/catalog/CatalogPage.vue'), meta: { perm: 'catalog:frequency', title: 'catalog.frequencies', kind: 'frequencies' } },
      { path: 'catalog/icd', component: () => import('@/views/catalog/IcdLibrary.vue'), meta: { perm: 'catalog:icd', title: 'icd.title' } },
      { path: 'catalog/import', component: () => import('@/views/system/ImportPage.vue'), meta: { perm: 'catalog:import', title: 'import.catalogTitle', group: 'CATALOG' } },
      { path: 'catalog/interactions', component: () => import('@/views/catalog/InteractionList.vue'), meta: { perm: 'catalog:interaction', title: 'clinic.interactions' } },
      { path: 'catalog/prices', component: () => import('@/views/catalog/PriceView.vue'), meta: { perm: 'catalog:price', title: 'catalog.prices' } },
      { path: 'opd/register', component: () => import('@/views/opd/RegisterView.vue'), meta: { perm: 'opd:register', title: 'opd.register', mode: 'register' } },
      { path: 'opd/appoint', component: () => import('@/views/opd/RegisterView.vue'), meta: { perm: 'opd:appoint', title: 'opd.appoint', mode: 'appoint' } },
      { path: 'opd/visits', component: () => import('@/views/opd/VisitList.vue'), meta: { perm: 'opd:visit', title: 'opd.visits' } },
      { path: 'opd/triage', component: () => import('@/views/opd/TriageView.vue'), meta: { perm: 'opd:triage', title: 'opd.triage' } },
      { path: 'opd/charge', component: () => import('@/views/opd/ChargeView.vue'), meta: { perm: 'opd:charge', title: 'charge.title' } },
      { path: 'billing/settlements', component: () => import('@/views/billing/SettlementList.vue'), meta: { perm: 'billing:settlement', title: 'billing.settlements' } },
      { path: 'billing/refunds', component: () => import('@/views/billing/RefundList.vue'), meta: { perm: 'billing:refund', title: 'billing.refunds' } },
      { path: 'billing/daily-close', component: () => import('@/views/billing/DailyCloseView.vue'), meta: { perm: 'billing:close', title: 'billing.dailyClose' } },
      { path: 'pharmacy/review', component: () => import('@/views/pharmacy/ReviewView.vue'), meta: { perm: 'pharmacy:review', title: 'pharmacy.review' } },
      { path: 'pharmacy/dispense', component: () => import('@/views/pharmacy/DispenseView.vue'), meta: { perm: 'pharmacy:dispense', title: 'pharmacy.dispense' } },
      { path: 'pharmacy/stock', component: () => import('@/views/pharmacy/StockView.vue'), meta: { perm: 'pharmacy:stock', title: 'pharmacy.stock' } },
      { path: 'store/suppliers', component: () => import('@/views/store/SupplierView.vue'), meta: { perm: 'store:supplier', title: 'store.suppliers' } },
      { path: 'store/in', component: () => import('@/views/store/StoreInView.vue'), meta: { perm: 'store:in', title: 'store.inTitle' } },
      { path: 'store/stock', component: () => import('@/views/store/StoreStockView.vue'), meta: { perm: 'store:stock', title: 'store.stockTitle' } },
      { path: 'store/out', component: () => import('@/views/store/StoreOutView.vue'), meta: { perm: 'store:out', title: 'store.outTitle' } },
      { path: 'store/writeoff', component: () => import('@/views/store/StoreWriteoffView.vue'), meta: { perm: 'store:writeoff', title: 'store.writeoffTitle' } },
      { path: 'store/check', component: () => import('@/views/store/StoreCheckView.vue'), meta: { perm: 'store:check', title: 'store.checkTitle' } },
      { path: 'store/plan', component: () => import('@/views/store/StorePlanView.vue'), meta: { perm: 'store:plan', title: 'store.planPageTitle' } },
      { path: 'store/alerts', component: () => import('@/views/store/StoreAlertView.vue'), meta: { perm: 'store:alert', title: 'store.alertTitle' } },
      { path: 'store/report', component: () => import('@/views/store/StoreReportView.vue'), meta: { perm: 'store:report', title: 'store.reportTitle' } },
      { path: 'store/dept', component: () => import('@/views/store/StoreDeptView.vue'), meta: { perm: 'store:dept', title: 'store.deptTitle' } },
      { path: 'store/consume', component: () => import('@/views/store/StoreConsumeView.vue'), meta: { perm: 'store:consume', title: 'consume.title' } },
      { path: 'asset/cards', component: () => import('@/views/asset/AssetCardView.vue'), meta: { perm: 'asset:card', title: 'asset.cardTitle' } },
      { path: 'asset/repairs', component: () => import('@/views/asset/AssetRepairView.vue'), meta: { perm: 'asset:repair', title: 'asset.repairTitle' } },
      { path: 'asset/scraps', component: () => import('@/views/asset/AssetScrapView.vue'), meta: { perm: 'asset:scrap', title: 'asset.scrapTitle' } },
      { path: 'asset/depreciation', component: () => import('@/views/asset/AssetDepView.vue'), meta: { perm: 'asset:dep', title: 'asset.depTitle' } },
      { path: 'asset/import', component: () => import('@/views/system/ImportPage.vue'), meta: { perm: 'asset:card:edit', title: 'asset.importTitle', group: 'ASSET' } },
      { path: 'ops/finance', component: () => import('@/views/ops/OpsFinanceView.vue'), meta: { perm: 'ops:finance', title: 'ops.financeTitle' } },
      { path: 'ops/report', component: () => import('@/views/ops/OpsReportView.vue'), meta: { perm: 'ops:report', title: 'ops.reportTitle' } },
      { path: 'ops/cost', component: () => import('@/views/ops/OpsCostView.vue'), meta: { perm: 'ops:cost', title: 'ops.costTitle' } },
      { path: 'ops/perf', component: () => import('@/views/ops/OpsPerfView.vue'), meta: { perm: 'ops:perf', title: 'ops.perfTitle' } },
      { path: 'hr/profile', component: () => import('@/views/hr/HrProfileView.vue'), meta: { perm: 'hr:profile', title: 'hr.profileTitle' } },
      { path: 'hr/roster', component: () => import('@/views/hr/HrRosterView.vue'), meta: { perm: 'hr:roster', title: 'hr.rosterTitle' } },
      { path: 'material/assets', component: () => import('@/views/material/MaterialAssetView.vue'), meta: { perm: 'material:asset', title: 'asset.deptTitle' } },
      { path: 'material/req', component: () => import('@/views/material/MaterialReqView.vue'), meta: { perm: 'material:req', title: 'material.title' } },
      { path: 'pharmacy/check', component: () => import('@/views/pharmacy/PharmacyCheckView.vue'), meta: { perm: 'pharmacy:check', title: 'store.pharmCheckTitle' } },
      { path: 'pharmacy/report', component: () => import('@/views/pharmacy/PharmacyReportView.vue'), meta: { perm: 'pharmacy:report', title: 'store.pharmReportTitle' } },
      { path: 'pharmacy/requisition', component: () => import('@/views/pharmacy/RequisitionView.vue'), meta: { perm: 'pharmacy:req', title: 'store.reqTitle' } },
      { path: 'exam/collect', component: () => import('@/views/exam/CollectView.vue'), meta: { perm: 'exam:collect', title: 'exam.collectTitle' } },
      { path: 'exam/reports', component: () => import('@/views/exam/ReportView.vue'), meta: { perm: 'exam:report', title: 'exam.reportsTitle' } },
      { path: 'pharmacy/import', component: () => import('@/views/system/ImportPage.vue'), meta: { perm: 'pharmacy:stock:in', title: 'pharmacy.importTitle', group: 'PHARMACY' } },
      { path: 'opd/clinic', component: () => import('@/views/opd/ClinicView.vue'), meta: { perm: 'opd:clinic', title: 'clinic.title' } },
      { path: 'opd/schedules', component: () => import('@/views/opd/ScheduleView.vue'), meta: { perm: 'opd:schedule', title: 'opd.schedules' } },
      { path: 'emr/editor', component: () => import('@/views/emr/EmrWorkbench.vue'), meta: { perm: 'emr:write|emr:qc|emr:finalqc|emr:archive', title: 'emr.pageTitle' } },
      { path: 'emr/qc', component: () => import('@/views/emr/EmrQcView.vue'), meta: { perm: 'emr:qc', title: 'emr.qcTitle' } },
      { path: 'emr/coding', component: () => import('@/views/emr/CodingView.vue'), meta: { perm: 'emr:coding', title: 'fp.coding.title' } },
      { path: 'emr/front-page/:admissionId', component: () => import('@/views/emr/FrontPageView.vue'), meta: { perm: 'emr:write|emr:coding|emr:qc|emr:finalqc|emr:archive', title: 'fp.title' } },
      { path: 'emr/final-qc', component: () => import('@/views/emr/FinalQcView.vue'), meta: { perm: 'emr:finalqc', title: 'fqc.title' } },
      { path: 'emr/case/:admissionId', component: () => import('@/views/emr/CaseReviewView.vue'), meta: { perm: 'emr:finalqc|emr:archive', title: 'fqc.reviewTitle' } },
      { path: 'emr/archive', component: () => import('@/views/emr/ArchiveView.vue'), meta: { perm: 'emr:archive', title: 'arc.title' } },
      { path: 'ipd/admit', component: () => import('@/views/ipd/AdmitView.vue'), meta: { perm: 'ipd:admit', title: 'ipd.admitTitle' } },
      { path: 'ipd/inpatients', component: () => import('@/views/ipd/InpatientList.vue'), meta: { perm: 'ipd:inpatients', title: 'ipd.inpatientsTitle' } },
      { path: 'ipd/ward', component: () => import('@/views/ipd/WardView.vue'), meta: { perm: 'ipd:ward', title: 'ipd.wardTitle' } },
      { path: 'ipd/doctor', component: () => import('@/views/ipd/DoctorView.vue'), meta: { perm: 'ipd:order', title: 'ipo.doctorTitle' } },
      { path: 'ipd/verify', component: () => import('@/views/ipd/VerifyView.vue'), meta: { perm: 'ipd:verify', title: 'ipo.verifyTitle' } },
      { path: 'ipd/exec', component: () => import('@/views/ipd/ExecView.vue'), meta: { perm: 'ipd:exec', title: 'ipe.title' } },
      { path: 'ipd/nursing', component: () => import('@/views/ipd/NursingView.vue'), meta: { perm: 'ipd:nursing', title: 'nur.title' } },
      { path: 'ipd/assess', component: () => import('@/views/ipd/AssessView.vue'), meta: { perm: 'ipd:assess', title: 'nas.title' } },
      { path: 'ipd/fees', component: () => import('@/views/ipd/FeeView.vue'), meta: { perm: 'ipd:charge', title: 'ipc.title' } },
      { path: 'ipd/drug-req', component: () => import('@/views/ipd/DrugReqView.vue'), meta: { perm: 'ipd:drugreq', title: 'ipr.title' } },
      { path: 'pharmacy/ipd-dispense', component: () => import('@/views/pharmacy/IpDispenseView.vue'), meta: { perm: 'pharmacy:ipdisp', title: 'ipr.dispTitle' } },
      { path: 'pharmacy/ipd-review', component: () => import('@/views/pharmacy/IpdReviewView.vue'), meta: { perm: 'pharmacy:ipd', title: 'ipo.reviewTitle' } },
      { path: 'ipd/settle', component: () => import('@/views/ipd/SettleView.vue'), meta: { perm: 'ipd:settle', title: 'ips.title' } },
      { path: 'exam/critical', component: () => import('@/views/exam/CriticalList.vue'), meta: { perm: 'exam:critical', title: 'crit.title' } },
      { path: 'ipd/beds', component: () => import('@/views/ipd/BedManage.vue'), meta: { perm: 'ipd:bed', title: 'ipd.bedsTitle' } },
      { path: 'emg/reg', component: () => import('@/views/emg/EmgRegView.vue'), meta: { perm: 'emg:local:reg', title: 'emg.regTitle', emgLocal: true } },
      { path: 'emg/charge', component: () => import('@/views/emg/EmgChargeView.vue'), meta: { perm: 'emg:local:charge', title: 'emg.chargeTitle', emgLocal: true } },
      { path: 'emg/dispense', component: () => import('@/views/emg/EmgDispenseView.vue'), meta: { perm: 'emg:local:dispense', title: 'emg.dispenseTitle', emgLocal: true } },
      { path: 'emg/upload', component: () => import('@/views/emg/EmgUploadView.vue'), meta: { perm: 'emg:local:upload', title: 'emg.uploadTitle', emgLocal: true } },
      { path: 'emg/admin', component: () => import('@/views/emg/EmgAdminView.vue'), meta: { perm: 'emg:admin', title: 'emg.adminTitle' } },
      { path: 'audit/logs', component: () => import('@/views/audit/AuditLogList.vue'), meta: { perm: 'audit:log', title: 'audit.logs' } },
      { path: 'audit/integrity', component: () => import('@/views/audit/IntegrityView.vue'), meta: { perm: 'audit:integrity', title: 'integrity.title' } },
    ],
  },
  { path: '/:pathMatch(.*)*', redirect: '/home' },
]

const router = createRouter({ history: createWebHistory(import.meta.env.BASE_URL), routes })

/** 应急服务器上的首页：按权限进入第一个应急页面。 */
export const EMG_HOME = ['/emg/charge', '/emg/reg', '/emg/dispense', '/emg/upload']
const EMG_HOME_PERM: Record<string, string> = { '/emg/charge': 'emg:local:charge', '/emg/reg': 'emg:local:reg', '/emg/dispense': 'emg:local:dispense', '/emg/upload': 'emg:local:upload' }

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  const emg = useEmgStore()
  await emg.load()
  if (to.meta.public) return true
  if (!auth.token) return { path: '/login', query: { redirect: to.fullPath } }
  if (!auth.me) {
    try {
      await auth.fetchMe()
      auth.applyUserLocale()
    } catch {
      auth.clear()
      return '/login'
    }
  }
  if (auth.me?.mustChangePassword && to.path !== '/change-password') return '/change-password'
  // 须启用双因素认证的管理员尚未绑定认证器：只能进入绑定页面
  if (auth.me?.mustEnrollMfa && to.path !== '/mfa') return '/mfa'
  if (auth.kioskOnly && to.path !== '/opd/screen' && to.path !== '/change-password') return '/opd/screen'
  // 应急模式只开放应急页面；主系统不显示应急服务器上的页面
  if (emg.emergency && !to.meta.emgLocal && to.path !== '/change-password' && to.path !== '/mfa') {
    const home = EMG_HOME.find((p) => auth.has(EMG_HOME_PERM[p]!))
    if (home) return home
    if (to.path !== '/home') return '/home'
  }
  if (!emg.emergency && to.meta.emgLocal) return '/home'
  // perm 可写成 'a|b'：有其中任一权限即可
  if (to.meta.perm && !to.meta.perm.split('|').some((p) => auth.has(p))) return '/home'
  return true
})

export default router
