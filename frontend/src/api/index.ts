import { http, type Page } from './http'
import type { PrintTemplateDto } from '@/print/types'
import type { PharmTrace, PharmReconcile, StoreTrace, StoreReconcile , EmgModeInfo, EmgPatientHit, EmgOptions, EmgScheduleRow, EmgItemHit, EmgRegForm, EmgChargeForm, EmgBill, EmgVisit, EmgSummary, EmgUploadRow, EmgUploadOutcome, EmgSyncStatus, EmgSyncLog, EmgSentBatch, EmgBatchRow, EmgBatchDetail, EmgResolveForm, EmgPatientCheck, EmgPostResult, EmgRecon, EmgServerRow, EmgLogRow} from './types'
import type { PharmLot, StoreReq, StoreReqDetail, StoreXDoc, StoreXDetail, LotDocForm, ReqForm, RetForm } from './types'
import type { AssetCategory, AssetCategoryForm, AssetCard, AssetCardForm, AssetCardPage, AssetCardDetail, AssetMoveForm, AssetRepair, AssetRepairPage,
  AssetReportForm, AssetFinishForm, AssetScrap, AssetScrapPage, AssetScrapForm, AssetDepPeriod, AssetDepSummary, AssetDepDetail, AssetDepRunResult,
  AssetDepLog } from './types'
import type { DeptOption, DeptReq, DeptReqDetail, DeptReqForm, DeptRetForm, DeptReturnable, ConsumeReport } from './types'
import type { StockCheck, StockCheckDetail, CheckCreateForm, CheckCountLine, StoreLimit, StoreLimitForm, PlanSuggest, StorePlan, StorePlanDetail, PlanForm,
  StoreAlerts, PharmAlerts, LedgerReport, PriceAdjPage } from './types'
import type { StoreVO, StoreItem, Supplier, SupplierForm, StoreDoc, StoreDocDetail, StoreInForm, StoreLot, StoreSummary, StoreLog } from './types'
import type { AssessScale, AssessRuleForm, AssessWardRow, PatientAssess, AssessForm, Assessment } from './types'
import type { HrProfileList, HrProfileDetail, HrProfileForm, HrCert, HrCertForm, HrShift, HrShiftForm, HrRosterDept, HrWeek, HrCopyResult, HrMyItem } from './types'
import type { OpsIncomeReport, OpsMatrix, OpsDailyReport, OpsMonthlyReport, OpsCloseReport, OpsOverview, OpsCostReport, OpsCostDept, OpsCostPeriod, OpsCostItem, OpsCostManualForm, OpsPerfRule, OpsPerfRuleForm, OpsPerfStaffOption, OpsPerfSheet, OpsPerfAdjust, OpsPerfAdjustForm } from './types'
import type { FrontPage, FpIssue, FpSaveForm, FpActionResult, FpWorklist, Icd, IcdSystem, IcdVersion } from './types'
import type { DrugReqKind, DrugReqItem, DrugReq, DrugReqDetail, DrugReqForm, ReturnableDrug, DrugReturnForm, DrugReturn, DrugReturnDetail,
  DrillStep, ExtLogDetail, ExtLogRow, ExtSettingVO, ExtSystemVO, SimCatalogItem, SimInvoice, SimPayOrder, SimPayRefund, SimPerson, SimSettle,
  EmrContext, EmrDocRow, EmrDocDetail, EmrPendingRow, EmrUnlockRow, EmrLogRow, EmrQcRow, EmrAdmissionCheck, EmrTimeSummary, EmrReminder, EmrRunningRow, EmrQcRule, EmrVersionRow, EmrVersionDetail, EmrTemplateRow, EmrTemplate,
  OpdSchedule, OpdTemplate, ScheduleForm, OpdVisit, SettlementVO, RegResult, SettlementRow, PendingVisit, DiscountForm,
  RefundRequest, CloseSummary, DailyClose, InsPerson, InsForm, ClinicType,
  OpdRoom, QueueBoard, QueueRow, ScreenData,
  DoctorBoard, VisitContext, ClinicWorkspace, DiagnosisVO, RxForm, RxVO, CheckResult, SubmitResult, RequestVO, HistoryVisit,
  OrderSetVO, InteractionRule,
  DrugAvailability, PharmacyVO, PharmTask, PharmTaskDetail, StockRow, StockLogRow, StockDocVO, StockDocDetail, PharmDrugOption,
  ExamOrderRow, ExamDetail, SpecimenLabel, ExamRecon, SimExamOrder,
  IpdSettings, AdmitNotice, AdmitNoticeForm, Admission, AdmitForm, AdmissionDetail, Bed, BedForm, BedBatchForm, WardBoard, StaffOption, BedItem,
  IpOrder, IpOrderForm, IpSubmitResult, IpOrderLog, PatientOrders, IpItemOption, RuleAlert,
  IpExec, PatientExecs, ExecLabels, VitalForm, Vital, VitalChartData, VitalWardRow, NursingRecordForm, NursingRecord,
  FeeRow, FeeDetail, FeeItemOption, FeeAddForm, DailyList, DailyRunResult,
  AdtCheck, IpSettleView, IpUndo, CriticalVO,
} from './types'
import type { ArchiveAccessRow, CaseMineRow, CaseStats, CaseWorkRow, CaseWorklist, DefectForm, EmrCase, ScoreItem, ScoreItemForm } from './types'
import type {
  AuditLog, DictItem, DictType, Dept, DuplicateCandidate, Institution, Me, Param, Patient, PatientChange,
  PatientForm, Allergy, Role, Staff, UserRow, MenuNode, CatalogRow, CodeMap, ChargeLineVO, PriceVO, PriceListRow, PriceQuote,
  ImportBatchVO, ImportResult, ImportTypeVO, PatientHealth, HistoryForm, HistoryEntry, HistoryCategory, HealthProfile,
  LoginResult, MfaStatus, MfaSetup, IntegrityCheckResult, IntegrityRun, AuditRetention, SealStatus,
} from './types'

type Q = Record<string, unknown>

export const authApi = {
  login: (username: string, password: string) =>
    http.post<LoginResult>('/auth/login', { username, password }, { silent: true }),
  loginMfa: (ticket: string, code: string) => http.post<LoginResult>('/auth/login/mfa', { ticket, code }, { silent: true }),
  mfaStatus: () => http.get<MfaStatus>('/auth/mfa'),
  mfaSetup: (password: string) => http.post<MfaSetup>('/auth/mfa/setup', { password }),
  mfaEnable: (code: string) => http.post<{ codes: string[] }>('/auth/mfa/enable', { code }),
  mfaRecovery: (code: string) => http.post<{ codes: string[] }>('/auth/mfa/recovery', { code }),
  logout: () => http.post<void>('/auth/logout', undefined, { silent: true }),
  me: () => http.get<Me>('/auth/me'),
  changePassword: (oldPassword: string, newPassword: string) => http.post<void>('/auth/password', { oldPassword, newPassword }),
  setLocale: (locale: string) => http.put<void>('/auth/locale', { locale }, { silent: true }),
}

export const dictApi = {
  batch: (types: string[]) => http.get<Record<string, DictItem[]>>('/dicts/items', { types: types.join(',') }),
  types: () => http.get<DictType[]>('/dicts/types'),
  items: (type: string) => http.get<DictItem[]>(`/dicts/types/${type}/items`),
  createItem: (type: string, item: Partial<DictItem>) => http.post<DictItem>(`/dicts/types/${type}/items`, item),
  updateItem: (id: string, item: Partial<DictItem>) => http.put<void>(`/dicts/items/${id}`, item),
}

export const orgApi = {
  institution: () => http.get<Institution>('/org/institution'),
  updateInstitution: (f: Partial<Institution>) => http.put<void>('/org/institution', f),
  depts: (params?: { unitType?: string; activeOnly?: boolean }) => http.get<Dept[]>('/org/depts', params),
  saveDept: (f: Dept) => (f.id ? http.put<Dept>(`/org/depts/${f.id}`, f) : http.post<Dept>('/org/depts', f)),
  deptStatus: (id: string, status: number) => http.post<void>(`/org/depts/${id}/status/${status}`),
  staff: (q: Q) => http.get<Page<Staff>>('/org/staff', q),
  staffOptions: (q?: Q) => http.get<Staff[]>('/org/staff/options', q),
  saveStaff: (id: string | undefined, f: Q) => (id ? http.put<Staff>(`/org/staff/${id}`, f) : http.post<Staff>('/org/staff', f)),
  staffStatus: (id: string, status: number) => http.post<void>(`/org/staff/${id}/status/${status}`),
}

export const systemApi = {
  users: (q: Q) => http.get<Page<UserRow>>('/system/users', q),
  createUser: (f: Q) => http.post<{ id: string }>('/system/users', f),
  updateUser: (id: string, f: Q) => http.put<void>(`/system/users/${id}`, f),
  disableUser: (id: string) => http.post<void>(`/system/users/${id}/disable`),
  enableUser: (id: string) => http.post<void>(`/system/users/${id}/enable`),
  resetPassword: (id: string, newPassword: string) => http.post<void>(`/system/users/${id}/reset-password`, { newPassword }),
  roles: () => http.get<Role[]>('/system/roles'),
  createRole: (f: Q) => http.post<Role>('/system/roles', f),
  updateRole: (id: string, f: Q) => http.put<void>(`/system/roles/${id}`, f),
  rolePermissions: (id: string) => http.get<string[]>(`/system/roles/${id}/permissions`),
  setRolePermissions: (id: string, codes: string[]) => http.put<void>(`/system/roles/${id}/permissions`, { codes }),
  permissionTree: () => http.get<MenuNode[]>('/system/roles/permission-tree'),
  params: (category: string) => http.get<Param[]>('/system/params', { category }),
  updateParam: (key: string, value: string) => http.put<void>(`/system/params/${key}`, { value }),
}

export const securityApi = {
  users: (q: Q) => http.get<Page<UserRow>>('/security/grants/users', q),
  grant: (userId: string) => http.get<{ userId: string; roleIds: string[]; scopeDeptIds: string[] }>(`/security/grants/users/${userId}`),
  setRoles: (userId: string, ids: string[]) => http.put<void>(`/security/grants/users/${userId}/roles`, { ids }),
  setScopes: (userId: string, ids: string[]) => http.put<void>(`/security/grants/users/${userId}/scopes`, { ids }),
  unlock: (userId: string) => http.post<void>(`/security/grants/users/${userId}/unlock`),
  resetMfa: (userId: string) => http.post<void>(`/security/grants/users/${userId}/mfa/reset`),
}

export const integrityApi = {
  check: () => http.post<IntegrityCheckResult>('/integrity/check'),
  runs: (limit = 30) => http.get<IntegrityRun[]>('/integrity/runs', { limit }),
  retention: () => http.get<AuditRetention>('/integrity/retention'),
  status: (type: 'SETTLEMENT' | 'EMR_DOC', id: string) => http.get<SealStatus>('/integrity/status', { type, id }, { silent: true }),
}

export const auditApi = {
  logs: (q: Q) => http.get<Page<AuditLog>>('/audit/logs', q),
}

export const patientApi = {
  search: (q: Q) => http.get<Page<Patient>>('/patients', q),
  detail: (id: string) => http.get<{ patient: Patient; allergies: Allergy[] }>(`/patients/${id}`),
  sensitive: (id: string) => http.get<{ idNo?: string; phone?: string; address?: string; contactPhone?: string }>(`/patients/${id}/sensitive`),
  duplicates: (c: Q, excludeId?: string) => http.post<DuplicateCandidate[]>(`/patients/duplicates${excludeId ? `?excludeId=${excludeId}` : ''}`, c),
  create: (f: PatientForm) => http.post<Patient>('/patients', f),
  update: (id: string, f: PatientForm) => http.put<Patient>(`/patients/${id}`, f),
  changes: (id: string) => http.get<PatientChange[]>(`/patients/${id}/changes`),
  addAllergy: (id: string, f: Q) => http.post<Allergy>(`/patients/${id}/allergies`, f),
  voidAllergy: (id: string, allergyId: string) => http.del<void>(`/patients/${id}/allergies/${allergyId}`),
  allergyStatus: (id: string, status: 'NONE' | 'UNKNOWN') => http.put<Patient>(`/patients/${id}/allergy-status`, { status }),
  health: (id: string) => http.get<PatientHealth>(`/patients/${id}/health`),
  addHistory: (id: string, f: HistoryForm) => http.post<HistoryEntry>(`/patients/${id}/history`, f),
  updateHistory: (id: string, hid: string, f: HistoryForm) => http.put<HistoryEntry>(`/patients/${id}/history/${hid}`, f),
  voidHistory: (id: string, hid: string) => http.del<void>(`/patients/${id}/history/${hid}`),
  denyHistory: (id: string, category: HistoryCategory, denied: boolean) => http.put<PatientHealth>(`/patients/${id}/history-denied`, { category, denied }),
  saveHealthProfile: (id: string, f: HealthProfile) => http.put<PatientHealth>(`/patients/${id}/health-profile`, f),
  merge: (keepId: string, mergeId: string, reason: string) => http.post<void>('/patients/merge', { keepId, mergeId, reason }),
}

/** 医疗字典通用接口：kind 为 diagnoses / procedures / items / charges / drugs / materials / frequencies */
export const catalogApi = (kind: string) => ({
  page: (q: Q) => http.get<Page<CatalogRow>>(`/catalog/${kind}`, q),
  options: (q?: Q) => http.get<CatalogRow[]>(`/catalog/${kind}/options`, q),
  save: (f: CatalogRow) => (f.id ? http.put<CatalogRow>(`/catalog/${kind}/${f.id}`, f) : http.post<CatalogRow>(`/catalog/${kind}`, f)),
  status: (id: string, status: number) => http.post<void>(`/catalog/${kind}/${id}/status/${status}`),
})

/** ICD 编码库：options 供所有登录用户检索（病案首页） */
export const icdApi = {
  page: (q: Q) => http.get<Page<Icd>>('/catalog/icd', q),
  versions: (system: IcdSystem) => http.get<IcdVersion[]>('/catalog/icd/versions', { system }),
  options: (q: { system: IcdSystem; keyword?: string; scope?: 'DIAG' | 'EXTERNAL' | 'MORPH'; limit?: number }) => http.get<Icd[]>('/catalog/icd/options', q),
  save: (f: Partial<Icd>) => (f.id ? http.put<Icd>(`/catalog/icd/${f.id}`, f) : http.post<Icd>('/catalog/icd', f)),
  status: (id: string, status: number) => http.post<void>(`/catalog/icd/${id}/status/${status}`),
}

/** 住院病案首页（EMR-07） */
export const frontPageApi = {
  byAdmission: (admissionId: string) => http.get<FrontPage | null>(`/emr/front-pages/admission/${admissionId}`),
  create: (admissionId: string) => http.post<FrontPage>(`/emr/front-pages/admission/${admissionId}`),
  get: (id: string) => http.get<FrontPage>(`/emr/front-pages/${id}`),
  forPrint: (id: string) => http.get<FrontPage>(`/emr/front-pages/${id}/print`),
  save: (id: string, f: FpSaveForm) => http.put<FrontPage>(`/emr/front-pages/${id}`, f),
  refresh: (id: string) => http.post<FrontPage>(`/emr/front-pages/${id}/refresh`),
  check: (id: string) => http.post<FpIssue[]>(`/emr/front-pages/${id}/check`),
  submit: (id: string, f: FpSaveForm) => http.post<FpActionResult>(`/emr/front-pages/${id}/submit`, f),
  code: (id: string, f: FpSaveForm) => http.post<FpActionResult>(`/emr/front-pages/${id}/code`, f),
  returnToDoctor: (id: string, reason: string) => http.post<FrontPage>(`/emr/front-pages/${id}/return`, { reason }),
  reopen: (id: string, reason: string) => http.post<FrontPage>(`/emr/front-pages/${id}/reopen`, { reason }),
  worklist: (q: { from?: string; to?: string; deptId?: string; keyword?: string; status?: string }) => http.get<FpWorklist>('/emr/front-pages/worklist', q),
}

export const caseApi = {
  byAdmission: (admissionId: string) => http.get<EmrCase>(`/emr/cases/admission/${admissionId}`),
  items: (enabledOnly = false) => http.get<ScoreItem[]>('/emr/score-items', { enabledOnly }),
  createItem: (f: ScoreItemForm) => http.post<ScoreItem>('/emr/score-items', f),
  updateItem: (id: string, f: ScoreItemForm) => http.put<ScoreItem>(`/emr/score-items/${id}`, f),
  worklist: (q: { from?: string; to?: string; deptId?: string; keyword?: string; status?: string }) => http.get<CaseWorklist>('/emr/final-qc/worklist', q),
  stats: (q: { from?: string; to?: string }) => http.get<CaseStats>('/emr/final-qc/stats', q),
  start: (admissionId: string) => http.post<EmrCase>(`/emr/final-qc/admission/${admissionId}/start`),
  recheck: (id: string) => http.post<EmrCase>(`/emr/final-qc/cases/${id}/recheck`),
  addDefect: (id: string, f: DefectForm) => http.post<EmrCase>(`/emr/final-qc/cases/${id}/defects`, f),
  updateDefect: (id: string, f: DefectForm) => http.put<EmrCase>(`/emr/final-qc/defects/${id}`, f),
  deleteDefect: (id: string) => http.del<EmrCase>(`/emr/final-qc/defects/${id}`),
  returnForFix: (id: string, comment?: string) => http.post<EmrCase>(`/emr/final-qc/cases/${id}/return`, { comment }),
  pass: (id: string, comment?: string) => http.post<EmrCase>(`/emr/final-qc/cases/${id}/pass`, { comment }),
  reopen: (id: string, comment: string) => http.post<EmrCase>(`/emr/final-qc/cases/${id}/reopen`, { comment }),
  verify: (defectId: string) => http.post<EmrCase>(`/emr/final-qc/defects/${defectId}/verify`),
  reject: (defectId: string, comment: string) => http.post<EmrCase>(`/emr/final-qc/defects/${defectId}/reject`, { comment }),
  fix: (defectId: string, comment?: string) => http.post<EmrCase>(`/emr/final-qc/defects/${defectId}/fix`, { comment }),
  mine: () => http.get<CaseMineRow[]>('/emr/final-qc/mine'),
  archived: (q: { from?: string; to?: string; deptId?: string; keyword?: string; diagnosis?: string; grade?: string }) => http.get<CaseWorkRow[]>('/emr/archive/search', q),
  archive: (admissionId: string) => http.post<EmrCase>(`/emr/archive/admission/${admissionId}`),
  unarchive: (admissionId: string, comment: string) => http.post<EmrCase>(`/emr/archive/admission/${admissionId}/revoke`, { comment }),
  access: (admissionId: string, purpose: string, remark?: string) => http.post<void>(`/emr/archive/admission/${admissionId}/access`, { purpose, remark }),
  accessLog: (q: { from?: string; to?: string; admissionId?: string }) => http.get<ArchiveAccessRow[]>('/emr/archive/access', q),
}

export const itemChargeApi = {
  list: (itemId: string) => http.get<ChargeLineVO[]>(`/catalog/items/${itemId}/charges`),
  save: (itemId: string, lines: { chargeType: string; chargeCode: string; qty: number }[]) => http.put<void>(`/catalog/items/${itemId}/charges`, lines),
}

export const codeMapApi = {
  list: (entityType: string, internalCode: string) => http.get<CodeMap[]>('/catalog/mappings', { entityType, internalCode }),
  save: (f: CodeMap) => (f.id ? http.put<CodeMap>(`/catalog/mappings/${f.id}`, f) : http.post<CodeMap>('/catalog/mappings', f)),
  status: (id: string, status: number) => http.post<void>(`/catalog/mappings/${id}/status/${status}`),
}

export const priceApi = {
  list: (q: Q) => http.get<Page<PriceListRow>>('/catalog/prices/list', q),
  records: (q: Q) => http.get<Page<PriceVO>>('/catalog/prices', q),
  history: (itemType: string, itemCode: string) => http.get<PriceVO[]>('/catalog/prices/history', { itemType, itemCode }),
  quote: (q: Q) => http.get<PriceQuote>('/catalog/prices/quote', q),
  submit: (f: Q) => http.post<PriceVO>('/catalog/prices', f),
  withdraw: (id: string) => http.post<void>(`/catalog/prices/${id}/withdraw`),
  approve: (id: string, comment?: string) => http.post<void>(`/catalog/prices/${id}/approve`, { comment }),
  reject: (id: string, comment: string) => http.post<void>(`/catalog/prices/${id}/reject`, { comment }),
  revoke: (id: string, comment: string) => http.post<void>(`/catalog/prices/${id}/revoke`, { comment }),
  approveBatch: (ids: string[], comment?: string) => http.post<number>('/catalog/prices/approve-batch', { ids, comment }),
}

export const importApi = {
  types: (group: string) => http.get<ImportTypeVO[]>('/import/types', { group }),
  template: (type: string) => http.download(`/import/${type}/template`),
  validate: (type: string, file: File) => http.upload<ImportResult>(`/import/${type}/validate`, file),
  commit: (type: string, file: File) => http.upload<ImportResult>(`/import/${type}/commit`, file),
  batches: (group: string, page: number, size: number) => http.get<Page<ImportBatchVO>>('/import/batches', { group, page, size }),
}

export interface PrintTemplateHistory { id: string; templateId: string; revision: number; paperWidth: number; paperHeight: number; content: string; createdAt: string; createdBy?: string }
export const printTemplateApi = {
  list: (bizType?: string) => http.get<PrintTemplateDto[]>('/print/templates', { bizType }),
  get: (id: string) => http.get<PrintTemplateDto>(`/print/templates/${id}`),
  create: (f: Partial<PrintTemplateDto>) => http.post<PrintTemplateDto>('/print/templates', f),
  copy: (id: string, code: string, name: string) => http.post<PrintTemplateDto>(`/print/templates/${id}/copy`, { code, name }),
  updateMeta: (id: string, f: Partial<PrintTemplateDto>) => http.put<PrintTemplateDto>(`/print/templates/${id}`, f),
  saveLayout: (id: string, f: { paperWidth: number; paperHeight: number; content: string }) => http.put<PrintTemplateDto>(`/print/templates/${id}/layout`, f),
  history: (id: string) => http.get<PrintTemplateHistory[]>(`/print/templates/${id}/history`),
  restore: (id: string, historyId: string) => http.post<PrintTemplateDto>(`/print/templates/${id}/history/${historyId}/restore`),
  setDefault: (id: string) => http.post<void>(`/print/templates/${id}/default`),
  status: (id: string, status: number) => http.post<void>(`/print/templates/${id}/status/${status}`),
}

// ---------------- 接口管理 / 模拟服务
export interface ExtLogQuery { page: number; size: number; system?: string; interfaceCode?: string; success?: boolean; keyword?: string; from?: string; to?: string }
export const extApi = {
  overview: () => http.get<ExtSystemVO[]>('/ext/overview'),
  logs: (q: ExtLogQuery) => http.get<Page<ExtLogRow>>('/ext/logs', q),
  log: (id: string) => http.get<ExtLogDetail>(`/ext/logs/${id}`),
  settings: (system: string) => http.get<ExtSettingVO[]>(`/ext/settings/${system}`),
  saveSettings: (system: string, values: Record<string, string>) => http.put<void>(`/ext/settings/${system}`, values),
}
export const simApi = {
  persons: () => http.get<SimPerson[]>('/sim/ins/persons'),
  createPerson: (f: Partial<SimPerson>) => http.post<SimPerson>('/sim/ins/persons', f),
  updatePerson: (id: string, f: Partial<SimPerson>) => http.put<SimPerson>(`/sim/ins/persons/${id}`, f),
  resetPerson: (id: string) => http.post<void>(`/sim/ins/persons/${id}/reset`),
  catalog: (page: number, size: number, keyword?: string) => http.get<Page<SimCatalogItem>>('/sim/ins/catalog', { page, size, keyword }),
  saveCatalog: (id: string, f: Pick<SimCatalogItem, 'chrgitmLv' | 'selfpayProp' | 'pricUplmtAmt'>) => http.put<SimCatalogItem>(`/sim/ins/catalog/${id}`, f),
  syncCatalog: () => http.post<{ created: number; updated: number }>('/sim/ins/catalog/sync'),
  settlements: () => http.get<SimSettle[]>('/sim/ins/settlements'),
  payOrders: () => http.get<SimPayOrder[]>('/sim/pay/orders'),
  payRefunds: () => http.get<SimPayRefund[]>('/sim/pay/refunds'),
  simulatePay: (tradeNo: string, channel: string) => http.post<void>(`/sim/pay/orders/${tradeNo}/pay?channel=${encodeURIComponent(channel)}`),
  simulateFail: (tradeNo: string) => http.post<void>(`/sim/pay/orders/${tradeNo}/fail`),
  invoices: () => http.get<SimInvoice[]>('/sim/einv/invoices'),
  invoice: (id: string) => http.get<SimInvoice>(`/sim/einv/invoices/${id}`),
  drill: (path: string, body?: object, params?: Record<string, string>) =>
    http.post<DrillStep[]>(`/sim/drill/${path}`, body, params ? { params } : undefined),
  examOrders: (system: 'LIS' | 'PACS') => http.get<SimExamOrder[]>(`/sim/exam/${system}/orders`),
  examAct: (id: string, f: { action: string; mode?: string; reason?: string }) => http.post<SimExamOrder>(`/sim/exam/orders/${id}/act`, f),
}

export const examApi = {
  collectQueue: (q: { status: 'PENDING' | 'DONE'; keyword?: string; date?: string }) => http.get<ExamOrderRow[]>('/exam/collect/queue', q),
  labels: (orderIds: string[]) => http.post<SpecimenLabel[]>('/exam/collect/labels', { orderIds }),
  collect: (orderIds: string[]) => http.post<ExamOrderRow[]>('/exam/collect', { orderIds }),
  reports: (q: Q) => http.get<Page<ExamOrderRow>>('/exam/reports', q),
  order: (id: string, visitId?: string, admissionId?: string) =>
    http.get<ExamDetail>(`/exam/orders/${id}`, visitId ? { visitId } : admissionId ? { admissionId } : undefined),
  recon: (date?: string) => http.get<ExamRecon>('/exam/recon', date ? { date } : undefined),
  refetch: (id: string) => http.post<ExamDetail>(`/exam/orders/${id}/refetch`),
  resend: (id: string) => http.post<ExamDetail>(`/exam/orders/${id}/resend`),
}

export const emrApi = {
  context: () => http.get<EmrContext>('/emr/context'),
  documents: (patientId: string) => http.get<EmrDocRow[]>('/emr/documents', { patientId }),
  document: (id: string) => http.get<EmrDocDetail>(`/emr/documents/${id}`),
  admissionDocuments: (admissionId: string) => http.get<EmrDocRow[]>(`/emr/admissions/${admissionId}/documents`),
  pendingSign: () => http.get<EmrPendingRow[]>('/emr/pending-sign'),
  create: (f: { patientId: string; docType: string; title: string; templateId?: string; content: string; visitId?: string; admissionId?: string }) => http.post<EmrDocDetail>('/emr/documents', f),
  sign: (id: string, f: { baseVersion: number; content: string }) => http.post<EmrDocDetail>(`/emr/documents/${id}/sign`, f),
  returnSign: (id: string, comment: string) => http.post<EmrDocDetail>(`/emr/documents/${id}/return`, { comment }),
  remove: (id: string) => http.del<void>(`/emr/documents/${id}`),
  reports: (q: { visitId?: string; admissionId?: string }) => http.get<ExamDetail[]>('/emr/reports', q),
  logs: (id: string) => http.get<EmrLogRow[]>(`/emr/documents/${id}/logs`),
  requestUnlock: (id: string, reason: string) => http.post<EmrDocDetail>(`/emr/documents/${id}/unlock-request`, { reason }),
  cancelUnlock: (reqId: string) => http.post<void>(`/emr/unlock-requests/${reqId}/cancel`),
  unlockRequests: (q: { status?: string; mine?: boolean }) => http.get<EmrUnlockRow[]>('/emr/unlock-requests', q),
  approveUnlock: (reqId: string, comment?: string) => http.post<void>(`/emr/unlock-requests/${reqId}/approve`, { comment: comment || null }),
  rejectUnlock: (reqId: string, comment: string) => http.post<void>(`/emr/unlock-requests/${reqId}/reject`, { comment }),
  qcSearch: (q: Record<string, unknown>) => http.get<Page<EmrQcRow>>('/emr/qc/documents', q),
  qcReturn: (id: string, comment: string) => http.post<EmrDocDetail>(`/emr/documents/${id}/qc-return`, { comment }),
  timeLimits: (admissionId: string) => http.get<EmrAdmissionCheck>(`/emr/admissions/${admissionId}/time-limits`),
  timeSummary: (ids: string[]) => http.get<Record<string, EmrTimeSummary>>('/emr/time-limits/summary', { ids: ids.join(',') }),
  myReminders: () => http.get<EmrReminder[]>('/emr/time-limits/mine'),
  qcRunning: (q: { deptId?: string; keyword?: string; issuesOnly?: boolean }) => http.get<EmrRunningRow[]>('/emr/qc/running', q),
  qcRules: () => http.get<EmrQcRule[]>('/emr/qc/rules'),
  updateQcRule: (id: string, f: { hours?: number | null; maxLen?: number | null; enabled?: boolean }) => http.put<EmrQcRule>(`/emr/qc/rules/${id}`, f),
  save: (id: string, f: { baseVersion: number; title?: string; content: string }) => http.put<EmrDocDetail>(`/emr/documents/${id}`, f),
  submit: (id: string, f: { baseVersion: number; title?: string; content: string }) => http.post<EmrDocDetail>(`/emr/documents/${id}/submit`, f),
  versions: (id: string) => http.get<EmrVersionRow[]>(`/emr/documents/${id}/versions`),
  version: (id: string, no: number) => http.get<EmrVersionDetail>(`/emr/documents/${id}/versions/${no}`),
  templates: (docType?: string) => http.get<EmrTemplateRow[]>('/emr/templates', { docType }),
  template: (id: string) => http.get<EmrTemplate>(`/emr/templates/${id}`),
  saveTemplate: (id: string | undefined, f: { docType: string; name: string; scope: string; content: string }) =>
    (id ? http.put<EmrTemplateRow>(`/emr/templates/${id}`, f) : http.post<EmrTemplateRow>('/emr/templates', f)),
}

export const opdApi = {
  settings: () => http.get<{ bookDays: number; payExpireMinutes: number; cancelSameDayOnly: boolean; checkInRequired: boolean }>('/opd/settings'),
  queue: (deptId?: string) => http.get<QueueBoard[]>('/opd/queue', { deptId }),
  signIn: (code: string) => http.post<QueueRow>('/opd/queue/check-in', { code }),
  undoSignIn: (visitId: string) => http.post<QueueRow>(`/opd/queue/${visitId}/undo-check-in`),
  call: (visitId: string) => http.post<QueueRow>(`/opd/queue/${visitId}/call`),
  callNext: (scheduleId: string) => http.post<QueueRow>(`/opd/queue/schedules/${scheduleId}/call-next`),
  recall: (visitId: string) => http.post<QueueRow>(`/opd/queue/${visitId}/recall`),
  miss: (visitId: string) => http.post<QueueRow>(`/opd/queue/${visitId}/miss`),
  priority: (visitId: string) => http.post<QueueRow>(`/opd/queue/${visitId}/priority`),
  assignRoom: (scheduleId: string, roomId: string | null) => http.put<void>(`/opd/schedules/${scheduleId}/room`, { roomId }),
  rooms: (deptId?: string, activeOnly = false) => http.get<OpdRoom[]>('/opd/rooms', { deptId, activeOnly }),
  saveRoom: (id: string | undefined, f: Partial<OpdRoom>) => (id ? http.put<OpdRoom>(`/opd/rooms/${id}`, f) : http.post<OpdRoom>('/opd/rooms', f)),
  roomStatus: (id: string, status: number) => http.put<void>(`/opd/rooms/${id}/status/${status}`),
  screen: (deptIds: string[]) => http.get<ScreenData>('/opd/screen', { deptIds: deptIds.join(',') }, { silent: true }),
  schedules: (q: { from: string; to: string; deptId?: string; doctorId?: string }) => http.get<OpdSchedule[]>('/opd/schedules', q),
  available: (date: string, deptId?: string) => http.get<OpdSchedule[]>('/opd/schedules/available', { date, deptId }),
  defaults: (deptId: string, doctorId?: string | null) =>
    http.get<{ clinicType: ClinicType; chargeItemCode: string }>('/opd/schedules/defaults', { deptId, doctorId: doctorId || undefined }),
  createSchedule: (f: ScheduleForm) => http.post<OpdSchedule>('/opd/schedules', f),
  updateSchedule: (id: string, f: ScheduleForm) => http.put<OpdSchedule>(`/opd/schedules/${id}`, f),
  deleteSchedule: (id: string) => http.del<void>(`/opd/schedules/${id}`),
  stopSchedule: (id: string, reason: string) => http.post<OpdVisit[]>(`/opd/schedules/${id}/stop`, { reason }),
  resumeSchedule: (id: string) => http.post<OpdSchedule>(`/opd/schedules/${id}/resume`),
  scheduleVisits: (id: string) => http.get<OpdVisit[]>(`/opd/schedules/${id}/visits`),
  generate: (f: { from: string; to: string; deptId?: string }) => http.post<{ created: number; skipped: number }>('/opd/schedules/generate', f),
  templates: (deptId?: string) => http.get<OpdTemplate[]>('/opd/templates', { deptId }),
  saveTemplate: (id: string | undefined, f: ScheduleForm) => (id ? http.put<void>(`/opd/templates/${id}`, f) : http.post<void>('/opd/templates', f)),
  templateStatus: (id: string, status: number) => http.put<void>(`/opd/templates/${id}/status/${status}`),
  deleteTemplate: (id: string) => http.del<void>(`/opd/templates/${id}`),
  insPerson: (f: { patientId: string; certType: string; certNo?: string }) => http.post<InsPerson>('/opd/insurance/person', f),
  book: (f: { patientId: string; slotId: string; source: string; remark?: string }) => http.post<OpdVisit>('/opd/visits/book', f),
  register: (f: { patientId: string; slotId: string; settleType: string; ins?: InsForm; remark?: string }) => http.post<RegResult>('/opd/visits/register', f),
  checkIn: (id: string, f: { settleType: string; ins?: InsForm }) => http.post<RegResult>(`/opd/visits/${id}/check-in`, f),
  cancelBooking: (id: string, reason?: string) => http.post<OpdVisit>(`/opd/visits/${id}/cancel-booking`, { reason }),
  cancelPayment: (id: string) => http.post<OpdVisit>(`/opd/visits/${id}/cancel-payment`),
  cancel: (id: string, reason: string) => http.post<RegResult>(`/opd/visits/${id}/cancel`, { reason }),
  visits: (q: Q) => http.get<Page<OpdVisit>>('/opd/visits', q),
  visit: (id: string) => http.get<RegResult>(`/opd/visits/${id}`),
}

export const billingApi = {
  get: (id: string) => http.get<SettlementVO>(`/billing/settlements/${id}`),
  printPatient: (id: string) =>
    http.get<{ name: string; patientNo: string; genderCode?: string; birthDate?: string; age?: string }>(`/billing/settlements/${id}/print-patient`),
  pay: (id: string, f: { method: 'CASH' | 'MOBILE'; received?: number; payMode?: 'NATIVE' | 'MICROPAY'; authCode?: string; acctUsed?: boolean }) =>
    http.post<SettlementVO>(`/billing/settlements/${id}/pay`, f),
  preSettle: (id: string, acctUsed: boolean) => http.post<SettlementVO>(`/billing/settlements/${id}/presettle?acctUsed=${acctUsed}`),
  refresh: (id: string) => http.post<SettlementVO>(`/billing/settlements/${id}/refresh`, undefined, { silent: true }),
  retryRefund: (id: string) => http.post<SettlementVO>(`/billing/settlements/${id}/retry-refund`),
  page: (q: Q) => http.get<Page<SettlementRow>>('/billing/settlements', q),
  cancel: (id: string) => http.post<SettlementVO>(`/billing/settlements/${id}/cancel`),
  discount: (id: string, f: DiscountForm) => http.post<SettlementVO>(`/billing/settlements/${id}/discount`, f),
  issueInvoice: (id: string) => http.post<SettlementVO>(`/billing/settlements/${id}/invoice`),
  retryInvoice: (invoiceId: string) => http.post<void>(`/billing/settlements/invoices/${invoiceId}/retry`),
  refundRequests: (id: string) => http.get<RefundRequest[]>(`/billing/settlements/${id}/refund-requests`),
  chargeSettings: () => http.get<{ discountMinRate: number; discountAuthMinRate: number; invoiceAuto: boolean }>('/billing/outpatient/settings'),
  pending: (patientId: string, visitId?: string) => http.get<PendingVisit[]>('/billing/outpatient/pending', { patientId, visitId }),
  create: (f: { patientId: string; visitId: string; chargeIds: string[]; settleType: 'SELF' | 'INSURANCE' }) =>
    http.post<SettlementVO>('/billing/outpatient/settlements', f),
}

export const refundApi = {
  page: (q: Q) => http.get<Page<RefundRequest>>('/billing/refunds', q),
  get: (id: string) => http.get<RefundRequest>(`/billing/refunds/${id}`),
  apply: (f: { settlementId: string; chargeIds: string[]; reason: string }) => http.post<RefundRequest>('/billing/refunds', f),
  review: (id: string, ok: boolean, comment?: string) => http.post<RefundRequest>(`/billing/refunds/${id}/review`, { ok, comment }),
  cancel: (id: string) => http.post<RefundRequest>(`/billing/refunds/${id}/cancel`),
  execute: (id: string) => http.post<RefundRequest>(`/billing/refunds/${id}/execute`),
}

export const dailyCloseApi = {
  preview: () => http.get<CloseSummary>('/billing/daily-close/preview'),
  submit: (f: { cashHanded: number; remark?: string }) => http.post<DailyClose>('/billing/daily-close', f),
  page: (q: Q) => http.get<Page<DailyClose>>('/billing/daily-close', q),
  get: (id: string) => http.get<DailyClose>(`/billing/daily-close/${id}`),
  confirm: (id: string, remark?: string) => http.post<DailyClose>(`/billing/daily-close/${id}/confirm`, { remark }),
}

export const clinicApi = {
  board: () => http.get<DoctorBoard>('/clinic/board'),
  callNext: (scheduleId: string) => http.post<QueueRow>(`/clinic/schedules/${scheduleId}/call-next`),
  call: (visitId: string) => http.post<QueueRow>(`/clinic/visits/${visitId}/call`),
  recall: (visitId: string) => http.post<QueueRow>(`/clinic/visits/${visitId}/recall`),
  receive: (visitId: string) => http.post<VisitContext>(`/clinic/visits/${visitId}/receive`),
  finish: (visitId: string) => http.post<{ visit: VisitContext; emrStatus?: string | null }>(`/clinic/visits/${visitId}/finish`),
  workspace: (visitId: string) => http.get<ClinicWorkspace>(`/clinic/visits/${visitId}`),
  history: (visitId: string) => http.get<HistoryVisit[]>(`/clinic/visits/${visitId}/history`),
  saveDiagnoses: (visitId: string, list: { code: string; main: boolean; suspected: boolean }[]) =>
    http.put<DiagnosisVO[]>(`/clinic/visits/${visitId}/diagnoses`, list),
  createRx: (visitId: string, f: RxForm) => http.post<RxVO>(`/clinic/visits/${visitId}/prescriptions`, f),
  updateRx: (rxId: string, f: RxForm) => http.put<RxVO>(`/clinic/prescriptions/${rxId}`, f),
  checkRx: (visitId: string, f: RxForm, rxId?: string) =>
    http.post<CheckResult>(`/clinic/visits/${visitId}/prescriptions/check${rxId ? `?rxId=${rxId}` : ''}`, f, { silent: true }),
  submitRx: (rxId: string, reasons: Record<string, string>, confirmed: boolean) =>
    http.post<SubmitResult>(`/clinic/prescriptions/${rxId}/submit`, { reasons, confirmed }),
  deleteRx: (rxId: string) => http.del<void>(`/clinic/prescriptions/${rxId}`),
  cancelRx: (rxId: string, reason: string) => http.post<RxVO>(`/clinic/prescriptions/${rxId}/cancel`, { reason }),
  drugStock: (rxKind: string, codes: string[]) => http.get<DrugAvailability | null>('/clinic/drug-stock', { rxKind, codes: codes.join(',') }, { silent: true }),
  createRequests: (visitId: string, f: { items: { itemCode: string; qty: number }[]; clinicalNote?: string }) =>
    http.post<RequestVO[]>(`/clinic/visits/${visitId}/requests`, f),
  cancelRequest: (id: string, reason: string) => http.post<RequestVO>(`/clinic/requests/${id}/cancel`, { reason }),
  orderSets: (kind?: string) => http.get<OrderSetVO[]>('/clinic/order-sets', { kind }),
  saveOrderSet: (id: string | undefined, f: { kind: string; name: string; scope: string; content: string }) =>
    (id ? http.put<OrderSetVO>(`/clinic/order-sets/${id}`, f) : http.post<OrderSetVO>('/clinic/order-sets', f)),
  deleteOrderSet: (id: string) => http.del<void>(`/clinic/order-sets/${id}`),
}

export const ruleApi = {
  interactions: (q?: { keyword?: string; status?: number }) => http.get<InteractionRule[]>('/rules/interactions', q),
  saveInteraction: (id: string | undefined, f: Partial<InteractionRule>) =>
    (id ? http.put<InteractionRule>(`/rules/interactions/${id}`, f) : http.post<InteractionRule>('/rules/interactions', f)),
  interactionStatus: (id: string, status: number) => http.put<void>(`/rules/interactions/${id}/status/${status}`),
  staffAbx: (staffId: string, level: string | null) => http.put<void>(`/org/staff/${staffId}/abx-level`, { level }),
}

export const pharmacyApi = {
  pharmacies: () => http.get<PharmacyVO[]>('/pharmacy/pharmacies'),
  ipdQueue: (pharmacyId: string) => http.get<PatientOrders[]>('/pharmacy/ipd-orders', { pharmacyId }),
  ipdReview: (pharmacyId: string, ids: string[], ok: boolean, comment?: string) =>
    http.post<IpOrder[]>('/pharmacy/ipd-orders/review', { pharmacyId, ids, ok, comment }),
  settings: () => http.get<{ preReview: boolean; rxValidDays: number }>('/pharmacy/settings'),
  drugs: (keyword: string) => http.get<PharmDrugOption[]>('/pharmacy/drugs', { keyword }),
  reviewQueue: (q: Q) => http.get<Page<PharmTask>>('/pharmacy/review/tasks', q),
  dispenseQueue: (q: Q) => http.get<Page<PharmTask>>('/pharmacy/dispense/tasks', q),
  task: (id: string) => http.get<PharmTaskDetail>(`/pharmacy/tasks/${id}`),
  review: (id: string, ok: boolean, comment?: string) => http.post<PharmTaskDetail>(`/pharmacy/tasks/${id}/review`, { ok, comment }),
  prepare: (id: string) => http.post<PharmTaskDetail>(`/pharmacy/tasks/${id}/prepare`),
  dispense: (id: string) => http.post<PharmTaskDetail>(`/pharmacy/tasks/${id}/dispense`),
  returnDrugs: (id: string, itemIds: string[], reason: string) => http.post<PharmTaskDetail>(`/pharmacy/tasks/${id}/return`, { itemIds, reason }),
  stock: (q: Q) => http.get<Page<StockRow>>('/pharmacy/stock', q),
  setting: (id: string, f: { location?: string | null; lowLimit?: number | null }) => http.put<StockRow>(`/pharmacy/stock/${id}`, f),
  logs: (q: Q) => http.get<Page<StockLogRow>>('/pharmacy/stock/logs', q),
  docs: (q: Q) => http.get<Page<StockDocVO>>('/pharmacy/stock/docs', q),
  doc: (id: string) => http.get<StockDocDetail>(`/pharmacy/stock/docs/${id}`),
  stockIn: (f: { pharmacyId: string; supplier?: string; remark?: string; lines: { drugCode: string; qty: number; unitType: 'BASE' | 'PACK'; remark?: string }[] }) =>
    http.post<StockDocDetail>('/pharmacy/stock/in', f),
  check: (f: { pharmacyId: string; remark?: string; lines: { drugCode: string; bookQty: number; actualQty: number; remark?: string }[] }) =>
    http.post<StockDocDetail>('/pharmacy/stock/check', f),
}

export const ipdApi = {
  settings: () => http.get<IpdSettings>('/ipd/settings'),
  issueNotice: (f: AdmitNoticeForm) => http.post<AdmitNotice>('/ipd/notices', f),
  cancelNotice: (id: string, reason: string) => http.post<AdmitNotice>(`/ipd/notices/${id}/cancel`, { reason }),
  pendingNotices: (keyword?: string) => http.get<AdmitNotice[]>('/ipd/notices/pending', { keyword }),
  notices: (patientId: string) => http.get<AdmitNotice[]>('/ipd/notices', { patientId }),
  notice: (id: string) => http.get<AdmitNotice>(`/ipd/notices/${id}`),
  insPerson: (f: { patientId: string; certType: string; certNo?: string }) => http.post<InsPerson>('/ipd/ins-person', f),
  admit: (f: AdmitForm) => http.post<Admission>('/ipd/admissions', f),
  admissions: (q: Q) => http.get<Page<Admission>>('/ipd/admissions', q),
  active: (patientId: string) => http.get<Admission | null>('/ipd/admissions/active', { patientId }),
  detail: (id: string) => http.get<AdmissionDetail>(`/ipd/admissions/${id}`),
  deposit: (id: string, amount: number) => http.post<SettlementVO>(`/ipd/admissions/${id}/deposits`, { amount }),
  refundDeposit: (id: string, settlementId: string, reason: string) => http.post<SettlementVO>(`/ipd/admissions/${id}/deposits/${settlementId}/refund`, { reason }),
  cancelDeposit: (id: string, settlementId: string) => http.post<void>(`/ipd/admissions/${id}/deposits/${settlementId}/cancel`),
  cancel: (id: string, reason: string) => http.post<Admission>(`/ipd/admissions/${id}/cancel`, { reason }),
  wardIn: (id: string, f: { bedId: string; doctorId?: string | null; nurseId?: string | null }) => http.post<Admission>(`/ipd/admissions/${id}/ward-in`, f),
  changeBed: (id: string, bedId: string) => http.post<Admission>(`/ipd/admissions/${id}/bed`, { bedId }),
  care: (id: string, f: { doctorId?: string | null; nurseId?: string | null }) => http.post<Admission>(`/ipd/admissions/${id}/care`, f),
  wards: () => http.get<Dept[]>('/ipd/wards'),
  board: (wardId: string) => http.get<WardBoard>(`/ipd/wards/${wardId}/board`),
  careOptions: (deptId: string, wardId: string) => http.get<{ doctors: StaffOption[]; nurses: StaffOption[] }>('/ipd/care-options', { deptId, wardId }),
  beds: (wardId: string) => http.get<Bed[]>('/ipd/beds', { wardId }),
  bedItems: () => http.get<BedItem[]>('/ipd/bed-items'),
  saveBed: (id: string | undefined, f: BedForm) => (id ? http.put<Bed>(`/ipd/beds/${id}`, f) : http.post<Bed>('/ipd/beds', f)),
  batchBeds: (f: BedBatchForm) => http.post<Bed[]>('/ipd/beds/batch', f),
  bedEnabled: (id: string, on: boolean) => http.post<Bed>(`/ipd/beds/${id}/${on ? 'enable' : 'disable'}`),
  // 住院医嘱
  orders: (id: string, view: 'ACTIVE' | 'ALL' = 'ACTIVE') => http.get<IpOrder[]>(`/ipd/admissions/${id}/orders`, { view }),
  orderLogs: (orderId: string) => http.get<IpOrderLog[]>(`/ipd/orders/${orderId}/logs`),
  orderItems: (category: string, keyword?: string) => http.get<IpItemOption[]>('/ipd/order-items', { category, keyword }),
  createOrders: (id: string, forms: IpOrderForm[]) => http.post<IpOrder[]>(`/ipd/admissions/${id}/orders`, forms),
  updateOrder: (orderId: string, f: IpOrderForm) => http.put<IpOrder>(`/ipd/orders/${orderId}`, f),
  deleteOrder: (orderId: string) => http.del<void>(`/ipd/orders/${orderId}`),
  checkOrders: (id: string, ids: string[]) => http.post<{ alerts: RuleAlert[] }>(`/ipd/admissions/${id}/orders/check`, { ids }),
  submitOrders: (id: string, ids: string[], reasons: Record<string, string> = {}, confirmed = false) =>
    http.post<IpSubmitResult>(`/ipd/admissions/${id}/orders/submit`, { ids, reasons, confirmed }),
  stopOrder: (orderId: string, f: { stopAt?: string | null; reason?: string | null }) => http.post<IpOrder[]>(`/ipd/orders/${orderId}/stop`, f),
  cancelOrder: (orderId: string, reason: string) => http.post<IpOrder[]>(`/ipd/orders/${orderId}/cancel`, { reason }),
  verifyQueue: (wardId: string) => http.get<PatientOrders[]>('/ipd/verify', { wardId }),
  verify: (ids: string[]) => http.post<IpOrder[]>('/ipd/verify', { ids }),
  rejectOrders: (ids: string[], reason: string) => http.post<IpOrder[]>('/ipd/verify/reject', { ids, reason }),
  verifyStop: (ids: string[]) => http.post<IpOrder[]>('/ipd/verify/stop', { ids }),
  // 转科、出院核对（1C 第 6 步）
  transferCheck: (id: string) => http.get<AdtCheck>(`/ipd/admissions/${id}/transfer-check`),
  transferOut: (id: string) => http.post<Admission>(`/ipd/admissions/${id}/transfer-out`),
  transferIn: (id: string, f: { bedId: string; doctorId?: string | null; nurseId?: string | null }) => http.post<Admission>(`/ipd/admissions/${id}/transfer-in`, f),
  transferCancel: (id: string, bedId?: string | null) => http.post<Admission>(`/ipd/admissions/${id}/transfer-cancel`, { bedId: bedId ?? null }),
  dischargeCheck: (id: string) => http.get<AdtCheck>(`/ipd/admissions/${id}/discharge-check`),
  discharge: (id: string) => http.post<Admission>(`/ipd/admissions/${id}/discharge`),
  dischargeCancel: (id: string, reason: string, bedId?: string | null) => http.post<Admission>(`/ipd/admissions/${id}/discharge-cancel`, { reason, bedId: bedId ?? null }),
}

/** 出院结算（住院处）与撤销审批（财务）。 */
export const ipSettleApi = {
  list: (q: Q) => http.get<Page<Admission>>('/ipd/settle', q),
  view: (id: string) => http.get<IpSettleView>(`/ipd/settle/${id}`),
  prepare: (id: string) => http.post<IpSettleView>(`/ipd/settle/${id}/prepare`),
  pay: (id: string, f: { method: string; received?: number | null; payMode?: string; authCode?: string; acctUsed?: boolean }) =>
    http.post<SettlementVO>(`/ipd/settle/${id}/pay`, f),
  refresh: (id: string, settlementId: string) => http.get<SettlementVO>(`/ipd/settle/${id}/settlements/${settlementId}/refresh`, undefined, { silent: true }),
  cancel: (id: string, reason?: string) => http.post<IpSettleView>(`/ipd/settle/${id}/cancel`, { reason }),
  applyUndo: (id: string, settlementId: string, reason: string) => http.post<IpUndo>(`/ipd/settle/${id}/undo`, { settlementId, reason }),
  undos: (q: { status?: string; from?: string; to?: string }) => http.get<IpUndo[]>('/ipd/settle/undo', q),
  approveUndo: (undoId: string, ok: boolean, comment?: string) => http.post<IpUndo>(`/ipd/settle/undo/${undoId}/approve`, { ok, comment }),
  cancelUndo: (undoId: string) => http.post<IpUndo>(`/ipd/settle/undo/${undoId}/cancel`),
  executeUndo: (undoId: string) => http.post<IpUndo>(`/ipd/settle/undo/${undoId}/execute`),
}

/** 危急值（EXM-04）。 */
export const criticalApi = {
  mine: () => http.get<CriticalVO[]>('/exam/critical/mine', undefined, { silent: true }),
  page: (q: Q) => http.get<Page<CriticalVO>>('/exam/critical', q),
  handle: (id: string, measure: string) => http.post<CriticalVO>(`/exam/critical/${id}/handle`, { measure }),
  read: (id: string) => http.post<CriticalVO>(`/exam/critical/${id}/read`),
}

/** 医嘱执行（护士）。 */
export const execApi = {
  list: (q: { wardId?: string; admissionId?: string; date?: string; types?: string; status?: string }) => http.get<PatientExecs[]>('/ipd/exec', q),
  wristband: (code: string) => http.get<PatientExecs>('/ipd/exec/wristband', { code }, { silent: true }),
  scan: (admissionId: string, barcode: string) => http.post<IpExec[]>('/ipd/exec/scan', { admissionId, barcode }, { silent: true }),
  done: (ids: string[], reason?: string) => http.post<IpExec[]>('/ipd/exec/done', { ids, reason }),
  skip: (ids: string[], reason: string) => http.post<IpExec[]>('/ipd/exec/skip', { ids, reason }),
  undo: (ids: string[], reason: string) => http.post<IpExec[]>('/ipd/exec/undo', { ids, reason }),
  prn: (orderId: string) => http.post<IpExec>(`/ipd/exec/prn/${orderId}`),
  labels: (ids: string[]) => http.post<ExecLabels>('/ipd/exec/labels', { ids }),
}

/** 住院药房：病区领药 / 退药申请，药房发药 / 退药确认。 */
type RangeQ = { from?: string; to?: string; status?: string }
export const drugReqApi = {
  preview: (wardId: string, kind: DrugReqKind, planDate?: string) => http.get<DrugReqItem[]>('/ipd/drug-req/preview', { wardId, kind, planDate }),
  submit: (f: DrugReqForm) => http.post<DrugReq[]>('/ipd/drug-req', f),
  list: (wardId: string, q: RangeQ = {}) => http.get<DrugReq[]>('/ipd/drug-req', { wardId, ...q }),
  detail: (id: string) => http.get<DrugReqDetail>(`/ipd/drug-req/${id}`),
  cancel: (id: string, reason: string) => http.post<DrugReq>(`/ipd/drug-req/${id}/cancel`, { reason }),
  returnable: (wardId: string) => http.get<ReturnableDrug[]>('/ipd/drug-req/returnable', { wardId }),
  submitReturn: (f: DrugReturnForm) => http.post<DrugReturn[]>('/ipd/drug-req/returns', f),
  returns: (wardId: string, q: RangeQ = {}) => http.get<DrugReturn[]>('/ipd/drug-req/returns', { wardId, ...q }),
  returnDetail: (id: string) => http.get<DrugReturnDetail>(`/ipd/drug-req/returns/${id}`),
  cancelReturn: (id: string) => http.post<DrugReturn>(`/ipd/drug-req/returns/${id}/cancel`),
  // 药房
  pharmacyReqs: (pharmacyId: string, q: RangeQ = {}) => http.get<DrugReq[]>('/pharmacy/ipd-dispense', { pharmacyId, ...q }),
  dispense: (id: string, shortItemIds: string[]) => http.post<DrugReqDetail>(`/pharmacy/ipd-dispense/${id}/dispense`, { shortItemIds }),
  pharmacyReturns: (pharmacyId: string, q: RangeQ = {}) => http.get<DrugReturn[]>('/pharmacy/ipd-returns', { pharmacyId, ...q }),
  confirmReturn: (id: string) => http.post<DrugReturnDetail>(`/pharmacy/ipd-returns/${id}/confirm`),
  rejectReturn: (id: string, reason: string) => http.post<DrugReturn>(`/pharmacy/ipd-returns/${id}/reject`, { reason }),
}

/** 护理文书：体温单、一般护理记录。 */
export const feeApi = {
  patients: (wardId: string) => http.get<Admission[]>('/ipd/fees/patients', { wardId }),
  detail: (admissionId: string, q: { from?: string; to?: string; category?: string } = {}) => http.get<FeeDetail>(`/ipd/fees/${admissionId}`, q),
  items: (keyword?: string) => http.get<FeeItemOption[]>('/ipd/fees/items', { keyword }),
  add: (admissionId: string, f: FeeAddForm) => http.post<FeeRow[]>(`/ipd/fees/${admissionId}/add`, f),
  reverse: (admissionId: string, chargeId: string, qty: number, reason: string) => http.post<FeeRow>(`/ipd/fees/${admissionId}/reverse`, { chargeId, qty, reason }),
  dailyList: (f: { wardId?: string; admissionIds?: string[]; date?: string }) => http.post<DailyList[]>('/ipd/fees/daily-list', f),
  runDaily: (admissionId?: string) => http.post<DailyRunResult>('/ipd/fees/run-daily', undefined, { params: { admissionId } }),
}

export const nursingApi = {
  chart: (admissionId: string, from?: string, to?: string) => http.get<VitalChartData>(`/nursing/admissions/${admissionId}/vitals`, { from, to }),
  createVital: (admissionId: string, f: VitalForm) => http.post<Vital>(`/nursing/admissions/${admissionId}/vitals`, f),
  updateVital: (id: string, f: VitalForm) => http.put<Vital>(`/nursing/vitals/${id}`, f),
  deleteVital: (id: string) => http.del<void>(`/nursing/vitals/${id}`),
  wardSheet: (wardId: string, measureAt: string) => http.get<VitalWardRow[]>(`/nursing/wards/${wardId}/vitals`, { measureAt }),
  batch: (wardId: string, measureAt: string, rows: { admissionId: string; vital: VitalForm }[]) =>
    http.post<number>('/nursing/vitals/batch', { wardId, measureAt, rows }),
  records: (admissionId: string, includeVoided = false) => http.get<NursingRecord[]>(`/nursing/admissions/${admissionId}/records`, { includeVoided }),
  createRecord: (admissionId: string, f: NursingRecordForm) => http.post<NursingRecord>(`/nursing/admissions/${admissionId}/records`, f),
  updateRecord: (id: string, f: NursingRecordForm) => http.put<NursingRecord>(`/nursing/records/${id}`, f),
  voidRecord: (id: string, reason: string) => http.post<NursingRecord>(`/nursing/records/${id}/void`, { reason }),
}

/** 护理评估：入院评估单、Barthel、Braden、Morse、疼痛。 */
export const assessApi = {
  scales: () => http.get<AssessScale[]>('/nursing/assess-scales'),
  saveRules: (rules: AssessRuleForm[]) => http.put<AssessScale[]>('/nursing/assess-rules', rules),
  ward: (wardId: string) => http.get<AssessWardRow[]>(`/nursing/wards/${wardId}/assess`),
  patient: (admissionId: string, includeVoided = false) => http.get<PatientAssess>(`/nursing/admissions/${admissionId}/assess`, { includeVoided }),
  create: (admissionId: string, f: AssessForm) => http.post<Assessment>(`/nursing/admissions/${admissionId}/assess`, f),
  createAdmission: (admissionId: string, f: { assessAt: string; extra: Record<string, unknown>; scales: AssessForm[] }) =>
    http.post<Assessment[]>(`/nursing/admissions/${admissionId}/assess/admission`, f),
  update: (id: string, f: AssessForm) => http.put<Assessment>(`/nursing/assess/${id}`, f),
  void: (id: string, reason: string) => http.post<Assessment>(`/nursing/assess/${id}/void`, { reason }),
}

export const storeApi = {
  stores: () => http.get<StoreVO[]>('/store/stores'),
  items: (kind: string, keyword: string) => http.get<StoreItem[]>('/store/items', { kind, keyword }),
  suppliers: (q: Q) => http.get<Page<Supplier>>('/store/suppliers', q),
  supplierOptions: (kind: string, keyword?: string) => http.get<Supplier[]>('/store/suppliers/options', { kind, keyword }),
  createSupplier: (f: SupplierForm) => http.post<Supplier>('/store/suppliers', f),
  updateSupplier: (id: string, f: SupplierForm) => http.put<Supplier>(`/store/suppliers/${id}`, f),
  supplierStatus: (id: string, status: number) => http.put<Supplier>(`/store/suppliers/${id}/status`, { status }),
  inDocs: (q: Q) => http.get<Page<StoreDoc>>('/store/in', q),
  inPending: () => http.get<Record<string, number | string>>('/store/in/pending'),
  inDoc: (id: string) => http.get<StoreDocDetail>(`/store/in/${id}`),
  createIn: (f: StoreInForm) => http.post<StoreDocDetail>('/store/in', f),
  updateIn: (id: string, f: StoreInForm) => http.put<StoreDocDetail>(`/store/in/${id}`, f),
  submitIn: (id: string) => http.post<StoreDocDetail>(`/store/in/${id}/submit`),
  withdrawIn: (id: string) => http.post<StoreDocDetail>(`/store/in/${id}/withdraw`),
  cancelIn: (id: string, reason: string) => http.post<StoreDocDetail>(`/store/in/${id}/cancel`, { reason }),
  reviewIn: (id: string) => http.post<StoreDocDetail>(`/store/in/${id}/review`),
  rejectIn: (id: string, reason: string) => http.post<StoreDocDetail>(`/store/in/${id}/reject`, { reason }),
  summary: (q: Q) => http.get<Page<StoreSummary>>('/store/stock/summary', q),
  lots: (q: Q) => http.get<Page<StoreLot>>('/store/stock/lots', q),
  logs: (q: Q) => http.get<Page<StoreLog>>('/store/stock/logs', q),
  // 库房一侧：请领处理、出库、退库接收、退供应商、报损
  lotOptions: (q: Q) => http.get<StoreLot[]>('/store/lots/options', q),
  todo: (storeId: string) => http.get<Record<string, number | string>>('/store/todo', { storeId }),
  reqs: (q: Q) => http.get<Page<StoreReq>>('/store/req', q),
  req: (id: string) => http.get<StoreReqDetail>(`/store/req/${id}`),
  issue: (reqId: string) => http.post<StoreXDetail>(`/store/req/${reqId}/issue`),
  closeReq: (reqId: string, reason: string) => http.post<StoreReq>(`/store/req/${reqId}/close`, { reason }),
  outDocs: (q: Q) => http.get<Page<StoreXDoc>>('/store/out', q),
  outDoc: (id: string) => http.get<StoreXDetail>(`/store/out/${id}`),
  createOut: (f: LotDocForm) => http.post<StoreXDetail>('/store/out', f),
  updateOut: (id: string, f: LotDocForm) => http.put<StoreXDetail>(`/store/out/${id}`, f),
  outAct: (id: string, act: 'submit' | 'withdraw' | 'review') => http.post<StoreXDetail>(`/store/out/${id}/${act}`),
  outReason: (id: string, act: 'cancel' | 'reject', reason: string) => http.post<StoreXDetail>(`/store/out/${id}/${act}`, { reason }),
  receiveRet: (id: string) => http.post<StoreXDetail>(`/store/ret/${id}/receive`),
  refuseRet: (id: string, reason: string) => http.post<StoreXDetail>(`/store/ret/${id}/refuse`, { reason }),
  writeoffs: (q: Q) => http.get<Page<StoreXDoc>>('/store/writeoff', q),
  writeoff: (id: string) => http.get<StoreXDetail>(`/store/writeoff/${id}`),
  createWriteoff: (type: string, f: LotDocForm) => http.post<StoreXDetail>(`/store/writeoff/${type}`, f),
  updateWriteoff: (id: string, f: LotDocForm) => http.put<StoreXDetail>(`/store/writeoff/${id}`, f),
  writeoffAct: (id: string, act: 'submit' | 'withdraw' | 'review') => http.post<StoreXDetail>(`/store/writeoff/${id}/${act}`),
  writeoffReason: (id: string, act: 'cancel' | 'reject', reason: string) => http.post<StoreXDetail>(`/store/writeoff/${id}/${act}`, { reason }),
  // 药房一侧
  pharmStores: () => http.get<StoreVO[]>('/store/pharm/stores'),
  pharmTodo: (pharmacyId: string) => http.get<Record<string, number | string>>('/store/pharm/todo', { pharmacyId }),
  pharmReqs: (q: Q) => http.get<Page<StoreReq>>('/store/pharm/req', q),
  createReq: (f: ReqForm) => http.post<StoreReq>('/store/pharm/req', f),
  updateReq: (id: string, f: ReqForm) => http.put<StoreReq>(`/store/pharm/req/${id}`, f),
  reqAct: (id: string, act: 'submit' | 'withdraw') => http.post<StoreReq>(`/store/pharm/req/${id}/${act}`),
  cancelReq: (id: string, reason: string) => http.post<StoreReq>(`/store/pharm/req/${id}/cancel`, { reason }),
  pharmDocs: (q: Q) => http.get<Page<StoreXDoc>>('/store/pharm/docs', q),
  receiveOut: (id: string) => http.post<StoreXDetail>(`/store/pharm/out/${id}/receive`),
  refuseOut: (id: string, reason: string) => http.post<StoreXDetail>(`/store/pharm/out/${id}/refuse`, { reason }),
  createRet: (f: RetForm) => http.post<StoreXDetail>('/store/pharm/ret', f),
  updateRet: (id: string, f: RetForm) => http.put<StoreXDetail>(`/store/pharm/ret/${id}`, f),
  submitRet: (id: string) => http.post<StoreXDetail>(`/store/pharm/ret/${id}/submit`),
  cancelRet: (id: string, reason: string) => http.post<StoreXDetail>(`/store/pharm/ret/${id}/cancel`, { reason }),
  pharmLots: (q: Q) => http.get<PharmLot[]>('/pharmacy/stock/lots', q),
  pharmTrace: (lotId: string) => http.get<PharmTrace>(`/pharmacy/stock/lots/${lotId}/trace`),
  pharmReconcile: (pharmacyId: string) => http.get<PharmReconcile>('/pharmacy/stock/reconcile', { pharmacyId }),
  trace: (stockId: string) => http.get<StoreTrace>(`/store/stock/lots/${stockId}/trace`),
  reconcile: (storeId: string, kind: string) => http.get<StoreReconcile>('/store/stock/reconcile', { storeId, kind }),
  // 1E 第 4 步：盘点（base = 'store' 药库 / 'pharmacy' 药房）
  checks: (base: 'store' | 'pharmacy', q: Q) => http.get<Page<StockCheck>>(`/${base}/checks`, q),
  check: (base: 'store' | 'pharmacy', id: string) => http.get<StockCheckDetail>(`/${base}/checks/${id}`),
  createCheck: (base: 'store' | 'pharmacy', f: CheckCreateForm) => http.post<StockCheckDetail>(`/${base}/checks`, f),
  saveCounts: (base: 'store' | 'pharmacy', id: string, lines: CheckCountLine[], remark?: string | null) =>
    http.put<StockCheckDetail>(`/${base}/checks/${id}/counts`, { lines, remark }),
  checkAct: (base: 'store' | 'pharmacy', id: string, act: 'fill-book' | 'submit' | 'withdraw' | 'review') =>
    http.post<StockCheckDetail>(`/${base}/checks/${id}/${act}`),
  checkReason: (base: 'store' | 'pharmacy', id: string, act: 'cancel' | 'reject', reason: string) =>
    http.post<StockCheckDetail>(`/${base}/checks/${id}/${act}`, { reason }),
  // 上下限、采购计划
  limits: (storeId: string, kind: string, keyword?: string) => http.get<StoreLimit[]>('/store/limits', { storeId, kind, keyword }),
  saveLimit: (f: StoreLimitForm) => http.put<StoreLimit>('/store/limits', f),
  suggest: (storeId: string, kind: string) => http.get<PlanSuggest[]>('/store/plans/suggest', { storeId, kind }),
  plans: (q: Q) => http.get<Page<StorePlan>>('/store/plans', q),
  plan: (id: string) => http.get<StorePlanDetail>(`/store/plans/${id}`),
  createPlan: (f: PlanForm) => http.post<StorePlanDetail>('/store/plans', f),
  updatePlan: (id: string, f: PlanForm) => http.put<StorePlanDetail>(`/store/plans/${id}`, f),
  planAct: (id: string, act: 'submit' | 'withdraw' | 'review') => http.post<StorePlanDetail>(`/store/plans/${id}/${act}`),
  planReason: (id: string, act: 'cancel' | 'reject' | 'close', reason: string) => http.post<StorePlanDetail>(`/store/plans/${id}/${act}`, { reason }),
  // 预警、进销存、调价损益
  alerts: (storeId: string, kind: string) => http.get<StoreAlerts>('/store/alerts', { storeId, kind }),
  pharmAlerts: (pharmacyId: string) => http.get<PharmAlerts>('/pharmacy/stock/alerts', { pharmacyId }),
  ledger: (q: Q) => http.get<LedgerReport>('/store/report/ledger', q),
  ledgerExport: (q: Q) => http.download('/store/report/ledger/export', q),
  pharmLedger: (q: Q) => http.get<LedgerReport>('/pharmacy/report/ledger', q),
  pharmLedgerExport: (q: Q) => http.download('/pharmacy/report/ledger/export', q),
  priceAdj: (q: Q) => http.get<PriceAdjPage>('/store/price-adj', q),
  runPriceAdj: () => http.post<{ created: number }>('/store/price-adj/run'),
}

/** 1E 第 5 步：耗材科室领用。物资库一侧 /store/dept/...，科室一侧 /material/...。 */
export const deptMaterialApi = {
  // 物资库一侧
  consumers: () => http.get<DeptOption[]>('/store/dept/consumers'),
  storeTodo: (storeId: string) => http.get<Record<string, number | string>>('/store/dept/todo', { storeId }),
  storeReqs: (q: Q) => http.get<Page<DeptReq>>('/store/dept/reqs', q),
  req: (id: string) => http.get<DeptReqDetail>(`/store/dept/reqs/${id}`),
  issue: (reqId: string) => http.post<StoreXDetail>(`/store/dept/reqs/${reqId}/issue`),
  closeReq: (reqId: string, reason: string) => http.post<DeptReq>(`/store/dept/reqs/${reqId}/close`, { reason }),
  storeDocs: (q: Q) => http.get<Page<StoreXDoc>>('/store/dept/docs', q),
  doc: (id: string) => http.get<StoreXDetail>(`/store/dept/docs/${id}`),
  createOut: (f: LotDocForm) => http.post<StoreXDetail>('/store/dept/out', f),
  updateOut: (id: string, f: LotDocForm) => http.put<StoreXDetail>(`/store/dept/out/${id}`, f),
  outAct: (id: string, act: 'submit' | 'withdraw' | 'review') => http.post<StoreXDetail>(`/store/dept/out/${id}/${act}`),
  outReason: (id: string, act: 'cancel' | 'reject', reason: string) => http.post<StoreXDetail>(`/store/dept/out/${id}/${act}`, { reason }),
  receiveRet: (id: string) => http.post<StoreXDetail>(`/store/dept/ret/${id}/receive`),
  refuseRet: (id: string, reason: string) => http.post<StoreXDetail>(`/store/dept/ret/${id}/refuse`, { reason }),
  consume: (q: Q) => http.get<ConsumeReport>('/store/consume', q),
  consumeExport: (q: Q) => http.download('/store/consume/export', q),
  consumeStores: () => http.get<StoreVO[]>('/store/consume/stores'),
  // 科室一侧
  myDepts: () => http.get<DeptOption[]>('/material/depts'),
  stores: () => http.get<StoreVO[]>('/material/stores'),
  items: (keyword?: string) => http.get<StoreItem[]>('/material/items', { keyword }),
  deptTodo: (deptId: string) => http.get<Record<string, number | string>>('/material/todo', { deptId }),
  deptReqs: (q: Q) => http.get<Page<DeptReq>>('/material/reqs', q),
  createReq: (f: DeptReqForm) => http.post<DeptReq>('/material/reqs', f),
  updateReq: (id: string, f: DeptReqForm) => http.put<DeptReq>(`/material/reqs/${id}`, f),
  reqAct: (id: string, act: 'submit' | 'withdraw') => http.post<DeptReq>(`/material/reqs/${id}/${act}`),
  cancelReq: (id: string, reason: string) => http.post<DeptReq>(`/material/reqs/${id}/cancel`, { reason }),
  deptDocs: (q: Q) => http.get<Page<StoreXDoc>>('/material/docs', q),
  receiveOut: (id: string) => http.post<StoreXDetail>(`/material/out/${id}/receive`),
  refuseOut: (id: string, reason: string) => http.post<StoreXDetail>(`/material/out/${id}/refuse`, { reason }),
  returnable: (deptId: string, keyword?: string) => http.get<DeptReturnable[]>('/material/returnable', { deptId, keyword }),
  createRet: (f: DeptRetForm) => http.post<StoreXDetail>('/material/ret', f),
  updateRet: (id: string, f: DeptRetForm) => http.put<StoreXDetail>(`/material/ret/${id}`, f),
  submitRet: (id: string) => http.post<StoreXDetail>(`/material/ret/${id}/submit`),
  cancelRet: (id: string, reason: string) => http.post<StoreXDetail>(`/material/ret/${id}/cancel`, { reason }),
}

/** 1E 第 6 步：设备资产。设备科 / 财务一侧 /asset/...，科室一侧 /material/assets...。 */
export const assetApi = {
  categories: (activeOnly = false) => http.get<AssetCategory[]>('/asset/categories', { activeOnly }),
  createCategory: (f: AssetCategoryForm) => http.post<AssetCategory>('/asset/categories', f),
  updateCategory: (id: string, f: AssetCategoryForm) => http.put<AssetCategory>(`/asset/categories/${id}`, f),
  depts: () => http.get<DeptOption[]>('/asset/depts'),
  cards: (q: Q) => http.get<AssetCardPage>('/asset/cards', q),
  cardsExport: (q: Q) => http.download('/asset/cards/export', q),
  cardOptions: (keyword?: string, deptId?: string) => http.get<AssetCard[]>('/asset/cards/options', { keyword, deptId }),
  card: (id: string) => http.get<AssetCardDetail>(`/asset/cards/${id}`),
  create: (f: AssetCardForm) => http.post<AssetCard[]>('/asset/cards', f),
  update: (id: string, f: AssetCardForm) => http.put<AssetCard>(`/asset/cards/${id}`, f),
  move: (id: string, act: 'assign' | 'transfer' | 'return', f: AssetMoveForm) => http.post<AssetCard>(`/asset/cards/${id}/${act}`, f),
  repairs: (q: Q) => http.get<AssetRepairPage>('/asset/repairs', q),
  createRepair: (f: AssetReportForm) => http.post<AssetRepair>('/asset/repairs', f),
  acceptRepair: (id: string) => http.post<AssetRepair>(`/asset/repairs/${id}/accept`),
  finishRepair: (id: string, f: AssetFinishForm) => http.post<AssetRepair>(`/asset/repairs/${id}/finish`, f),
  cancelRepair: (id: string, reason: string) => http.post<AssetRepair>(`/asset/repairs/${id}/cancel`, { reason }),
  scraps: (q: Q) => http.get<AssetScrapPage>('/asset/scraps', q),
  applyScrap: (f: AssetScrapForm) => http.post<AssetScrap>('/asset/scraps', f),
  approveScrap: (id: string, remark?: string) => http.post<AssetScrap>(`/asset/scraps/${id}/approve`, { remark }),
  rejectScrap: (id: string, remark: string) => http.post<AssetScrap>(`/asset/scraps/${id}/reject`, { remark }),
  cancelScrap: (id: string, reason: string) => http.post<AssetScrap>(`/asset/scraps/${id}/cancel`, { reason }),
  depPeriods: () => http.get<AssetDepPeriod[]>('/asset/dep/periods'),
  depSummary: (period: string) => http.get<AssetDepSummary>('/asset/dep/summary', { period }),
  depDetails: (q: Q) => http.get<Page<AssetDepDetail>>('/asset/dep/details', q),
  depExport: (q: Q) => http.download('/asset/dep/export', q),
  depLogs: (period?: string) => http.get<AssetDepLog[]>('/asset/dep/logs', { period }),
  depRun: (period: string) => http.post<AssetDepRunResult>('/asset/dep/run', { period }),
  depUndo: (period: string) => http.post<AssetDepRunResult>('/asset/dep/undo', { period }),
  // 科室一侧
  myDepts: () => http.get<DeptOption[]>('/material/assets/depts'),
  deptCards: (q: Q) => http.get<AssetCardPage>('/material/assets', q),
  deptOptions: (deptId: string, keyword?: string) => http.get<AssetCard[]>('/material/assets/options', { deptId, keyword }),
  deptCard: (id: string) => http.get<AssetCardDetail>(`/material/assets/${id}`),
  deptRepairs: (q: Q) => http.get<AssetRepairPage>('/material/asset-repairs', q),
  deptReport: (f: AssetReportForm) => http.post<AssetRepair>('/material/asset-repairs', f),
  deptCancelRepair: (id: string, reason: string) => http.post<AssetRepair>(`/material/asset-repairs/${id}/cancel`, { reason }),
  deptScraps: (q: Q) => http.get<AssetScrapPage>('/material/asset-scraps', q),
  deptApplyScrap: (f: AssetScrapForm) => http.post<AssetScrap>('/material/asset-scraps', f),
  deptCancelScrap: (id: string, reason: string) => http.post<AssetScrap>(`/material/asset-scraps/${id}/cancel`, { reason }),
}

/** 1F 运营管理：财务核算（只读报表）。 */
export const opsApi = {
  income: (q: Q) => http.get<OpsIncomeReport>('/ops/finance/income', q),
  incomeExport: (q: Q) => http.download('/ops/finance/income/export', q),
  matrix: (q: Q) => http.get<OpsMatrix>('/ops/finance/matrix', q),
  matrixExport: (q: Q) => http.download('/ops/finance/matrix/export', q),
  daily: (date: string) => http.get<OpsDailyReport>('/ops/finance/daily', { date }),
  dailyExport: (date: string) => http.download('/ops/finance/daily/export', { date }),
  monthly: (month: string) => http.get<OpsMonthlyReport>('/ops/finance/monthly', { month }),
  monthlyExport: (month: string) => http.download('/ops/finance/monthly/export', { month }),
  closes: (q: Q) => http.get<OpsCloseReport>('/ops/finance/closes', q),
  closesExport: (q: Q) => http.download('/ops/finance/closes/export', q),
  overview: (q: Q) => http.get<OpsOverview>('/ops/report/overview', q),
  overviewExport: (q: Q) => http.download('/ops/report/overview/export', q),
  costReport: (period: string) => http.get<OpsCostReport>('/ops/cost/report', { period }),
  costExport: (period: string) => http.download('/ops/cost/report/export', { period }),
  costDepts: () => http.get<OpsCostDept[]>('/ops/cost/depts'),
  costCalc: (period: string) => http.post<OpsCostReport>('/ops/cost/calc', undefined, { params: { period } }),
  costLock: (period: string) => http.post<OpsCostPeriod>('/ops/cost/lock', undefined, { params: { period } }),
  costUnlock: (period: string, reason: string) => http.post<OpsCostPeriod>('/ops/cost/unlock', { reason }, { params: { period } }),
  costAdd: (f: OpsCostManualForm) => http.post<OpsCostItem>('/ops/cost/manual', f),
  costUpdate: (id: string, f: OpsCostManualForm) => http.put<OpsCostItem>(`/ops/cost/manual/${id}`, f),
  costDelete: (id: string) => http.del<void>(`/ops/cost/manual/${id}`),
  costCopy: (period: string) => http.post<OpsCostItem[]>('/ops/cost/manual/copy', undefined, { params: { period } }),
  perfRules: () => http.get<OpsPerfRule[]>('/ops/perf/rules'),
  perfRuleAdd: (f: OpsPerfRuleForm) => http.post<OpsPerfRule>('/ops/perf/rules', f),
  perfRuleUpdate: (id: string, f: OpsPerfRuleForm) => http.put<OpsPerfRule>(`/ops/perf/rules/${id}`, f),
  perfStaff: () => http.get<OpsPerfStaffOption[]>('/ops/perf/staff'),
  perfSheet: (period: string) => http.get<OpsPerfSheet>('/ops/perf/sheet', { period }),
  perfExport: (period: string) => http.download('/ops/perf/sheet/export', { period }),
  perfCalc: (period: string) => http.post<OpsPerfSheet>('/ops/perf/calc', undefined, { params: { period } }),
  perfLock: (period: string) => http.post<OpsCostPeriod>('/ops/perf/lock', undefined, { params: { period } }),
  perfUnlock: (period: string, reason: string) => http.post<OpsCostPeriod>('/ops/perf/unlock', { reason }, { params: { period } }),
  perfScore: (period: string, deptId: string, score: number) => http.put<OpsPerfSheet>('/ops/perf/score', { period, deptId, score }),
  perfAdjustAdd: (f: OpsPerfAdjustForm) => http.post<OpsPerfAdjust>('/ops/perf/adjust', f),
  perfAdjustUpdate: (id: string, f: OpsPerfAdjustForm) => http.put<OpsPerfAdjust>(`/ops/perf/adjust/${id}`, f),
  perfAdjustDelete: (id: string) => http.del<void>(`/ops/perf/adjust/${id}`),
}

export const hrApi = {
  profiles: (q: Q) => http.get<HrProfileList>('/hr/profiles', q),
  profilesExport: (q: Q) => http.download('/hr/profiles/export', q),
  profile: (staffId: string) => http.get<HrProfileDetail>(`/hr/profiles/${staffId}`),
  saveProfile: (staffId: string, f: HrProfileForm) => http.put<HrProfileDetail>(`/hr/profiles/${staffId}`, f),
  certAdd: (f: HrCertForm) => http.post<HrCert>('/hr/certs', f),
  certUpdate: (id: string, f: HrCertForm) => http.put<HrCert>(`/hr/certs/${id}`, f),
  certDelete: (id: string) => http.del<void>(`/hr/certs/${id}`),
  shifts: () => http.get<HrShift[]>('/hr/shifts'),
  shiftAdd: (f: HrShiftForm) => http.post<HrShift>('/hr/shifts', f),
  shiftUpdate: (id: string, f: HrShiftForm) => http.put<HrShift>(`/hr/shifts/${id}`, f),
  rosterDepts: () => http.get<HrRosterDept[]>('/hr/roster/depts'),
  week: (deptId: string, date: string) => http.get<HrWeek>('/hr/roster/week', { deptId, date }),
  weekExport: (deptId: string, date: string) => http.download('/hr/roster/week/export', { deptId, date }),
  setCell: (deptId: string, weekStart: string, staffId: string, date: string, shiftIds: string[]) =>
    http.put<HrWeek>('/hr/roster/cell', { deptId, weekStart, staffId, date, shiftIds }),
  copy: (deptId: string, date: string) => http.post<HrCopyResult>('/hr/roster/copy', undefined, { params: { deptId, date } }),
  publish: (deptId: string, date: string) => http.post<HrWeek>('/hr/roster/publish', undefined, { params: { deptId, date } }),
  unpublish: (deptId: string, date: string, reason: string) => http.post<HrWeek>('/hr/roster/unpublish', { reason }, { params: { deptId, date } }),
  my: (from: string, to: string) => http.get<HrMyItem[]>('/hr/roster/my', { from, to }),
}

/** 离线应急：local 只在应急服务器可用，admin 在主系统处理回传与对账。 */
export const emgApi = {
  mode: () => http.get<EmgModeInfo>('/public/emg/mode', undefined, { silent: true }),
  status: () => http.get<EmgSyncStatus>('/emg/local/status'),
  sync: () => http.post<{ counts: string }>('/emg/local/sync', undefined, { timeout: 120000 }),
  localLogs: () => http.get<EmgSyncLog[]>('/emg/local/logs'),
  options: () => http.get<EmgOptions>('/emg/local/options'),
  patients: (keyword: string) => http.get<EmgPatientHit[]>('/emg/local/patients', { keyword }),
  schedules: (date?: string) => http.get<EmgScheduleRow[]>('/emg/local/schedules', { date }),
  register: (f: EmgRegForm) => http.post<EmgBill>('/emg/local/register', f),
  visits: (q: { emgPatientId?: string | null; mainPatientId?: string | null }) => http.get<EmgVisit[]>('/emg/local/visits', q),
  items: (keyword: string, type?: string) => http.get<EmgItemHit[]>('/emg/local/items', { keyword, type }),
  charge: (f: EmgChargeForm) => http.post<EmgBill>('/emg/local/bills', f),
  bills: (q: { date?: string; status?: string; keyword?: string; dispense?: string; pharmacyId?: string }) => http.get<EmgBill[]>('/emg/local/bills', q),
  bill: (id: string) => http.get<EmgBill>(`/emg/local/bills/${id}`),
  refund: (id: string, reason: string) => http.post<EmgBill>(`/emg/local/bills/${id}/refund`, { reason }),
  dispense: (id: string, pharmacyId: string) => http.post<EmgBill>(`/emg/local/bills/${id}/dispense?pharmacyId=${pharmacyId}`),
  summary: (from?: string, to?: string) => http.get<EmgSummary>('/emg/local/summary', { from, to }),
  pending: () => http.get<EmgUploadRow[]>('/emg/local/upload/pending'),
  sent: () => http.get<EmgSentBatch[]>('/emg/local/upload/batches'),
  upload: (billIds: string[]) => http.post<EmgUploadOutcome>('/emg/local/upload', { billIds }, { timeout: 120000 }),
  servers: () => http.get<EmgServerRow[]>('/emg/admin/servers'),
  logs: (serverCode?: string) => http.get<EmgLogRow[]>('/emg/admin/logs', { serverCode }),
  batches: (q: { serverCode?: string; status?: string }) => http.get<EmgBatchRow[]>('/emg/admin/batches', q),
  batch: (id: string) => http.get<EmgBatchDetail>(`/emg/admin/batches/${id}`),
  resolve: (emgPatientId: string, f: EmgResolveForm) => http.put<EmgPatientCheck>(`/emg/admin/patients/${emgPatientId}/resolve`, f),
  post: (id: string) => http.post<EmgPostResult>(`/emg/admin/batches/${id}/post`),
  recon: (serverCode: string) => http.get<EmgRecon>('/emg/admin/recon', { serverCode }),
  reconExport: (serverCode: string) => http.download('/emg/admin/recon/export', { serverCode }),
}
