export interface MenuNode {
  code: string; name: string; nameEn?: string; type: 'MENU' | 'BUTTON'; path?: string; icon?: string
  grantKind: string; children: MenuNode[]
}
export interface Me {
  userId: string; username: string; displayName: string; staffId?: string; roles: string[]; roleNames: { code: string; name: string; nameEn?: string }[]; roleKinds: string[]
  permissions: string[]; scopeDeptIds: string[]; locale: 'zh-CN' | 'en-US'; mustChangePassword: boolean; menus: MenuNode[]
  mustEnrollMfa: boolean
}
/** 登录结果：mfaRequired 时 token 为空，凭 mfaTicket 提交动态码完成登录。 */
export interface LoginResult { token?: string; mustChangePassword: boolean; mfaRequired: boolean; mfaTicket?: string; mustEnrollMfa: boolean }
export interface MfaStatus { enabled: boolean; enabledAt?: string; required: boolean; recoveryLeft: number }
export interface MfaSetup { secret: string; uri: string; account: string; issuer: string }
export interface AuditChainBreak { kind: 'GAP' | 'LINK' | 'HASH' | 'TAIL'; seq?: string; id?: string; createdAt?: string; action?: string; username?: string }
export interface AuditChainReport {
  ok: boolean; checked: number; headSeq: string; headHash: string; chainStartedAt?: string; legacy: number; unchained: number
  breakCount: number; breaks: AuditChainBreak[]
}
export interface SealIssue { bizType: string; bizId: string; label?: string; state: string; sealedAt?: string }
export interface SealReport { bizType: string; checked: number; ok: number; tampered: number; unsealed: number; issues: SealIssue[] }
export interface IntegrityCheckResult {
  runId: string; kind: string; ok: boolean; startedAt: string; finishedAt: string; audit: AuditChainReport
  rewind?: { lastCheckedSeq: string; reason: 'SHORTER' | 'REWRITTEN' } | null; seals: SealReport[]
}
export interface IntegrityRun { id: string; kind: string; ok: boolean; startedAt: string; finishedAt?: string; operatorName?: string; summary: Record<string, unknown> }
export interface AuditRetention { total: number; oldest?: string; retainMonths: number; retainFrom: string; covered: boolean; deletable: boolean }
export interface SealStatus { bizType: string; bizId: string; state: 'OK' | 'TAMPERED' | 'UNSEALED' | 'VOID' | 'MISSING'; sealedAt?: string; baseline: boolean }
export interface DictItem { id: string; typeCode: string; itemCode: string; name: string; nameEn?: string; sortNo: number; status: number }
export interface DictType { typeCode: string; name: string; nameEn?: string; standardRef?: string; editable: number; sortNo: number }
export interface Institution {
  id: string; code: string; name: string; nameEn?: string; shortName?: string; grade?: string; hospType?: string
  ownership?: string; address?: string; phone?: string
}
export interface Dept {
  id?: string; code?: string; name: string; nameEn?: string; pinyin?: string; deptCategory: string; unitType: string
  parentId?: string | null; outpatient?: number; inpatient?: number; location?: string; phone?: string; sortNo?: number; status?: number
  directorId?: string | null
}
export interface Staff {
  id: string; code: string; name: string; nameEn?: string; genderCode?: string; birthDate?: string; deptId?: string
  staffType: string; titleCode?: string; licenseNo?: string; licenseExpiry?: string; licenseStatus: string
  licenseDaysLeft?: number; idNoMasked?: string; phoneMasked?: string; entryDate?: string; status: number; abxLevel?: string | null
}
export interface UserRow {
  id: string; username: string; displayName: string; staffId?: string; staffName?: string; staffCode?: string
  deptName?: string; deptNameEn?: string; status: string; lockedUntil?: string; mustChangePwd: number
  lastLoginAt?: string; lastLoginIp?: string; roleNames?: string; roleNamesEn?: string; createdAt: string
  mfaEnabled?: number
}
export interface Role {
  id: string; code: string; name: string; nameEn?: string; roleKind: string; builtin: number; remark?: string; status: number
}
export interface Param { paramKey: string; paramValue: string; valueType: 'STRING' | 'INT' | 'BOOL'; category: string; name: string; nameEn?: string; updatedAt: string }
export interface AuditLog {
  id: string; userId?: string; username?: string; action: string; module?: string; targetType?: string; targetId?: string
  detail?: string; ip?: string; userAgent?: string; success: number; errorMsg?: string; createdAt: string
}
export interface Patient {
  id: string; patientNo: string; name: string; genderCode: string; birthDate?: string; age?: string; idTypeCode?: string
  idNoMasked?: string; phoneMasked?: string; addressMasked?: string; nationalityCode?: string; ethnicityCode?: string
  maritalCode?: string; occupationCode?: string; bloodAboCode?: string; contactName?: string; contactRelation?: string
  contactPhoneMasked?: string; insuranceType?: string; insuranceNo?: string; allergy: boolean; allergyStatus: AllergyStatus; temporary: boolean
  mergedIntoId?: string; status: number; createdAt: string
}
export interface PatientForm {
  name: string; genderCode?: string; birthDate?: string; idTypeCode?: string; idNo?: string | null; phone?: string | null
  address?: string | null; nationalityCode?: string; ethnicityCode?: string; maritalCode?: string; occupationCode?: string
  bloodAboCode?: string; contactName?: string; contactRelation?: string; contactPhone?: string | null
  insuranceType?: string; insuranceNo?: string; reason?: string
  /** 仅建档时 */
  allergyStatus?: AllergyStatus; allergies?: AllergyForm[]
}
export type AllergyStatus = 'UNKNOWN' | 'NONE' | 'HAS'
export interface Allergy {
  id: string; patientId: string; allergenType: string; allergenCode?: string; allergenName: string; reaction?: string
  severity?: string; source?: string; createdAt: string
}
export interface AllergyForm { allergenType: string; allergenCode?: string | null; allergenName: string; reaction?: string; severity?: string; source?: string }
export type HistoryCategory = 'DISEASE' | 'SURGERY' | 'TRAUMA' | 'TRANSFUSION' | 'FAMILY' | 'INFECTIOUS' | 'VACCINATION'
export interface HistoryEntry {
  id: string; category: HistoryCategory; itemCode?: string | null; itemName: string; relation?: string | null
  occurTime?: string | null; chronic: number; detail?: string | null; createdAt: string
  /** 关联字典的标准编码（疾病 ICD-10、手术 ICD-9-CM-3） */
  stdCode?: string | null
}
export interface HistoryForm { category: HistoryCategory; itemCode?: string | null; itemName: string; relation?: string | null; occurTime?: string | null; chronic?: boolean; detail?: string | null }
export interface HealthProfile {
  smoking?: string | null; smokingDetail?: string | null; drinking?: string | null; drinkingDetail?: string | null; personalNote?: string | null
  pregnancies?: number | null; births?: number | null; obstetricNote?: string | null; menarcheAge?: number | null
  cycleDays?: string | null; periodDays?: string | null; lmp?: string | null; menopause?: number | boolean | null
  menopauseAge?: number | null; menstrualNote?: string | null
}
export interface PatientHealth { history: HistoryEntry[]; profile: HealthProfile | null; denied: HistoryCategory[] }
export interface PatientChange { id: string; changeType: string; fieldName?: string; oldValue?: string; newValue?: string; reason?: string; createdAt: string; createdByName?: string | null }
export interface DuplicateCandidate { patient: Patient; reason: string }

// ---------- 医疗字典 ----------
export interface CatalogRow {
  id?: string; code?: string; name: string; nameEn?: string | null; pinyin?: string; status?: number
  currentPrice?: number | null; externalCode?: string | null; externalSystem?: string | null; chargeLines?: number
  [k: string]: unknown
}
export interface CodeMap {
  id?: string; entityType: string; internalCode: string; codeSystem: string; codeVersion: string; externalCode: string
  externalName?: string | null; relation?: string; needsReview?: number; isDefault?: number; effectiveFrom?: string | null
  effectiveTo?: string | null; remark?: string | null; status?: number
}
export interface ChargeLineVO {
  chargeType: 'CHARGE' | 'MATERIAL'; chargeCode: string; name?: string; nameEn?: string; unit?: string; qty: number
  unitPrice?: number | null; amount?: number | null; status: number
}
export interface PriceVO {
  id: string; itemType: string; itemCode: string; itemName?: string; itemNameEn?: string; unit?: string; packUnit?: string
  packQty?: number; priceVersion?: string; packPrice?: number | null; unitPrice: number; insurancePrice?: number | null
  effectiveFrom: string; effectiveTo?: string | null; status: string; phase?: string | null; reason?: string
  submittedByName?: string; submittedAt?: string; reviewedByName?: string; reviewedAt?: string; reviewComment?: string
  effectiveOnApproval?: boolean
}
export interface PriceItemInfo {
  itemType: string; code: string; name: string; nameEn?: string; spec?: string; unit: string; packUnit?: string
  packQty?: number; priceDecimals: number; qtyDecimals: number; status: number
}
export interface PriceListRow { item: PriceItemInfo; current?: PriceVO | null; next?: PriceVO | null; pendingCount: number }
export interface PriceQuote {
  itemType: string; itemCode: string; itemName: string; unit: string; qty: number; priceId: string; priceVersion: string
  unitPrice: number; insurancePrice?: number | null; amount: number; selfPayExcess: number
}

export type ImportKind = 'TEXT' | 'INT' | 'DECIMAL' | 'DATE' | 'DATETIME' | 'BOOL' | 'ENUM' | 'DICT'
export interface ImportColumn {
  key: string; zh: string; en: string; kind: ImportKind; isRequired: boolean; newOnly?: boolean; maxLen: number
  options: { code: string; zh: string; en?: string }[]; dictType?: string; hintZh?: string; hintEn?: string
}
export interface ImportTypeVO { code: string; group: string; name: string; columns: ImportColumn[]; notes: string[] }
export interface ImportRowError { row: number; column?: string | null; message: string }
export interface ImportResult {
  type: string; total: number; created: number; updated: number; errorRows: number
  errors: ImportRowError[]; committed: boolean; ignoredColumns: string[]
}
export interface ImportBatchVO {
  id: string; typeCode: string; typeName: string; fileName: string; totalRows: number; createdRows: number
  updatedRows: number; createdByName?: string; createdAt: string
}

// ---------------- 接口管理 / 模拟服务（INT-01/02/03）
export interface ExtSystemVO { code: string; mode: 'SIM' | 'REAL'; todayTotal: string; todayFailed: string; avgMs: string }
export interface ExtSettingVO { key: string; type: string; value: string; defaultValue: string; labelZh: string; labelEn: string }
export interface ExtLogRow {
  id: string; systemCode: string; direction: 'OUT' | 'IN'; interfaceCode: string; bizType?: string; bizKey?: string; msgId?: string
  success: boolean; errCode?: string; errMsg?: string; durationMs: number; createdAt: string
}
export interface ExtLogDetail extends Omit<ExtLogRow, 'success'> { success: number; requestBody?: string; responseBody?: string }
export interface DrillStep { code: string; ok: boolean; ms: number; error?: string; result?: unknown }
export interface SimPerson {
  id: string; psnNo: string; certno: string; cardSn?: string; ecardNo?: string; psnName: string; gend: string; brdy: string
  insutype: string; psnType: string; insuplcAdmdvs: string; empName?: string; acctBalc: number; insuStas: string
  accYear?: number; accDedc: number; accPool: number; remark?: string
}
export interface SimCatalogItem { id: string; medListCodg: string; name: string; listType?: string; chrgitmLv: string; selfpayProp: number; pricUplmtAmt?: number }
export interface SimSettle {
  id: string; setlId: string; mdtrtId: string; psnNo: string; insutype: string; medfeeSumamt: number; fundPaySumamt: number
  acctPay: number; psnCashPay: number; refdSetlFlag: string; origSetlId?: string; setlTime: string
}
export interface SimPayOrder {
  id: string; outTradeNo: string; tradeNo: string; tradeType: string; channel?: string; totalFee: string; refundFeeTotal: string
  state: string; errCode?: string; paidAt?: string; expireAt?: string; notifyStatus: string; notifyCount: number; createdAt: string
}
export interface SimPayRefund { id: string; outTradeNo: string; outRefundNo: string; refundId: string; refundFee: string; status: string; refundedAt?: string }
export interface SimInvoice {
  id: string; reqNo: string; invoiceNo: string; invoiceType: 'BLUE' | 'RED'; status: string; origInvoiceNo?: string; buyerType: string
  buyerName: string; buyerTaxNo?: string; totalAmount: number; taxAmount: number; itemsJson?: string; remark?: string; redReason?: string; issuedAt: string
}

// ---------- 电子病历（原型） ----------
export interface EmrValue { text: string; code?: string | null; type?: string | null }
export interface EmrContext {
  doctorName: string; deptId?: string; deptName?: string; deptNameEn?: string; canEditShared: boolean
  titleCode?: string | null; canSign: boolean; signDocTypes: string[]; ipdTypes: string[]
}
export type EmrStatus = 'DRAFT' | 'PENDING_SIGN' | 'SUBMITTED'
export interface EmrDocRow {
  id: string; docType: string; title: string; status: EmrStatus; versionNo: number; authorName: string
  createdAt: string; updatedAt: string; submittedAt?: string; visitId?: string | null; admissionId?: string | null
  recordAt?: string | null; authorTitle?: string | null; signerName?: string | null; signerTitle?: string | null
  signedAt?: string | null; signComment?: string | null; mine: boolean; canSign: boolean
  /** 最近一次回到草稿：SIGN 上级医师退回 / QC 质控退回 / UNLOCK 解锁 */
  returnType?: 'SIGN' | 'QC' | 'UNLOCK' | null; returnedByName?: string | null; returnedAt?: string | null
}
export interface EmrDocDetail extends Omit<EmrDocRow, 'createdAt'> {
  patientId: string; content: string; structured: Record<string, EmrValue>; intact: boolean; canEdit: boolean; needsSign: boolean
  unlockRequest?: { id: string; reason: string; requestedName: string; createdAt: string } | null
  canRequestUnlock: boolean; canQc: boolean; archived: boolean
}
export type EmrUnlockStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'CANCELLED'
export interface EmrUnlockRow {
  id: string; documentId: string; patientId: string; patientName: string; admissionId?: string | null; admissionNo?: string | null
  deptId?: string | null; deptName?: string | null; deptNameEn?: string | null; docType: string; docTitle: string; reason: string
  status: EmrUnlockStatus; requestedName: string; createdAt: string; handledName?: string | null; handledAt?: string | null; handleComment?: string | null
}
export interface EmrLogRow { action: string; versionNo: number; statusAfter: string; operatorName: string; comment?: string | null; createdAt: string }
export interface EmrQcRow {
  doc: EmrDocRow; patientId: string; patientName: string; patientNo: string; admissionNo?: string | null; deptName?: string | null
  deptNameEn?: string | null; bedNo?: string | null; unlockPending: boolean
}
/** 书写时限 / 内容检查结果（EMR-06/08） */
export type EmrTlState = 'DONE' | 'LATE' | 'DUE' | 'SOON' | 'OVERDUE' | 'DEFECT'
export interface EmrTlItem {
  ruleCode: string; kind: 'TIME' | 'FIELD'; docType: string; name: string; nameEn: string; anchor?: string | null; illState?: string | null
  hours?: number | null; state: EmrTlState; anchorAt?: string | null; deadline?: string | null; doneAt?: string | null; docId?: string | null
  docTitle?: string | null; docStatus?: EmrStatus | null; conceptId?: string | null; length?: number | null; maxLen?: number | null
}
export interface EmrTimeSummary { overdue: number; late: number; soon: number; defect: number }
export interface EmrAdmissionCheck { admissionId: string; illState?: string | null; summary: EmrTimeSummary; items: EmrTlItem[] }
export interface EmrReminder {
  admissionId: string; patientId: string; patientName: string; admissionNo: string; bedNo?: string | null; wardName?: string | null
  wardNameEn?: string | null; item: EmrTlItem
}
export interface EmrRunningRow {
  admissionId: string; admissionNo: string; patientId: string; patientName: string; genderCode?: string | null; age?: string | null
  deptId: string; deptName: string; deptNameEn?: string | null; wardName?: string | null; wardNameEn?: string | null; bedNo?: string | null
  doctorName?: string | null; doctorNameEn?: string | null; status: string; wardInAt?: string | null; dischargedAt?: string | null; days: number
  illState?: string | null; summary: EmrTimeSummary; items: EmrTlItem[]
}
export interface EmrQcRule {
  id: string; code: string; kind: 'TIME' | 'FIELD'; docType: string; anchor?: string | null; illState?: string | null; hours?: number | null
  conceptId?: string | null; maxLen?: number | null; name: string; nameEn: string; basis?: string | null; enabled: boolean
}
export interface EmrPendingRow {
  doc: EmrDocRow; patientId: string; patientName: string; admissionNo?: string | null; bedNo?: string | null
  wardName?: string | null; wardNameEn?: string | null
}
export interface EmrVersionRow { versionNo: number; changeType: 'CREATE' | 'SAVE' | 'SUBMIT' | 'REVIEW' | 'SIGN'; editorName: string; createdAt: string; intact: boolean }
export interface EmrVersionDetail extends EmrVersionRow { content: string; structured: Record<string, EmrValue> }
export interface EmrTemplateRow { id: string; docType: string; name: string; scope: 'HOSPITAL' | 'DEPT' | 'PERSONAL'; mine: boolean }
export interface EmrTemplate { id: string; docType: string; name: string; scope: string; content: string }

// ---------------------------------------------------------------- 门诊排班、挂号、收费
export type Period = 'AM' | 'PM' | 'EVE'
export type ClinicType = 'GENERAL' | 'ASSOCIATE' | 'CHIEF' | 'EXPERT' | 'EMERGENCY'
export type VisitStatus = 'BOOKED' | 'PAYING' | 'REGISTERED' | 'WAITING' | 'CALLED' | 'MISSED' | 'IN_PROGRESS' | 'FINISHED' | 'CANCELLED' | 'NO_SHOW'
export interface OpdSlot { id: string; seqNo: number; startTime: string; endTime: string; capacity: number; used: number; noStart: number }
export interface OpdSchedule {
  id: string; deptId: string; doctorId?: string | null; doctorName?: string | null; doctorNameEn?: string | null; titleCode?: string | null
  workDate: string; period: Period; startTime: string; endTime: string; slotMinutes: number; slotCapacity: number
  clinicType: ClinicType; chargeItemCode: string; chargeItemName?: string | null; fee?: number | null
  status: 'OPEN' | 'STOPPED'; stopReason?: string | null; capacity: number; used: number; slots: OpdSlot[]; roomId?: string | null
}
export interface OpdTemplate {
  id: string; deptId: string; doctorId?: string | null; doctorName?: string | null; doctorNameEn?: string | null; titleCode?: string | null
  weekday: number; period: Period; startTime: string; endTime: string; slotMinutes: number; slotCapacity: number
  clinicType: ClinicType; chargeItemCode: string; status: number; remark?: string | null; roomId?: string | null
}
export interface ScheduleForm {
  deptId?: string; doctorId?: string | null; weekday?: number; workDate?: string; period: Period; startTime: string; endTime: string
  slotMinutes: number; slotCapacity: number; clinicType?: ClinicType | ''; chargeItemCode?: string; remark?: string; roomId?: string | null
}
export interface OpdVisit {
  id: string; visitNo: string; patientId: string; patientNo: string; patientName: string; genderCode?: string; birthDate?: string; age?: string
  deptId: string; deptName: string; deptNameEn?: string | null; deptLocation?: string | null
  doctorId?: string | null; doctorName?: string | null; doctorNameEn?: string | null; scheduleId: string; slotId: string
  visitDate: string; period: Period; slotStart: string; slotEnd: string; queueNo?: number | null; clinicType: ClinicType
  status: VisitStatus; source: 'WINDOW' | 'PHONE'; booked: boolean; bookedAt?: string | null; registeredAt?: string | null
  cancelledAt?: string | null; cancelReason?: string | null; settleType?: 'SELF' | 'INSURANCE' | null; settlementId?: string | null
  settleStatus?: string | null; totalAmount?: number | null; selfPay?: number | null; insPsnNo?: string | null; remark?: string | null; createdAt: string
}
export interface ChargeRowVO {
  id: string; itemType: string; itemCode: string; itemName: string; spec?: string | null; unit?: string | null; qty: number
  unitPrice: number; amount: number; feeCategory?: string | null; status: string
  sourceType?: string | null; sourceId?: string | null; refundSettlementId?: string | null
}
export interface PaymentVO {
  id: string; method: 'CASH' | 'MOBILE' | 'INS_FUND' | 'INS_ACCT' | 'DEPOSIT'; amount: number; received?: number | null; changeAmount?: number | null
  payMode?: 'NATIVE' | 'MICROPAY' | null; outTradeNo?: string | null; channel?: string | null; codeUrl?: string | null
  expireAt?: string | null; status: 'PENDING' | 'SUCCESS' | 'FAILED' | 'CLOSED'; paidAt?: string | null; errorMsg?: string | null
}
export interface SettlementVO {
  id: string; settleNo: string; kind: 'CHARGE' | 'REFUND'; origSettlementId?: string | null; patientId: string; visitId?: string | null
  bizType: string; settleType: 'SELF' | 'INSURANCE'; status: string; totalAmount: number; fundPay: number; acctPay: number; selfPay: number
  discountAmount: number; paidSelf: number; cashierName?: string | null; settledAt?: string | null; insSettled: boolean
  remark?: string | null; charges: ChargeRowVO[]; payments: PaymentVO[]
  discountRate?: number | null; discountAuthName?: string | null; discountReason?: string | null; dailyCloseId?: string | null
  invoices: InvoiceVO[]
}
export interface InvoiceVO {
  id: string; invoiceType: 'BLUE' | 'RED'; invoiceNo?: string | null; status: 'PENDING' | 'ISSUED' | 'FAILED' | 'RED' | 'VOID'
  totalAmount: number; issuedAt?: string | null; fileUrl?: string | null; errorMsg?: string | null; redReason?: string | null
}

// ---------------- 门诊收费
export interface PendingCharge {
  id: string; itemType: string; itemCode: string; itemName: string; spec?: string | null; unit?: string | null; qty: number
  unitPrice: number; amount: number; chargeTime: string
}
export interface PendingSource {
  sourceType: 'RX' | 'REQ'; sourceId: string; kind?: string | null; no?: string | null; doctorName?: string | null; amount: number
  charges: PendingCharge[]; blocked?: 'PENDING_REVIEW' | 'REJECTED' | 'EXPIRED' | 'CLOSED' | null
}
export interface PendingVisit {
  visitId: string; visitNo: string; visitDate: string; deptName?: string | null; deptNameEn?: string | null; doctorName?: string | null
  doctorNameEn?: string | null; settleType: 'SELF' | 'INSURANCE'; amount: number; sources: PendingSource[]; pendingSettlementIds: string[]
}
export interface DiscountForm { rate: number; reason?: string; authUsername?: string; authPassword?: string }
export interface SettlementRow {
  id: string; settleNo: string; kind: 'CHARGE' | 'REFUND'; origSettlementId?: string | null; bizType: string; settleType: 'SELF' | 'INSURANCE'
  status: string; patientId: string; patientName?: string | null; patientNo?: string | null; totalAmount: number; discountAmount: number
  insurancePay: number; selfPay: number; cashierName?: string | null; settledAt?: string | null; createdAt: string
  invoiceNo?: string | null; invoiceStatus?: string | null; dailyCloseId?: string | null
}
export type RefundStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'DONE' | 'CANCELLED'
export interface RefundItem { chargeId: string; itemName: string; spec?: string | null; unit?: string | null; qty: number; amount: number; chargeStatus: string }
export interface RefundRequest {
  id: string; requestNo: string; settlementId: string; settleNo: string; patientId: string; patientName?: string | null; patientNo?: string | null
  amount: number; reason: string; status: RefundStatus; applicantName?: string | null; createdAt: string; approverName?: string | null
  approvedAt?: string | null; approveComment?: string | null; refundSettlementId?: string | null; refundSettleNo?: string | null
  refundSelfPay?: number | null; estRefund?: number | null; estUnknown?: boolean; doneAt?: string | null; mine: boolean; items: RefundItem[]
}
export interface CloseLine { group: 'BIZ' | 'METHOD' | 'FEE'; key: string; count: number; amount: number }
export interface CloseSummary {
  startAt?: string | null; endAt?: string | null; chargeCount: number; refundCount: number; totalAmount: number; discountAmount: number
  fundPay: number; acctPay: number; selfPay: number; cashAmount: number; mobileAmount: number; paymentTotal: number; diff: number
  invoiceCount: number; redCount: number; invoiceFailed: number; pendingSettlements: number; pendingRefunds: number; lines: CloseLine[]
}
export interface DailyClose {
  id: string; closeNo: string; cashierId: string; cashierName: string; startAt?: string | null; endAt: string; chargeCount: number
  refundCount: number; totalAmount: number; discountAmount: number; fundPay: number; acctPay: number; cashAmount: number; mobileAmount: number
  cashHanded: number; cashDiff: number; invoiceCount: number; redCount: number; status: 'SUBMITTED' | 'CONFIRMED'
  confirmedName?: string | null; confirmedAt?: string | null; remark?: string | null; lines: CloseLine[]
}
export interface RegResult { visit: OpdVisit; settlement: SettlementVO | null }
export interface InsPerson {
  psnNo: string; psnName: string; gend?: string; brdy?: string; certnoMasked?: string; nameMatches: boolean
  insuinfo: { insutype: string; psnType?: string; balc?: number; psnInsuStas?: string; insuplcAdmdvs?: string; empName?: string }[]
}
export interface InsForm { certType: string; certNo?: string; psnNo: string; insutype: string }

// ---------------------------------------------------------------- 分诊叫号
export interface OpdRoom { id: string; deptId: string; code: string; name: string; nameEn?: string | null; location?: string | null; sortNo: number; status: number }
export interface QueueRow {
  visitId: string; visitNo: string; queueNo: number; patientId: string; patientNo: string; patientName: string; genderCode?: string; age?: string
  allergy: boolean; slotStart: string; slotEnd: string; status: VisitStatus; priority: boolean; booked: boolean; checkedInAt?: string | null
  calledAt?: string | null; callCount: number; missedAt?: string | null; late: boolean
}
export interface QueueBoard {
  scheduleId: string; deptId: string; deptName: string; deptNameEn?: string | null; doctorId?: string | null; doctorName?: string | null
  doctorNameEn?: string | null; titleCode?: string | null; period: Period; startTime: string; endTime: string; clinicType: ClinicType
  status: 'OPEN' | 'STOPPED'; roomId?: string | null; roomName?: string | null; roomNameEn?: string | null
  registered: number; waiting: number; called: number; missed: number; inProgress: number; rows: QueueRow[]
}
export interface ScreenItem { queueNo: number; nameMasked: string }
export interface ScreenData {
  now: string
  calls: { id: string; queueNo: number; nameMasked: string; roomName?: string | null; roomNameEn?: string | null; deptName: string; deptNameEn?: string | null; kind: 'CALL' | 'RECALL'; calledAt: string }[]
  boards: { scheduleId: string; deptName: string; deptNameEn?: string | null; doctorName?: string | null; doctorNameEn?: string | null
    roomName?: string | null; roomNameEn?: string | null; current?: ScreenItem | null; next: ScreenItem[]; waiting: number }[]
}

// ---------------------------------------------------------------- 门诊医生站
export interface DoctorSession {
  scheduleId: string; deptId: string; deptName: string; deptNameEn?: string | null; doctorId?: string | null; period: Period
  startTime: string; endTime: string; clinicType: ClinicType; status: 'OPEN' | 'STOPPED'; roomName?: string | null; roomNameEn?: string | null; waiting: number
}
export interface DoctorVisitRow {
  visitId: string; visitNo: string; queueNo: number; scheduleId: string; patientId: string; patientNo: string; patientName: string
  genderCode?: string; age?: string; allergy: boolean; allergyStatus?: string; status: VisitStatus; priority: boolean
  slotStart: string; slotEnd: string; checkedInAt?: string | null; calledAt?: string | null; seenAt?: string | null; finishedAt?: string | null; seenBy?: string | null
}
export interface DoctorBoard { staffId: string; deptId: string; sessions: DoctorSession[]; visits: DoctorVisitRow[] }
export interface VisitContext {
  id: string; visitNo: string; patientId: string; deptId: string; deptName: string; deptNameEn?: string | null; scheduleId: string
  doctorId?: string | null; visitDate: string; clinicType: ClinicType; status: VisitStatus; seenBy?: string | null; seenAt?: string | null
  finishedAt?: string | null; settleType?: string; queueNo?: number
}
export interface DiagnosisVO { id?: string; code: string; name: string; nameEn?: string | null; main: boolean; suspected: boolean }
export type RxKind = 'WESTERN' | 'HERBAL'
export type RxType = 'NORMAL' | 'EMERGENCY' | 'PEDIATRIC'
export interface RxItemForm {
  drugCode: string; dose: number | null; route?: string | null; frequency?: string | null; days?: number | null; qty?: number | null
  groupNo?: number | null; decoctMethod?: string | null; remark?: string | null
}
export interface RxForm {
  rxKind: RxKind; rxType?: RxType; weightKg?: number | null; herbForm?: string | null; herbDoses?: number | null; decoction?: string | null
  herbFrequency?: string | null; herbUsage?: string | null; items: RxItemForm[]
}
export interface RxItemVO {
  id?: string; sortNo: number; groupNo?: number | null; drugCode: string; drugName: string; drugNameEn?: string | null; spec?: string | null
  dose: number; doseUnit?: string | null; route?: string | null; frequency?: string | null; days?: number | null; qty: number; unit: string
  packUnit?: string | null; packQty?: number | null; unitPrice: number; amount: number; skinTest: boolean; decoctMethod?: string | null
  remark?: string | null; abxLevel?: string | null
}
export type AlertLevel = 'DENY' | 'BLOCK' | 'WARN'
export interface RuleAlert { key: string; type: string; level: AlertLevel; drugCode?: string | null; drugName?: string | null; args: Record<string, string | number> }
export interface AlertRecord extends RuleAlert { reason?: string | null }
export interface RxVO {
  id: string; rxNo: string; rxKind: RxKind; rxType: RxType; status: 'DRAFT' | 'SUBMITTED' | 'CANCELLED'; diagnosisText?: string | null
  weightKg?: number | null; herbForm?: string | null; herbDoses?: number | null; decoction?: string | null; herbFrequency?: string | null
  herbUsage?: string | null; totalAmount: number; payStatus?: string | null; doctorId: string; doctorName: string; createdAt: string
  submittedAt?: string | null; cancelReason?: string | null; alerts: AlertRecord[]; items: RxItemVO[]; pharmacy?: PharmStatus | null
}
export interface SubmitResult { ok: boolean; alerts: RuleAlert[]; rx?: RxVO | null }
export interface CheckResult { alerts: RuleAlert[]; items: RxItemVO[]; total: number }
export interface RequestItemVO { itemCode: string; itemName: string; itemNameEn?: string | null; qty: number; unit?: string | null; amount: number }
export interface RequestVO {
  id: string; reqNo: string; requestType: string; execDeptId?: string | null; execDeptName?: string | null; execDeptNameEn?: string | null
  specimen?: string | null; clinicalNote?: string | null; diagnosisText?: string | null; status: 'SUBMITTED' | 'CANCELLED'; totalAmount: number
  payStatus?: string | null; doctorId: string; doctorName: string; submittedAt?: string | null; cancelReason?: string | null; items: RequestItemVO[]
  exam?: ExamStatus | null
}
/** 检查检验执行状态（医生站）。 */
export type ExamOrderStatus = 'NEW' | 'WAIT_COLLECT' | 'WAIT_EXAM' | 'COLLECTED' | 'RECEIVED' | 'REPORTED' | 'REVOKED' | 'CANCELLED'
export interface ExamStatus {
  orderId: string; status: ExamOrderStatus; barcode?: string | null; rejectReason?: string | null; revokeReason?: string | null
  reportedAt?: string | null; abnormal: boolean; critical: boolean; unread: boolean
}
export interface DoctorInfo { staffId: string; name: string; nameEn?: string | null; titleCode?: string | null; deptId: string; abxLevel: string }
export interface RxDefaults { rxType: RxType; ageYears?: number | null; pediatric: boolean; normalMaxDays: number; emergencyMaxDays: number; wholePack: boolean }
export interface ClinicWorkspace {
  visit: VisitContext; patient: Patient; allergies: Allergy[]; diagnoses: DiagnosisVO[]; prescriptions: RxVO[]; requests: RequestVO[]
  emrStatus?: 'DRAFT' | 'SUBMITTED' | null; doctor: DoctorInfo; defaults: RxDefaults
}
export interface HistoryVisit {
  visit: { visitId: string; visitNo: string; visitDate: string; deptId: string; deptName: string; deptNameEn?: string | null; doctorId?: string | null
    doctorName?: string | null; doctorNameEn?: string | null; status: VisitStatus }
  diagnoses: DiagnosisVO[]; prescriptions: RxVO[]; requests: RequestVO[]; emrStatus?: string | null
}
export interface OrderSetVO { id: string; kind: 'WESTERN' | 'HERBAL' | 'REQUEST'; name: string; nameEn?: string | null; scope: 'PERSONAL' | 'DEPT' | 'HOSPITAL'; deptId?: string | null; editable: boolean; content: string }
export interface InteractionRule {
  id: string; firstKind: 'INGREDIENT' | 'CLASS'; firstValue: string; secondKind: 'INGREDIENT' | 'CLASS'; secondValue: string
  severity: 'FORBID' | 'CAUTION'; description: string; descriptionEn?: string | null; status: number
}

// ---------------------------------------------------------------- 门诊药房（1B 第 5 步）
export interface PharmStatus {
  reviewStatus: 'PENDING' | 'APPROVED' | 'REJECTED'; reviewComment?: string | null; reviewerName?: string | null
  status: 'ACTIVE' | 'DISPENSED' | 'CLOSED'; closeReason?: string | null; dispensedName?: string | null; dispensedAt?: string | null
}
export interface DrugAvailability { pharmacyId: string; pharmacyName: string; pharmacyNameEn?: string | null; available: Record<string, number> }
export interface PharmacyVO { id: string; code: string; name: string; nameEn?: string | null }
export interface PharmTask {
  id: string; rxId: string; rxNo: string; rxKind: 'WESTERN' | 'HERBAL'; pharmacyId: string; pharmacyName?: string | null; pharmacyNameEn?: string | null
  patientId: string; patientNo?: string | null; patientName?: string | null; genderCode?: string | null; age?: string | null; visitId?: string | null
  deptName?: string | null; deptNameEn?: string | null; doctorName?: string | null; rxDate: string; createdAt: string
  reviewStatus: 'PENDING' | 'APPROVED' | 'REJECTED'; reviewComment?: string | null; reviewerName?: string | null; reviewedAt?: string | null
  status: 'ACTIVE' | 'DISPENSED' | 'CLOSED'; closeReason?: string | null; preparedName?: string | null; preparedAt?: string | null
  dispensedName?: string | null; dispensedAt?: string | null; amount: number; payState: 'UNPAID' | 'PARTIAL' | 'PAID' | 'REFUNDED'
  itemCount: number; ready: number; expired: boolean
}
export interface PharmTaskItem {
  id: string; rxItemId: string; drugCode: string; drugName: string; spec?: string | null; qty: number; unit?: string | null
  status: 'RESERVED' | 'RELEASED' | 'DISPENSED' | 'RETURNED'; chargeStatus?: string | null; refunding: boolean; amount?: number | null
  dispensedAt?: string | null; returnedAt?: string | null; returnId?: string | null; lots?: LotUse[]
}
export interface DrugReturnVO { id: string; returnNo: string; reason: string; itemCount: number; amount: number; operatorName?: string | null; createdAt: string; refundRequestIds: string[] }
export interface PharmTaskDetail {
  task: PharmTask; rx: RxVO; patient: { patient: Patient; allergies: Allergy[] }; items: PharmTaskItem[]; returns: DrugReturnVO[]; preReview: boolean
}
export interface StockRow {
  id: string; pharmacyId: string; drugCode: string; drugName: string; drugNameEn?: string | null; spec?: string | null; drugCategory?: string | null
  unit?: string | null; packUnit?: string | null; packQty?: number | null; qty: number; reserved: number; available: number
  location?: string | null; lowLimit?: number | null; low: boolean; expired?: number | null
}
export interface StockLogRow {
  id: string; drugCode: string; drugName: string; unit?: string | null; changeType: string; qtyChange: number; qtyAfter: number
  refType?: string | null; refId?: string | null; refNo?: string | null; remark?: string | null; operatorName?: string | null; createdAt: string
  batchNo?: string | null
}
export interface StockDocVO {
  id: string; docNo: string; docType: 'IN' | 'CHECK'; pharmacyId: string; pharmacyName?: string | null; itemCount: number
  supplier?: string | null; remark?: string | null; operatorName?: string | null; createdAt: string
}
export interface StockDocItem {
  id: string; drugCode: string; drugName: string; spec?: string | null; unit?: string | null; bookQty?: number | null; actualQty?: number | null
  qty: number; qtyAfter: number; remark?: string | null
}
export interface StockDocDetail { doc: StockDocVO; items: StockDocItem[] }
export interface PharmDrugOption { code: string; name: string; nameEn?: string | null; spec?: string | null; drugCategory?: string | null; unit?: string | null; packUnit?: string | null; packQty?: number | null }

// ---------------------------------------------------------------- 检查检验（1B 第 6 步）
export interface ExamItem { itemCode: string; itemName: string; itemNameEn?: string | null; status: 'ACTIVE' | 'CANCELLED' }
export interface ExamOrderRow {
  id: string; reqNo: string; requestType: string; target: 'LIS' | 'PACS'; status: ExamOrderStatus; patientId: string; patientNo?: string | null
  patientName?: string | null; genderCode?: string | null; birthDate?: string | null; visitNo?: string | null; deptId: string; deptName?: string | null
  deptNameEn?: string | null; execDeptName?: string | null; execDeptNameEn?: string | null; doctorName: string; specimen?: string | null
  barcode?: string | null; items: ExamItem[]; createdAt: string; paidAt?: string | null; collectedAt?: string | null; collectorName?: string | null
  sentAt?: string | null; sendError?: string | null; receivedAt?: string | null; reportedAt?: string | null; rejectReason?: string | null
  revokeReason?: string | null; cancelReason?: string | null; abnormal: boolean; critical: boolean; unread: boolean
}
export interface ExamResultVO {
  itemCode?: string | null; code: string; name: string; nameEn?: string | null; value?: string | null; unit?: string | null; refRange?: string | null
  flag?: string | null; critical: boolean
}
export interface ExamReportVO {
  reportNo: string; kind: 'RESULT' | 'TEXT'; findings?: string | null; impression?: string | null; accessionNo?: string | null; imageCount?: number | null
  abnormal: boolean; critical: boolean; reporter?: string | null; verifier?: string | null; reportedAt: string; revision: number; withdrawn: boolean
  viewedAt?: string | null; results: ExamResultVO[]
}
export interface ExamDetail { order: ExamOrderRow; clinicalNote?: string | null; diagnosisText?: string | null; report?: ExamReportVO | null }
export interface SpecimenLabel {
  orderId: string; barcode: string; specimen?: string | null; container: string; reqNo: string; deptName?: string | null; deptNameEn?: string | null
  items: ExamItem[]; patient: Patient
}
export interface ExamReconStat { target: 'LIS' | 'PACS'; sent: number; received: number; reported: number; pending: number; overdue: number; failed: number }
export interface ExamRecon { date: string; labTimeoutHours: number; examTimeoutHours: number; stats: ExamReconStat[]; overdue: ExamOrderRow[]; failed: ExamOrderRow[] }
export interface SimExamOrder {
  id: string; systemCode: 'LIS' | 'PACS'; placerNo: string; fillerNo: string; barcode?: string | null; patientNo?: string | null; patientName?: string | null
  sex?: string | null; birthDate?: string | null; deptName?: string | null; doctorName?: string | null; specimen?: string | null; itemsJson: string
  status: 'NEW' | 'RECEIVED' | 'REPORTED' | 'REJECTED' | 'REVOKED' | 'CANCELLED'; statusNote?: string | null; dueAt?: string | null
  pushedStatus?: string | null; pushAttempts: number; reportJson?: string | null; receivedAt?: string | null; reportedAt?: string | null; createdAt: string
}

// ---------------------------------------------------------------- 住院（1C）
export type AdmissionStatus = 'REGISTERED' | 'IN_WARD' | 'TRANSFERRING' | 'DISCHARGED' | 'SETTLED' | 'CANCELLED'
export interface IpdSettings { depositWarnAmount: number; defaultDeposit: number }
export interface AdmitNoticeForm {
  patientId: string; visitId?: string; deptId: string; wardId?: string | null; diagCode?: string | null; diagName: string
  admitCondition: string; suggestedDeposit?: number | null; remark?: string | null
}
export interface AdmitNotice {
  id: string; noticeNo: string; patientId: string; patientNo: string; patientName: string; genderCode: string; birthDate?: string | null; age?: string
  visitId?: string | null; visitNo?: string | null; deptId: string; deptName: string; deptNameEn?: string | null; wardId?: string | null
  wardName?: string | null; wardNameEn?: string | null; diagCode?: string | null; diagName: string; admitCondition: string
  suggestedDeposit?: number | null; doctorId?: string | null; doctorName?: string | null; issuedAt: string; status: 'ISSUED' | 'ADMITTED' | 'CANCELLED'
  admissionId?: string | null; cancelReason?: string | null; remark?: string | null
}
export interface Admission {
  id: string; admissionNo: string; patientId: string; patientNo: string; patientName: string; genderCode: string; birthDate?: string | null
  age?: string; allergyStatus?: string; noticeId?: string | null; noNoticeReason?: string | null
  deptId: string; deptName: string; deptNameEn?: string | null; wardId: string; wardName: string; wardNameEn?: string | null
  bedId?: string | null; bedNo?: string | null; roomNo?: string | null; doctorId?: string | null; doctorName?: string | null; doctorNameEn?: string | null
  nurseId?: string | null; nurseName?: string | null; nurseNameEn?: string | null; admitSource: string; admitCondition: string
  diagCode?: string | null; diagName?: string | null; status: AdmissionStatus; admittedAt: string; wardInAt?: string | null
  dischargedAt?: string | null; settledAt?: string | null; cancelledAt?: string | null; cancelReason?: string | null
  days: number; settleType: 'SELF' | 'INSURANCE'; insPsnNo?: string | null; insInsutype?: string | null
  deposit: number; charges: number; balance: number; lowBalance: boolean
  nursingLevel?: string | null; nursingLevelName?: string | null; nursingLevelNameEn?: string | null; diet?: string | null; illState?: string | null; remark?: string | null
  transferDeptId?: string | null; transferDeptName?: string | null; transferDeptNameEn?: string | null; transferWardId?: string | null
  transferWardName?: string | null; transferWardNameEn?: string | null; transferOutAt?: string | null
  dischargePlanAt?: string | null; dischargeWay?: string | null; dischargeCheckedName?: string | null; settlementId?: string | null
}
/** 转出 / 出院核对的一项。BLOCK 必须处理，WARN 提醒。 */
export interface AdtIssue { code: string; level: 'BLOCK' | 'WARN'; count: number; details: string[] }
export interface AdtCheck { admission: Admission; issues: AdtIssue[]; ok: boolean }
export interface AdmitForm {
  noticeId?: string | null; patientId: string; deptId?: string | null; wardId?: string | null; admitSource?: string; admitCondition?: string
  diagCode?: string | null; diagName?: string | null; noNoticeReason?: string | null; settleType: 'SELF' | 'INSURANCE'; ins?: InsForm; remark?: string | null
}
export interface DepositRow {
  id: string; settleNo: string; kind: 'CHARGE' | 'REFUND'; origSettlementId?: string | null; status: string; amount: number
  payMethod?: string | null; cashierName?: string | null; settledAt?: string | null; createdAt: string; refunded: boolean; remark?: string | null
  payChannel?: string | null
}
export interface BedStay {
  id: string; deptId: string; deptName: string; deptNameEn?: string | null; wardId: string; wardName: string; wardNameEn?: string | null
  bedId: string; bedNo: string; startAt: string; endAt?: string | null; reason: 'WARD_IN' | 'CHANGE_BED' | 'TRANSFER' | 'RETURN'
}
export interface AdmissionDetail { admission: Admission; deposits: DepositRow[]; stays: BedStay[] }
export interface Bed {
  id: string; wardId: string; bedNo: string; roomNo?: string | null; chargeItemCode: string; chargeItemName?: string | null
  chargeItemNameEn?: string | null; price?: number | null; genderLimit?: string | null; status: 'FREE' | 'OCCUPIED' | 'DISABLED'
  admissionId?: string | null; sortNo?: number | null; remark?: string | null
}
export interface BedForm { wardId: string; bedNo: string; roomNo?: string | null; chargeItemCode: string; genderLimit?: string | null; sortNo?: number | null; remark?: string | null }
export interface BedBatchForm { wardId: string; fromNo: number; toNo: number; roomNo?: string | null; chargeItemCode: string; genderLimit?: string | null }
export interface WardBoard { wardId: string; beds: { bed: Bed; patient?: Admission | null }[]; waiting: Admission[]; warnAmount: number
  incoming: Admission[]; outgoing: Admission[]; discharged: Admission[] }
export interface StaffOption { id: string; name: string; nameEn?: string | null; titleCode?: string | null }
export interface BedItem { code: string; name: string; nameEn?: string | null; unit: string; price?: number | null }

// ---------------------------------------------------------------- 住院医嘱（1C 第 2 步）
export type OrderType = 'LONG' | 'TEMP'
export type OrderCategory = 'DRUG' | 'HERBAL' | 'TREAT' | 'NURSING' | 'DIET' | 'CONDITION' | 'EXAM' | 'TEXT' | 'TRANSFER' | 'DISCHARGE'
export type OrderStatus = 'DRAFT' | 'SUBMITTED' | 'VERIFIED' | 'REJECTED' | 'STOP_PENDING' | 'STOPPED' | 'CANCELLED' | 'COMPLETED'
export interface IpHerbForm { drugCode: string; dose: number | null; decoctMethod?: string | null; remark?: string | null }
export interface IpOrderForm {
  orderType: OrderType; category: OrderCategory; groupNo?: number | null; itemCode?: string | null; content?: string | null
  dose?: number | null; route?: string | null; frequency?: string | null; qty?: number | null; days?: number | null; startAt?: string | null
  clinicalNote?: string | null; execDeptId?: string | null; herbForm?: string | null; herbDoses?: number | null; decoction?: string | null
  herbFrequency?: string | null; herbUsage?: string | null; herbs?: IpHerbForm[]; remark?: string | null
  targetDeptId?: string | null; targetWardId?: string | null; dischargeWay?: string | null
}
export interface IpHerbVO { drugCode: string; drugName: string; drugNameEn?: string | null; spec?: string | null; dose: number; unit: string; qty: number; decoctMethod?: string | null; remark?: string | null }
export interface IpOrder {
  id: string; orderNo: string; admissionId: string; patientId: string; orderType: OrderType; category: OrderCategory; groupId?: string | null
  sortNo: number; itemCode?: string | null; itemName: string; itemNameEn?: string | null; spec?: string | null; dose?: number | null; doseUnit?: string | null
  route?: string | null; frequency?: string | null; qty?: number | null; unit?: string | null; days?: number | null; herbForm?: string | null
  herbDoses?: number | null; decoction?: string | null; herbFrequency?: string | null; herbUsage?: string | null; herbs: IpHerbVO[]
  skinTest: boolean; abxLevel?: string | null; execDeptId?: string | null; execDeptName?: string | null; execDeptNameEn?: string | null
  clinicalNote?: string | null; startAt: string; stopAt?: string | null; status: OrderStatus; pharmStatus?: 'PENDING' | 'APPROVED' | 'REJECTED' | null
  pharmPost: boolean; pharmName?: string | null; pharmAt?: string | null; pharmComment?: string | null; doctorId: string; doctorName: string
  submittedAt?: string | null; verifiedName?: string | null; verifiedAt?: string | null; rejectSource?: 'NURSE' | 'PHARM' | null
  rejectReason?: string | null; rejectedName?: string | null; rejectedAt?: string | null; stopName?: string | null; stopRequestedAt?: string | null
  stopReason?: string | null; stopVerifiedName?: string | null; stopVerifiedAt?: string | null; cancelName?: string | null
  cancelledAt?: string | null; cancelReason?: string | null; alerts: AlertRecord[]; revision: number; remark?: string | null; verifiable: boolean
  examOrderId?: string | null; examType?: string | null; examStatus?: string | null; examBarcode?: string | null; examCritical?: boolean
  execPending?: number; execDone?: number; lastExecAt?: string | null; lastExecName?: string | null
  targetDeptId?: string | null; targetDeptName?: string | null; targetDeptNameEn?: string | null; targetWardId?: string | null
  targetWardName?: string | null; targetWardNameEn?: string | null; dischargeWay?: string | null
}
export interface IpSubmitResult { ok: boolean; alerts: RuleAlert[]; orders: IpOrder[] }
export interface IpOrderLog { id: string; action: string; operatorName?: string | null; comment?: string | null; at: string }
export interface PatientOrders { admission: Admission; orders: IpOrder[]; stops: IpOrder[]; waitingPharm: number }
export interface IpItemOption { code: string; name: string; nameEn?: string | null; category?: string | null; requestType: string; unit?: string | null; execDeptId?: string | null; price?: number | null }

// ---------------------------------------------------------------- 医嘱执行（1C 第 3 步）
export type ExecType = 'IV' | 'INJ' | 'ORAL' | 'DRUG' | 'TREAT' | 'LAB' | 'TEXT'
export type ExecStatus = 'PENDING' | 'DONE' | 'SKIPPED' | 'CANCELLED'
export interface IpExec {
  id: string; orderId: string; admissionId: string; groupId: string; execType: ExecType; planAt: string; qty?: number | null
  barcode?: string | null; labelPrinted: boolean; status: ExecStatus; execName?: string | null; execAt?: string | null; scanned: boolean
  manualReason?: string | null; skipReason?: string | null; cancelReason?: string | null; undoReason?: string | null; charged: boolean
  orderNo: string; orderType: OrderType; category: OrderCategory; orderStatus: OrderStatus; itemCode?: string | null; itemName: string; itemNameEn?: string | null
  spec?: string | null; dose?: number | null; doseUnit?: string | null; route?: string | null; frequency?: string | null; unit?: string | null
  skinTest: boolean; clinicalNote?: string | null; herbUsage?: string | null; herbDoses?: number | null; remark?: string | null
  /** 药品执行的领药状态：REQUESTED 已申请 / DISPENSED 已发药 / null 未领药 */
  dispense?: 'REQUESTED' | 'DISPENSED' | null
}
export interface PatientExecs { admission: Admission; execs: IpExec[] }
export interface InfusionLabel { barcode: string; admissionId: string; planAt: string; route?: string | null; frequency?: string | null
  items: { name: string; nameEn?: string | null; spec?: string | null; dose?: number | null; doseUnit?: string | null }[] }
export interface IpSpecimenLabel { execId: string; admissionId: string
  label: { requestId: string; orderId: string; barcode: string; specimen?: string | null; container?: string | null; reqNo: string
    items: { itemCode: string; itemName: string; itemNameEn?: string | null }[] } }
export interface ExecLabels { infusions: InfusionLabel[]; specimens: IpSpecimenLabel[] }

// ---------------------------------------------------------------- 护理文书
export interface VitalForm {
  measureAt?: string; temperature?: number | null; tempSite?: string | null; tempRetest?: number | null; pulse?: number | null; heartRate?: number | null
  respiration?: number | null; bpSys?: number | null; bpDia?: number | null; spo2?: number | null; painScore?: number | null; weight?: number | null
  height?: number | null; intakeMl?: number | null; outputMl?: number | null; urineMl?: number | null; stool?: string | null; event?: string | null
  remark?: string | null
}
export interface Vital extends VitalForm { id: string; admissionId: string; measureAt: string; recorderName?: string | null; createdAt?: string }
export interface VitalChartData { admission: Admission; from: string; to: string; vitals: Vital[] }
export interface VitalWardRow { admission: Admission; vital?: Vital | null }
export interface NursingRecordForm {
  recordAt?: string; temperature?: number | null; pulse?: number | null; respiration?: number | null; bpSys?: number | null; bpDia?: number | null
  spo2?: number | null; consciousness?: string | null; intakeMl?: number | null; outputMl?: number | null; content?: string
}
export interface NursingRecord extends NursingRecordForm {
  id: string; admissionId: string; recordAt: string; content: string; nurseId: string; nurseName?: string | null; status: 'NORMAL' | 'VOIDED'
  voidReason?: string | null; voidedName?: string | null; voidedAt?: string | null; createdAt?: string; editable: boolean
}

// ---------------- 住院费用（1C 第 4 步）
export interface FeeRow {
  id: string; chargeTime: string; sourceType: string; itemType: string; itemCode: string; itemName: string; itemNameEn?: string | null
  spec?: string | null; unit?: string | null; qty: number; unitPrice: number; amount: number; feeCategory?: string | null
  execDeptId?: string | null; execDeptName?: string | null; execDeptNameEn?: string | null; origChargeId?: string | null
  remark?: string | null; operatorName?: string | null; status: string; reversedQty: number; reversibleQty: number
}
export interface FeeSum { key: string; amount: number }
export interface FeeDetail {
  admission: Admission; deposit: number; charges: number; balance: number; rangeTotal: number
  rows: FeeRow[]; byCategory: FeeSum[]; byDay: FeeSum[]; writable: boolean
}
export interface FeeItemOption {
  itemType: 'CHARGE' | 'MATERIAL'; code: string; name: string; nameEn?: string | null; spec?: string | null; unit?: string | null
  feeCategory: string; unitPrice: number; qtyDecimals: number
}
export interface FeeAddForm { lines: { itemType: string; itemCode: string; qty: number }[]; remark?: string }
export interface DailyListRow {
  feeCategory?: string | null; itemType: string; itemCode: string; name: string; nameEn?: string | null; spec?: string | null; unit?: string | null
  qty: number; unitPrice: number; amount: number; remark?: string | null
}
export interface DailyList {
  admission: Admission; date: string; days: number; rows: DailyListRow[]; byCategory: FeeSum[]
  dayTotal: number; total: number; deposit: number; balance: number
}
export interface DailyRunResult { admissions: number; records: number; amount: number; warnings: string[] }

// ---------------------------------------------------------------- 住院药房（领药、发药、退药）
export type DrugReqKind = 'DAILY' | 'TEMP'
export type DrugReqStatus = 'SUBMITTED' | 'DISPENSED' | 'CANCELLED'
export interface DrugReqItem {
  id?: string | null; admissionId: string; bedNo?: string | null; patientName: string; admissionNo: string; pharmacyId: string; pharmacyName?: string | null; pharmacyNameEn?: string | null
  drugCode: string; drugName: string; drugNameEn?: string | null; spec?: string | null; unit?: string | null; needQty: number; qty: number
  doseCount: number; usage?: string | null; planTimes: string[]; status?: 'PENDING' | 'DISPENSED' | 'SHORT' | 'CANCELLED' | null; returnedQty?: number | null; amount?: number | null
  lots?: LotUse[]
}
export interface DrugReq {
  id: string; reqNo: string; wardId: string; wardName?: string | null; wardNameEn?: string | null; pharmacyId: string; pharmacyName?: string | null
  pharmacyNameEn?: string | null; kind: DrugReqKind; planDate?: string | null; status: DrugReqStatus; itemCount: number; patientCount: number; amount?: number | null
  submittedName?: string | null; submittedAt?: string | null; dispensedName?: string | null; dispensedAt?: string | null; cancelReason?: string | null; remark?: string | null
}
export interface DrugReqSum { drugCode: string; drugName: string; drugNameEn?: string | null; spec?: string | null; unit?: string | null; qty: number
  patientCount: number; stockQty: number; location?: string | null; enough: boolean }
export interface DrugReqDetail { req: DrugReq; items: DrugReqItem[]; summary: DrugReqSum[] }
export interface DrugReqForm { wardId: string; kind: DrugReqKind; planDate?: string | null; admissionIds?: string[]; remark?: string }
export interface ReturnableDrug {
  reqItemId: string; reqNo: string; admissionId: string; bedNo?: string | null; patientName: string; pharmacyId: string; pharmacyName?: string | null; pharmacyNameEn?: string | null
  drugCode: string; drugName: string; drugNameEn?: string | null; spec?: string | null; unit?: string | null; dispensedQty: number; returnedQty: number
  pendingQty: number; returnableQty: number; reason: 'STOPPED' | 'SKIPPED'; dispensedAt?: string | null
}
export interface DrugReturnForm { wardId: string; lines: { reqItemId: string; qty: number; reason?: string }[]; remark?: string }
export interface DrugReturnItem { id: string; reqItemId: string; admissionId: string; bedNo?: string | null; patientName: string; drugCode: string; drugName: string
  drugNameEn?: string | null; spec?: string | null; unit?: string | null; qty: number; reason?: string | null; amount?: number | null; lots?: LotUse[] }
export interface DrugReturn {
  id: string; returnNo: string; wardId: string; wardName?: string | null; wardNameEn?: string | null; pharmacyId: string; pharmacyName?: string | null
  pharmacyNameEn?: string | null; status: 'SUBMITTED' | 'CONFIRMED' | 'REJECTED' | 'CANCELLED'; itemCount: number; amount?: number | null
  submittedName?: string | null; submittedAt?: string | null; confirmedName?: string | null; confirmedAt?: string | null; rejectReason?: string | null; remark?: string | null
}
export interface DrugReturnDetail { ret: DrugReturn; items: DrugReturnItem[] }

// ---------------------------------------------------------------- 出院结算、危急值（1C 第 6 步）
export interface FeeCategoryRow { code: string; name: string; nameEn?: string | null; count: number; amount: number }
export interface IpBill { categories: FeeCategoryRow[]; total: number; count: number; deposit: number }
export interface IpUndo {
  id: string; requestNo: string; settlementId: string; settleNo: string; admissionId: string; admissionNo?: string | null; patientName?: string | null
  deptName?: string | null; deptNameEn?: string | null; amount: number; selfPay: number; settleType: 'SELF' | 'INSURANCE'; reason: string
  status: 'PENDING' | 'APPROVED' | 'REJECTED' | 'DONE' | 'CANCELLED'; applicantName?: string | null; createdAt: string; approverName?: string | null
  approvedAt?: string | null; approveComment?: string | null; refundSettleNo?: string | null; doneName?: string | null; doneAt?: string | null; mine: boolean
}
export interface IpSettleView {
  admission: Admission; bill: IpBill; pending?: SettlementVO | null; history: SettlementVO[]; settledCategories: FeeCategoryRow[]
  undos: IpUndo[]; days: number
}
export interface CriticalVO {
  id: string; examOrderId: string; reqNo: string; patientId: string; patientName?: string | null; genderCode?: string | null; visitType: 'OPD' | 'IPD'
  visitId?: string | null; admissionNo?: string | null; bedNo?: string | null; deptId?: string | null; deptName?: string | null; deptNameEn?: string | null
  wardId?: string | null; wardName?: string | null; wardNameEn?: string | null; doctorName?: string | null; items: string; itemsEn?: string | null
  reportedAt: string; createdAt: string; status: 'PENDING' | 'HANDLED' | 'VOID'; nurseReadName?: string | null; nurseReadAt?: string | null
  handledName?: string | null; handledAt?: string | null; measure?: string | null; escalatedAt?: string | null; overdue: boolean; waitMinutes: number
  role?: 'DOCTOR' | 'NURSE' | 'DIRECTOR' | null
}

// ---------------------------------------------------------------- 病案首页（EMR-07）与 ICD 编码库
export type FpStatus = 'DRAFT' | 'SUBMITTED' | 'RETURNED' | 'CODED'
export type FpKind = 'OUTPATIENT' | 'MAIN' | 'OTHER' | 'EXTERNAL' | 'PATHOLOGY'
export interface FpDiag { kind: FpKind; code?: string | null; name?: string | null; admitCondition?: string | null }
export interface FpOp {
  code?: string | null; name?: string | null; opDate?: string | null; opLevel?: number | null; surgeon?: string | null
  assistant1?: string | null; assistant2?: string | null; incision?: string | null; healing?: string | null
  anesthesia?: string | null; anesthetist?: string | null
}
export interface FpIssue { level: 'ERROR' | 'WARN'; key: string; field: string; args: string[] }
export interface FpLog { action: string; statusAfter: string; operatorName: string; comment?: string | null; createdAt: string }
export interface FrontPage {
  id: string; admissionId: string; admissionNo: string; patientId: string; status: FpStatus; version: number
  data: Record<string, string>; secret: Record<string, string>; secretPlain: boolean; diagnoses: FpDiag[]; operations: FpOp[]
  doctorSnapshot?: { diagnoses: FpDiag[]; operations: FpOp[] } | null
  submittedName?: string | null; submittedAt?: string | null; codedName?: string | null; codedAt?: string | null; returnReason?: string | null
  canEdit: boolean; canSubmit: boolean; canCode: boolean; admissionStatus: string; logs: FpLog[]; archived: boolean
}
export interface FpSaveForm { baseVersion: number; data: Record<string, string>; secret?: Record<string, string>; diagnoses: FpDiag[]; operations: FpOp[] }
export interface FpActionResult { ok: boolean; issues: FpIssue[]; page: FrontPage }
export interface FpWorkRow {
  admissionId: string; admissionNo: string; patientId: string; patientName: string; patientNo: string; genderCode: string; age: string
  deptName: string; deptNameEn?: string | null; doctorName?: string | null; dischargedAt: string; days: number; admissionStatus: string
  frontPageId?: string | null; status: FpStatus | 'NONE'; mainDiagCode?: string | null; mainDiagName?: string | null; totalFee?: number | null
  submittedName?: string | null; submittedAt?: string | null; codedName?: string | null; codedAt?: string | null; returnReason?: string | null
}
export interface FpWorklist { rows: FpWorkRow[]; counts: Record<string, number> }
export type IcdSystem = 'ICD10-CN' | 'ICD9CM3-CN'
export interface Icd {
  id: string; codeSystem: IcdSystem; codeVersion: string; code: string; name: string; pinyin?: string | null
  genderLimit?: string | null; opType?: string | null; opLevel?: number | null; source: 'DEMO' | 'IMPORT' | 'MANUAL'; status: number
}
export interface IcdVersion { codeSystem: IcdSystem; codeVersion: string; total: number; active: number; current: boolean }

// ---------------------------------------------------------------- 终末质控与病案归档（EMR-09/10）
export type CaseStatus = 'NONE' | 'SCORING' | 'RETURNED' | 'RECTIFIED' | 'PASSED' | 'ARCHIVED'
export type FixStatus = 'NONE' | 'PENDING' | 'FIXED' | 'VERIFIED'
export type ScoreCategory = 'FRONT_PAGE' | 'ADMISSION' | 'COURSE' | 'DISCHARGE' | 'CONSENT' | 'GENERAL'
export interface ScoreItem {
  id: string; code: string; category: ScoreCategory; content: string; contentEn: string | null; points: number; maxPoints: number | null
  veto: boolean; autoKey: string | null; docType: string | null; builtin: boolean; enabled: boolean; sortNo: number
}
export interface ScoreItemForm {
  code?: string; category?: string; content: string; contentEn?: string | null; points: number; maxPoints?: number | null
  veto?: boolean; docType?: string | null; enabled?: boolean; sortNo?: number
}
export interface CaseDefect {
  id: string; round: number; itemId: string; itemCode: string; category: ScoreCategory; content: string; contentEn: string | null
  points: number; maxPoints: number | null; veto: boolean; qty: number; deduct: number; source: 'AUTO' | 'MANUAL'; documentId: string | null
  docType: string | null; docTitle: string | null; note: string | null; fixStatus: FixStatus; responsibleName: string | null
  fixedNote: string | null; fixedName: string | null; fixedAt: string | null; verifiedName: string | null; verifiedAt: string | null
  verifyComment: string | null; mine: boolean; canFix: boolean
}
export interface DefectForm { itemId?: string; qty?: number; documentId?: string | null; note?: string | null; fixRequired?: boolean }
export interface CaseLog { action: string; statusAfter: string; round: number; operatorName: string; comment: string | null; createdAt: string }
export interface CaseDoc { id: string; docType: string; title: string; status: string; authorName: string; recordAt: string | null }
export interface EmrCase {
  id: string | null; admissionId: string; admissionNo: string; patientId: string; patientName: string; patientNo: string; genderCode: string
  age: string; deptName: string; deptNameEn: string | null; doctorName: string | null; doctorNameEn: string | null; wardInAt: string | null
  dischargedAt: string | null; days: number; admissionStatus: string; status: CaseStatus; round: number; score: number | null; grade: string | null
  veto: boolean; firstScore: number | null; firstGrade: string | null; returnCount: number; remark: string | null; reviewerName: string | null
  reviewedAt: string | null; passedAt: string | null; archivedAt: string | null; archivedName: string | null; fpStatus: string
  mainDiagCode: string | null; mainDiagName: string | null; archiveDue: string | null; archiveOverdue: boolean; documents: CaseDoc[]
  defects: CaseDefect[]; logs: CaseLog[]; blockers: string[]; canReview: boolean; canArchive: boolean; canUnarchive: boolean; gradeA: number; gradeB: number
}
export interface CaseWorkRow {
  admissionId: string; admissionNo: string; patientId: string; patientName: string; patientNo: string; genderCode: string; age: string
  deptName: string; deptNameEn: string | null; doctorName: string | null; doctorNameEn: string | null; dischargedAt: string | null; days: number
  admissionStatus: string; caseId: string | null; status: CaseStatus; round: number; score: number | null; grade: string | null
  firstScore: number | null; firstGrade: string | null; pendingFix: number; fpStatus: string; mainDiagCode: string | null; mainDiagName: string | null
  archiveDue: string | null; archiveOverdue: boolean; reviewerName: string | null; reviewedAt: string | null; archivedAt: string | null
  archivedName: string | null; blockers: string[]
}
export interface CaseWorklist { rows: CaseWorkRow[]; counts: Record<string, number> }
export interface CaseMineRow {
  defectId: string; caseId: string; admissionId: string; admissionNo: string | null; patientId: string; patientName: string | null
  dischargedAt: string | null; itemCode: string; category: ScoreCategory; content: string; contentEn: string | null; note: string | null
  documentId: string | null; docType: string | null; docTitle: string | null; verifyComment: string | null; returnedAt: string | null
}
export interface ArchiveAccessRow {
  id: string; admissionId: string; admissionNo: string | null; patientId: string; patientName: string | null; userName: string
  purpose: string; remark: string | null; createdAt: string
}
export interface CaseStatRow {
  deptId: string | null; deptName: string | null; deptNameEn: string | null; discharged: number; reviewed: number; avgFirst: number | null
  firstA: number; firstB: number; firstC: number; passed: number; avgFinal: number | null; finalA: number; finalB: number; finalC: number
  returned: number; archived: number; archivedOnTime: number
}
export interface CaseStats { from: string; to: string; rows: CaseStatRow[]; total: CaseStatRow }

// ---------------------------------------------------------------- 护理评估（1D 第 6 步）
export type AssessScaleCode = 'ADMISSION' | 'BARTHEL' | 'BRADEN' | 'MORSE' | 'PAIN'
export type AssessState = 'OVERDUE' | 'DUE' | 'PLANNED' | 'DONE'
export interface ScaleOption { score: number; name: string; nameEn: string }
export interface ScaleItem { code: string; name: string; nameEn: string; options: ScaleOption[] | null; min: number | null; max: number | null }
export interface ScaleLevel { code: string; name: string; nameEn: string; min: number; max: number; risk: number; reassessHours: number | null; measureRequired: boolean }
export interface AssessScale { code: AssessScaleCode; name: string; nameEn: string; minScore: number; maxScore: number; items: ScaleItem[]; levels: ScaleLevel[]; measureDict: string | null }
export interface AssessForm {
  scaleCode?: AssessScaleCode; trigger?: string; assessAt?: string; answers?: Record<string, number | undefined>
  extra?: Record<string, unknown>; measures?: string[]; measureNote?: string
}
export interface Assessment {
  id: string; admissionId: string; scaleCode: AssessScaleCode; trigger: string; assessAt: string; score: number | null; levelCode: string | null
  risk: number | null; answers: Record<string, number> | null; extra: Record<string, unknown> | null; measures: string[]; measureNote: string | null
  nextDueAt: string | null; nurseId: string | null; nurseName: string | null; status: 'NORMAL' | 'VOIDED'; voidReason: string | null
  voidedName: string | null; voidedAt: string | null; createdAt: string; editable: boolean
}
export interface ScaleState {
  scaleCode: AssessScaleCode; lastId: string | null; lastAt: string | null; score: number | null; levelCode: string | null; risk: number | null
  dueAt: string | null; state: AssessState; reason: 'INITIAL' | 'TRANSFER_IN' | 'REASSESS' | null
}
export interface AssessWardRow { admission: Admission; scales: ScaleState[]; overdue: number; due: number }
export interface PatientAssess { active: boolean; scales: ScaleState[]; items: Assessment[] }
export interface AssessRuleForm { scaleCode: string; levelCode: string; reassessHours: number | null; measureRequired: boolean }

// ---------------------------------------------------------------- 1E 库房（药库 / 物资库）
export type StoreKind = 'DRUG' | 'MATERIAL'
export interface StoreVO { id: string; code: string; name: string; nameEn?: string | null; kinds: StoreKind[] }
export interface StoreItem { kind: StoreKind; code: string; name: string; nameEn?: string | null; pinyin?: string | null; spec?: string | null
  manufacturer?: string | null; unit?: string | null; packUnit?: string | null; packQty?: number | string | null; qtyDecimals: number; status: number }
export type LicenseState = 'OK' | 'EXPIRING' | 'EXPIRED' | 'NONE'
export interface Supplier { id: string; code: string; name: string; kind: StoreKind | 'BOTH'; creditCode?: string | null; licenseNo?: string | null
  licenseExpiry?: string | null; licenseState: LicenseState; contact?: string | null; phone?: string | null; address?: string | null
  status: number; remark?: string | null; version: number }
export interface SupplierForm { code?: string | null; name: string; kind: string; creditCode?: string | null; licenseNo?: string | null
  licenseExpiry?: string | null; contact?: string | null; phone?: string | null; address?: string | null; remark?: string | null }
export type StoreDocStatus = 'DRAFT' | 'SUBMITTED' | 'REVIEWED' | 'CANCELLED'
export type ExpiryState = 'OK' | 'NEAR' | 'EXPIRED' | 'NONE'
export interface StoreDoc { id: string; docNo: string; docType: string; storeId: string; storeName?: string | null; itemKind: StoreKind
  supplierId?: string | null; supplierName?: string | null; invoiceNo?: string | null; invoiceDate?: string | null; itemCount: number
  costAmount: number | string; retailAmount: number | string; status: StoreDocStatus; remark?: string | null; makerId?: string | null
  makerName?: string | null; createdAt: string; updatedAt?: string | null; submittedAt?: string | null; reviewerName?: string | null
  reviewedAt?: string | null; rejectReason?: string | null; cancelReason?: string | null; mine: boolean; version: number
  planId?: string | null; planNo?: string | null }
export interface StoreDocLine { id: string; lineNo: number; itemCode: string; itemName: string; spec?: string | null; manufacturer?: string | null
  unit?: string | null; packUnit?: string | null; packQty?: number | string | null; unitType: 'PACK' | 'BASE'; qty: number | string
  baseQty: number | string; batchNo: string; produceDate?: string | null; expiryDate?: string | null; expiryState: ExpiryState
  costPrice: number | string; baseCost: number | string; costAmount: number | string; retailPrice?: number | string | null
  retailAmount?: number | string | null; priceAbove: boolean; noPrice: boolean; stockId?: string | null; remark?: string | null }
export interface StoreDocDetail { doc: StoreDoc; lines: StoreDocLine[] }
export interface StoreInLineForm { itemCode: string; unitType: 'PACK' | 'BASE'; qty: number; costPrice: number; batchNo?: string | null
  produceDate?: string | null; expiryDate?: string | null; remark?: string | null }
export interface StoreInForm { storeId: string; itemKind: StoreKind; supplierId: string; invoiceNo?: string | null; invoiceDate?: string | null
  remark?: string | null; lines: StoreInLineForm[]; planId?: string | null }
export interface StoreLot { id: string; itemCode: string; itemName: string; itemNameEn?: string | null; spec?: string | null; manufacturer?: string | null
  unit?: string | null; packUnit?: string | null; packQty?: number | string | null; batchNo: string; produceDate?: string | null
  expiryDate?: string | null; expiryState: ExpiryState; qty: number | string; costPrice: number | string; costAmount: number | string
  retailPrice?: number | string | null; retailAmount?: number | string | null; supplierName?: string | null; location?: string | null }
export interface StoreSummary { itemCode: string; itemName: string; itemNameEn?: string | null; spec?: string | null; manufacturer?: string | null
  unit?: string | null; packUnit?: string | null; packQty?: number | string | null; qty: number | string; lots: number
  nearestExpiry?: string | null; expiryState: ExpiryState; costAmount: number | string; retailPrice?: number | string | null
  retailAmount?: number | string | null }
export interface StoreLog { id: string; itemCode: string; itemName: string; unit?: string | null; batchNo: string; changeType: string
  qtyChange: number | string; qtyAfter: number | string; costPrice: number | string; refType?: string | null; refId?: string | null
  refNo?: string | null; remark?: string | null; operatorName?: string | null; createdAt: string }

// ---------------------------------------------------------------- 1E 第 2 步：请领 / 出库 / 退库 / 退货 / 报损
export interface PharmLot { id: string; drugCode: string; drugName: string; drugNameEn?: string | null; spec?: string | null; unit?: string | null
  packUnit?: string | null; packQty?: number | string | null; batchNo: string; produceDate?: string | null; expiryDate?: string | null
  expiryState: ExpiryState; costPrice: number | string; qty: number | string; supplierId?: string | null; source: string }
export type ReqStatus = 'DRAFT' | 'SUBMITTED' | 'PARTIAL' | 'DONE' | 'CLOSED' | 'CANCELLED'
export interface StoreReq { id: string; reqNo: string; storeId: string; storeName?: string | null; pharmacyId: string; pharmacyName?: string | null
  status: ReqStatus; itemCount: number; remark?: string | null; makerId?: string | null; makerName?: string | null; createdAt: string
  submittedAt?: string | null; closedName?: string | null; closedAt?: string | null; closeReason?: string | null; cancelReason?: string | null
  mine: boolean; version: number }
export interface StoreReqLine { id: string; lineNo: number; drugCode: string; drugName: string; spec?: string | null; unit?: string | null
  packUnit?: string | null; packQty?: number | string | null; unitType: 'PACK' | 'BASE'; qty: number | string; baseQty: number | string
  issuedQty: number | string; pendingQty: number | string; remaining: number | string; storeQty?: number | string | null
  pharmacyQty?: number | string | null; remark?: string | null }
export interface StoreXDoc { id: string; docNo: string; docType: 'OUT' | 'RET' | 'SRET' | 'LOSS' | 'DOUT' | 'DRET'; storeId: string; storeName?: string | null
  itemKind: StoreKind; supplierId?: string | null; supplierName?: string | null; targetDeptId?: string | null; targetDeptName?: string | null
  reqId?: string | null; reqNo?: string | null; reasonCode?: string | null; itemCount: number; costAmount: number | string
  retailAmount: number | string; status: string; remark?: string | null; makerId?: string | null; makerName?: string | null; createdAt: string
  submittedAt?: string | null; reviewerName?: string | null; reviewedAt?: string | null; rejectReason?: string | null; cancelReason?: string | null
  receiverName?: string | null; receivedAt?: string | null; refuseReason?: string | null; mine: boolean; version: number }
export interface StoreXLine { id: string; lineNo: number; itemCode: string; itemName: string; spec?: string | null; manufacturer?: string | null
  unit?: string | null; packUnit?: string | null; packQty?: number | string | null; unitType: 'PACK' | 'BASE'; qty: number | string
  baseQty: number | string; batchNo: string; produceDate?: string | null; expiryDate?: string | null; expiryState: ExpiryState
  costPrice: number | string; baseCost: number | string; costAmount: number | string; retailPrice?: number | string | null
  retailAmount?: number | string | null; stockId?: string | null; srcLotId?: string | null; reqItemId?: string | null
  lotQty?: number | string | null; remark?: string | null; srcItemId?: string | null }
export interface StoreXDetail { doc: StoreXDoc; lines: StoreXLine[] }
export interface StoreReqDetail { req: StoreReq; lines: StoreReqLine[]; outDocs: StoreXDoc[] }
export interface LotLineForm { stockId: string; unitType: 'PACK' | 'BASE'; qty: number; reqItemId?: string | null; remark?: string | null }
export interface LotDocForm { storeId: string; itemKind: StoreKind; supplierId?: string | null; targetDeptId?: string | null; reasonCode?: string | null
  remark?: string | null; lines: LotLineForm[] }
export interface ReqForm { pharmacyId: string; storeId: string; remark?: string | null; lines: { drugCode: string; unitType: 'PACK' | 'BASE'; qty: number; remark?: string | null }[] }
export interface RetForm { pharmacyId: string; storeId: string; remark?: string | null; lines: { lotId: string; unitType: 'PACK' | 'BASE'; qty: number; remark?: string | null }[] }

// ---------------------------------------------------------------- 1E 第 3 步：批号追溯 / 库存对账
/** 发药明细用到的批次：dispensed 发出、returned 已退回（最小单位）。 */
export interface LotUse { lotId: string; batchNo: string; expiryDate?: string | null; dispensed: number | string; returned: number | string }
export interface PharmTraceRow { id: string; time: string; changeType: string; qtyChange: number | string; lotQty: number | string; refType?: string | null
  refNo?: string | null; patientId?: string | null; patientNo?: string | null; patientName?: string | null; remark?: string | null; operatorName?: string | null }
export interface PharmTrace { lot: PharmLot; rows: PharmTraceRow[]; dispensed: number | string; returned: number | string; patientCount: number }
export interface ReconcileIssue { level: 'ERROR' | 'WARN'; kind: 'TOTAL_LOTS' | 'TOTAL_LEDGER' | 'LOT_LEDGER' | 'EXPIRED'; drugCode?: string; itemCode?: string
  drugName?: string; itemName?: string; unit?: string | null; lotId?: string | null; batchNo?: string | null; expiryDate?: string | null
  expected: number | string; actual: number | string }
export interface PharmReconcile { pharmacyId: string; checkedAt: string; drugCount: number; lotCount: number; initLotCount: number; costAmount: number | string
  errorCount: number; warnCount: number; issues: ReconcileIssue[] }
export interface SpreadRow { pharmacyId: string; pharmacyName?: string | null; pharmacyNameEn?: string | null; lotId: string; qty: number | string; received: number | string; back: number | string
  dispensed: number | string; returned: number | string; times: number }
export interface StoreTrace { lot: StoreLot; logs: StoreLog[]; pharmacies: SpreadRow[] }
export interface TransitDoc { id: string; docNo: string; docType: 'OUT' | 'RET'; status: string; deptName?: string | null; itemCount: number; costAmount: number | string; since?: string | null }
export interface StoreReconcile { storeId: string; kind: StoreKind; checkedAt: string; itemCount: number; lotCount: number; costAmount: number | string
  errorCount: number; warnCount: number; issues: ReconcileIssue[]; transit: TransitDoc[]; openDocs: number }

// ---------------------------------------------------------------- 1E 第 4 步：盘点、上下限、采购计划、预警、进销存、调价损益
export type CheckDeptKind = 'STORE' | 'PHARMACY'
export type CheckStatus = 'DRAFT' | 'SUBMITTED' | 'REVIEWED' | 'CANCELLED'
export interface StockCheck { id: string; checkNo: string; deptKind: CheckDeptKind; deptId: string; deptName?: string | null; itemKind: StoreKind
  scope: 'ALL' | 'PART'; status: CheckStatus; itemCount: number; countedCount: number; diffCount: number; gainCost: number | string
  lossCost: number | string; gainRetail: number | string; lossRetail: number | string; remark?: string | null; makerId?: string | null
  makerName?: string | null; createdAt: string; submittedAt?: string | null; reviewerName?: string | null; reviewedAt?: string | null
  rejectReason?: string | null; cancelReason?: string | null; mine: boolean; version: number }
export interface StockCheckLine { id: string; lineNo: number; lotId: string; itemCode: string; itemName: string; spec?: string | null
  manufacturer?: string | null; unit?: string | null; packUnit?: string | null; packQty?: number | string | null; batchNo: string
  expiryDate?: string | null; expiryState: string; location?: string | null; costPrice: number | string; retailPrice?: number | string | null
  bookQty: number | string; actualQty?: number | string | null; diffQty?: number | string | null; costAmount?: number | string | null
  retailAmount?: number | string | null; remark?: string | null }
export interface StockCheckDetail { check: StockCheck; lines: StockCheckLine[] }
export interface CheckCreateForm { deptId: string; itemKind?: StoreKind; scope: 'ALL' | 'PART'; itemCodes?: string[]; remark?: string | null }
export interface CheckCountLine { id: string; actualQty: number | string | null; remark?: string | null }

export interface StoreLimit { id: string; itemCode: string; itemName: string; itemNameEn?: string | null; spec?: string | null; unit?: string | null
  packUnit?: string | null; packQty?: number | string | null; lowLimit?: number | string | null; highLimit?: number | string | null
  stockQty: number | string; state: 'LOW' | 'OVER' | 'OK' }
export interface StoreLimitForm { storeId: string; itemKind: StoreKind; itemCode: string; lowLimit: number | string | null; highLimit: number | string | null }
export interface PlanSuggest { itemCode: string; itemName: string; itemNameEn?: string | null; spec?: string | null; manufacturer?: string | null
  unit?: string | null; packUnit?: string | null; packQty?: number | string | null; stockQty: number | string; onOrderQty: number | string
  demandQty: number | string; lowLimit?: number | string | null; highLimit?: number | string | null; unitType: 'PACK' | 'BASE'
  qty: number | string; baseQty: number | string; estPrice?: number | string | null; supplierId?: string | null; supplierName?: string | null
  reason: 'LOW' | 'DEMAND' }
export type PlanStatus = 'DRAFT' | 'SUBMITTED' | 'REVIEWED' | 'DONE' | 'CLOSED' | 'CANCELLED'
export interface StorePlan { id: string; planNo: string; storeId: string; storeName?: string | null; itemKind: StoreKind; status: PlanStatus
  itemCount: number; estAmount: number | string; remark?: string | null; makerId?: string | null; makerName?: string | null; createdAt: string
  submittedAt?: string | null; reviewerName?: string | null; reviewedAt?: string | null; rejectReason?: string | null; cancelReason?: string | null
  closedName?: string | null; closedAt?: string | null; closeReason?: string | null; mine: boolean; version: number }
export interface StorePlanLine { id: string; lineNo: number; itemCode: string; itemName: string; itemNameEn?: string | null; spec?: string | null
  manufacturer?: string | null; unit?: string | null; packUnit?: string | null; packQty?: number | string | null; unitType: 'PACK' | 'BASE'
  qty: number | string; baseQty: number | string; estPrice?: number | string | null; estAmount?: number | string | null
  supplierId?: string | null; supplierName?: string | null; stockQty?: number | string | null; onOrderQty?: number | string | null
  demandQty?: number | string | null; lowLimit?: number | string | null; highLimit?: number | string | null
  receivedQty: number | string; inProgressQty: number | string; remark?: string | null }
export interface PlanInDoc { id: string; docNo: string; status: string; supplierName?: string | null; createdAt: string; reviewedAt?: string | null }
export interface StorePlanDetail { plan: StorePlan; lines: StorePlanLine[]; inDocs: PlanInDoc[] }
export interface PlanLineForm { itemCode: string; unitType: 'PACK' | 'BASE'; qty: number | string; estPrice?: number | string | null
  supplierId?: string | null; remark?: string | null }
export interface PlanForm { storeId: string; itemKind: StoreKind; remark?: string | null; lines: PlanLineForm[] }

export interface StoreAlerts { storeId: string; itemKind: StoreKind; expired: StoreLot[]; near: StoreLot[]; low: StoreLimit[]; over: StoreLimit[]
  licenses: Supplier[] }
export interface PharmAlerts { pharmacyId: string; expired: PharmLot[]; near: PharmLot[]; low: StockRow[] }

export interface LedgerCell { qty: number | string; cost: number | string }
export interface LedgerRow { itemCode?: string | null; itemName?: string | null; itemNameEn?: string | null; spec?: string | null; unit?: string | null
  open: LedgerCell; moves: Record<string, LedgerCell>; close: LedgerCell }
export interface LedgerReport { deptId: string; deptName?: string | null; itemKind: string; from: string; to: string
  categories: { key: string; dir: 'IN' | 'OUT' | 'BOTH' }[]; rows: LedgerRow[]; total: LedgerRow }

export interface PriceAdjDept { deptKind: CheckDeptKind; deptId: string; deptName?: string | null; qty: number | string; amount: number | string }
export interface PriceAdj { id: string; itemKind: StoreKind; itemCode: string; itemName: string; itemNameEn?: string | null; spec?: string | null
  unit?: string | null; oldPrice: number | string; newPrice: number | string; effectiveAt: string; totalQty: number | string; amount: number | string
  depts: PriceAdjDept[] }
export interface PriceAdjPage { page: import("./http").Page<PriceAdj>; gain: number | string; loss: number | string }

// ---------------------------------------------------------------- 1E 第 5 步：耗材科室领用
export interface DeptOption { id: string; code: string; name: string; nameEn?: string | null; unitType?: string | null }
export interface DeptReq { id: string; reqNo: string; storeId: string; storeName?: string | null; deptId: string; deptName?: string | null
  status: ReqStatus; itemCount: number; remark?: string | null; makerId?: string | null; makerName?: string | null; createdAt: string
  submittedAt?: string | null; closedName?: string | null; closedAt?: string | null; closeReason?: string | null; cancelReason?: string | null
  mine: boolean; version: number }
export interface DeptReqLine { id: string; lineNo: number; itemCode: string; itemName: string; itemNameEn?: string | null; spec?: string | null
  unit?: string | null; packUnit?: string | null; packQty?: number | string | null; unitType: 'PACK' | 'BASE'; qty: number | string
  baseQty: number | string; issuedQty: number | string; pendingQty: number | string; remaining: number | string
  storeQty?: number | string | null; remark?: string | null }
export interface DeptReqDetail { req: DeptReq; lines: DeptReqLine[]; outDocs: StoreXDoc[] }
export interface DeptReqForm { deptId: string; storeId: string; remark?: string | null
  lines: { itemCode: string; unitType: 'PACK' | 'BASE'; qty: number; remark?: string | null }[] }
export interface DeptRetForm { deptId: string; remark?: string | null
  lines: { srcItemId: string; unitType: 'PACK' | 'BASE'; qty: number; remark?: string | null }[] }
export interface DeptReturnable { srcItemId: string; docId: string; docNo: string; receivedAt?: string | null; storeId: string; storeName?: string | null
  itemCode: string; itemName: string; spec?: string | null; unit?: string | null; packUnit?: string | null; packQty?: number | string | null
  batchNo: string; expiryDate?: string | null; baseCost: number | string; issuedQty: number | string; returnedQty: number | string
  pendingQty: number | string; remaining: number | string }
export interface ConsumeRow { deptId: string; deptName?: string | null; itemCode: string; itemName: string; itemNameEn?: string | null
  spec?: string | null; unit?: string | null; billable: boolean; issuedQty: number | string; issuedCost: number | string
  returnedQty: number | string; returnedCost: number | string; netQty: number | string; netCost: number | string
  chargedQty: number | string; chargedAmount: number | string; diffQty?: number | string | null }
export interface ConsumeReport { from: string; to: string; rows: ConsumeRow[]; netCost: number | string; chargedAmount: number | string; diffCount: number }

// ---------------------------------------------------------------- 1E 第 6 步：设备资产（MAT-07）
type Page<T> = import('./http').Page<T>
export interface AssetCategory { id: string; code: string; name: string; nameEn?: string | null; lifeYears: number; residualRate: number | string;
  sortNo: number; status: number; remark?: string | null; assetCount: number | string }
export interface AssetCategoryForm { code: string; name: string; nameEn?: string; lifeYears: number | null; residualRate: number | null; sortNo?: number;
  status?: number; remark?: string }
export interface AssetCard { id: string; assetNo: string; name: string; nameEn?: string | null; categoryId: string; categoryName?: string | null;
  model?: string | null; brand?: string | null; serialNo?: string | null; supplierName?: string | null; purchaseDate?: string | null; startDate: string;
  invoiceNo?: string | null; warrantyUntil?: string | null; originalValue: number | string; residualRate: number | string; lifeMonths: number;
  monthlyDep: number | string; accDep: number | string; netValue: number | string; depMonths: number; lastDepPeriod?: string | null;
  initDepAmount: number | string; initDepMonths: number; initDepPeriod?: string | null; status: 'IDLE' | 'IN_USE' | 'SCRAPPED';
  useDeptId?: string | null; useDeptName?: string | null; keeper?: string | null; location?: string | null; repairing: boolean; scrapPending: boolean;
  warrantyValid: boolean; financeLocked: boolean; scrapDate?: string | null; scrapNetValue?: number | string | null; remark?: string | null;
  createdAt: string; version: number }
export interface AssetCardForm { name: string; nameEn?: string; categoryId: string; model?: string; brand?: string; serialNo?: string; supplierName?: string;
  purchaseDate?: string | null; startDate: string | null; invoiceNo?: string; warrantyUntil?: string | null; originalValue: number | null;
  residualRate: number | null; lifeMonths: number | null; useDeptId?: string | null; keeper?: string; location?: string; remark?: string; copies?: number }
export interface AssetTotals { count: number | string; originalValue: number | string; accDep: number | string; netValue: number | string }
export interface AssetCardPage { page: Page<AssetCard>; totals: AssetTotals }
export interface AssetMoveForm { deptId?: string | null; keeper?: string; location?: string; moveDate?: string | null; remark?: string }
export interface AssetMove { id: string; moveType: string; fromDeptId?: string | null; fromDeptName?: string | null; toDeptId?: string | null;
  toDeptName?: string | null; fromKeeper?: string | null; toKeeper?: string | null; moveDate: string; remark?: string | null; operatorName?: string | null;
  createdAt: string }
export interface AssetRepair { id: string; repairNo: string; assetId: string; assetNo?: string | null; assetName?: string | null; model?: string | null;
  deptId?: string | null; deptName?: string | null; status: 'REPORTED' | 'REPAIRING' | 'DONE' | 'CANCELLED'; urgent: boolean; faultDesc: string;
  contact?: string | null; reporterName?: string | null; reportedAt: string; accepterName?: string | null; acceptedAt?: string | null;
  repairer?: string | null; repairMode?: string | null; vendorName?: string | null; cost?: number | string | null; resultDesc?: string | null;
  finishedAt?: string | null; finisherName?: string | null; cancelReason?: string | null; downtimeHours?: number | null }
export interface AssetRepairStats { reported: number | string; repairing: number | string; done: number | string; cost: number | string; downtimeHours: number }
export interface AssetRepairPage { page: Page<AssetRepair>; stats: AssetRepairStats }
export interface AssetReportForm { assetId: string; faultDesc: string; contact?: string; urgent?: boolean }
export interface AssetFinishForm { repairer?: string; repairMode: string; vendorName?: string; cost: number | null; resultDesc: string; finishedAt?: string | null }
export interface AssetScrap { id: string; scrapNo: string; assetId: string; assetNo?: string | null; assetName?: string | null; model?: string | null;
  deptId?: string | null; deptName?: string | null; status: 'SUBMITTED' | 'APPROVED' | 'REJECTED' | 'CANCELLED'; reason: string; disposalMode: string;
  applicantName?: string | null; appliedAt: string; originalValue?: number | string | null; accDep?: number | string | null; netValue?: number | string | null;
  reviewerName?: string | null; reviewedAt?: string | null; reviewRemark?: string | null; cancelReason?: string | null; startDate?: string | null;
  lifeMonths?: number | null; depMonths?: number | null }
export interface AssetScrapStats { submitted: number | string; approved: number | string; approvedOriginal: number | string; approvedNet: number | string }
export interface AssetScrapPage { page: Page<AssetScrap>; stats: AssetScrapStats }
export interface AssetScrapForm { assetId: string; reason: string; disposalMode: string }
export interface AssetDepRow { id: string; period: string; assetId: string; amount: number | string; accAfter: number | string; netAfter: number | string;
  monthNo: number; deptId?: string | null; categoryId: string }
export interface AssetCardDetail { card: AssetCard; moves: AssetMove[]; repairs: AssetRepair[]; scraps: AssetScrap[]; deps: AssetDepRow[];
  repairCost: number | string }
export interface AssetDepPeriod { period: string; assetCount: number | string; amount: number | string; lastAction?: string | null;
  operatorName?: string | null; at?: string | null }
export interface AssetDepSumRow { deptId?: string | null; deptName?: string | null; categoryId?: string | null; categoryName?: string | null;
  count: number | string; amount: number | string }
export interface AssetDepSummary { period: string; byDept: AssetDepSumRow[]; byCategory: AssetDepSumRow[]; count: number | string; amount: number | string;
  latest: boolean; canRun: boolean }
export interface AssetDepDetail { id: string; period: string; assetId: string; assetNo?: string | null; assetName?: string | null; categoryName?: string | null;
  deptId?: string | null; deptName?: string | null; originalValue?: number | string | null; amount: number | string; accAfter: number | string;
  netAfter: number | string; monthNo: number; lifeMonths: number }
export interface AssetDepRunResult { period: string; assetCount: number; rowCount: number; amount: number | string }
export interface AssetDepLog { id: string; period: string; action: string; assetCount: number; amount: number | string; operatorName?: string | null;
  createdAt: string }

// ---------------------------------------------------------------- 1F 运营管理 · 财务核算
export type OpsDim = 'ORDER_DEPT' | 'EXEC_DEPT' | 'DOCTOR' | 'FEE' | 'ITEM' | 'SOURCE' | 'DAY'
export type OpsKind = 'ALL' | 'OP' | 'IP'
export interface OpsLine {
  key: string; name: string | null; nameEn: string | null; op: string; ip: string; amount: string; discount: string; net: string
  qty: string | null; share: string | null
}
export interface OpsIncomeReport { from: string; to: string; dim: OpsDim; kind: OpsKind; rows: OpsLine[]; total: OpsLine }
export interface OpsCol { code: string; name: string; nameEn: string | null }
export interface OpsMatrixRow { key: string; name: string | null; nameEn: string | null; cells: Record<string, string>; amount: string; discount: string; net: string }
export interface OpsMatrix { from: string; to: string; deptDim: OpsDim; kind: OpsKind; cols: OpsCol[]; rows: OpsMatrixRow[]; total: OpsMatrixRow }
export interface OpsBizLine { biz: string; chargeCount: number; chargeAmount: string; refundCount: number; refundAmount: string; net: string }
export interface OpsCashierLine { cashierId: string; cashierName: string | null; methods: Record<string, string>; total: string }
export interface OpsReceipts {
  methods: Record<string, string>; byBiz: OpsBizLine[]; byCashier: OpsCashierLine[]; funds: string; insurance: string; deposit: string; total: string
}
export interface OpsSummary { op: string; ip: string; amount: string; discount: string; net: string }
export interface OpsFeeLine { code: string; name: string; nameEn: string | null; op: string; ip: string; amount: string; discount: string; net: string }
export interface OpsAmounts { total: string; discount: string; fund: string; acct: string; cash: string; mobile: string }
export interface OpsCloseCheck {
  id: string; closeNo: string; cashierId: string; cashierName: string | null; startAt: string | null; endAt: string; status: string
  chargeCount: number; refundCount: number; stored: OpsAmounts; calc: OpsAmounts; diff: OpsAmounts; cashHanded: string | null; cashDiff: string | null
}
export interface OpsUnclosed { cashierId: string; cashierName: string | null; count: number; amount: string }
export interface OpsDailyReport {
  date: string; income: OpsSummary; byFee: OpsFeeLine[]; receipts: OpsReceipts; closes: OpsCloseCheck[]; unclosed: OpsUnclosed[]; closesOk: boolean
}
export interface OpsDayLine {
  date: string | null; op: string; ip: string; discount: string; net: string; cash: string; mobile: string; fund: string; acct: string; deposit: string
  receipts: string
}
export interface OpsMonthlyReport { month: string; days: OpsDayLine[]; total: OpsDayLine; byFee: OpsFeeLine[]; byDept: OpsLine[]; receipts: OpsReceipts }
export interface OpsCloseReport {
  from: string; to: string; closes: OpsCloseCheck[]; unclosed: OpsUnclosed[]; diffCount: number; closedAmount: string; unclosedAmount: string
}

// ---- 运营管理 · 经营报表（1F 第 2 步）；BigDecimal / long 序列化为字符串
export interface OpsKpis {
  opVisits: number; emergencyVisits: number; bookedVisits: number; bookedRate: string | null; seen: number; cancelled: number; noShow: number
  opNet: string; opPerVisit: string | null
  admissions: number; discharges: number; inHospital: number; openBeds: number; openBedDays: string; occupiedBedDays: string; bedUsage: string | null
  alos: string | null; turnover: string | null; ipNet: string; ipPerDischarge: string | null; ipDrugPerDischarge: string | null
  netIncome: string; drugRatio: string | null; materialRatio: string | null; examRatio: string | null; serviceRatio: string | null; insuranceShare: string | null
}
export interface OpsTrendPoint { label: string; opVisits: number; emergencyVisits: number; admissions: number; discharges: number; bedDays: string; net: string }
export interface OpsComposition { key: string; op: string; ip: string; amount: string; share: string | null }
export interface OpsOpdDeptLine { deptId: string | null; name: string | null; nameEn: string | null; visits: number; emergency: number; booked: number; seen: number; cancelled: number; net: string; perVisit: string | null; share: string | null }
export interface OpsDoctorLine { doctorId: string; name: string | null; nameEn: string | null; deptName: string | null; deptNameEn: string | null; visits: number; seen: number; net: string; perVisit: string | null }
export interface OpsWardLine { wardId: string; name: string | null; nameEn: string | null; beds: number; admissions: number; discharges: number; inHospital: number; openBedDays: string; occupiedBedDays: string; usage: string | null; alos: string | null; turnover: string | null }
export interface OpsOverview {
  from: string; to: string; prevFrom: string; prevTo: string; granularity: 'DAY' | 'MONTH'; kpis: OpsKpis; prev: OpsKpis
  trend: OpsTrendPoint[]; composition: OpsComposition[]; opDepts: OpsOpdDeptLine[]; doctors: OpsDoctorLine[]; wards: OpsWardLine[]
}

// ---- 运营管理 · 成本核算（1F 第 3 步）
export type OpsCostCategory = 'PERSONNEL' | 'MATERIAL' | 'DRUG' | 'DEPRECIATION' | 'AMORTIZATION' | 'RISK' | 'OTHER'
export type OpsCostClass = 'CLINICAL' | 'MEDTECH' | 'LOGISTICS' | 'ADMIN'
export interface OpsCostPeriod { period: string; status: 'OPEN' | 'LOCKED'; calcAt: string | null; calcName: string | null; lockedAt: string | null; lockedName: string | null; remark: string | null }
export interface OpsCostItem { id: string; deptId: string; deptName: string | null; deptNameEn: string | null; category: OpsCostCategory; source: 'AUTO' | 'MANUAL'; amount: string; remark: string | null; updatedAt: string | null }
export interface OpsCostUnit {
  deptId: string; name: string | null; nameEn: string | null; merged: string[]; cls: OpsCostClass; headcount: number
  direct: Record<OpsCostCategory, string>; directTotal: string; fromAdmin: string; fromLogistics: string; fromMedtech: string
  full: Record<OpsCostCategory, string> | null; fullTotal: string | null; allocatedOut: string; revenue: string | null; balance: string | null; costRate: string | null
}
export interface OpsCostReport {
  period: string; state: OpsCostPeriod | null; depreciationMissing: boolean; categories: OpsCostCategory[]; units: OpsCostUnit[]
  directByCategory: Record<OpsCostCategory, string>; directTotal: string; directByClass: Record<OpsCostClass, string>
  clinicalFullTotal: string; unallocated: string; clinicalRevenue: string; unattributedRevenue: string; manual: OpsCostItem[]
}
export interface OpsCostDept { id: string; code: string; name: string; nameEn: string | null; cls: OpsCostClass; unitType: string }
export interface OpsCostManualForm { period: string; deptId: string; category: OpsCostCategory; amount: number; remark?: string | null }

// ---- 运营管理 · 绩效（1F 第 4 步）
export type OpsPerfIndicator = 'OP_VISITS' | 'DISCHARGES' | 'BED_DAYS' | 'SERVICE_REVENUE' | 'MEDTECH_ITEMS' | 'SURPLUS'
export type OpsPerfTarget = 'DEPT' | 'DOCTOR'
export interface OpsPerfRule {
  id: string; code: string; name: string; nameEn: string | null; indicator: OpsPerfIndicator; target: OpsPerfTarget; deptClass: OpsCostClass | null
  deptIds: string[]; deptNames: string[]; rate: string; percent: boolean; sortNo: number; status: number; remark: string | null
}
export interface OpsPerfRuleForm {
  code: string; name: string; nameEn?: string | null; indicator: OpsPerfIndicator; target: OpsPerfTarget; deptClass?: string | null; deptIds: string[]
  rate: number; sortNo: number; status: number; remark?: string | null
}
export interface OpsPerfCol { ruleId: string; code: string; name: string; nameEn: string | null; indicator: OpsPerfIndicator; target: OpsPerfTarget; rate: string; percent: boolean }
export interface OpsPerfCell { base: string; amount: string }
export interface OpsPerfDeptRow {
  deptId: string; name: string | null; nameEn: string | null; cls: OpsCostClass; cells: Record<string, OpsPerfCell>; subtotal: string; score: string
  scored: string; adjust: string; deptTotal: string; personal: string; total: string
}
export interface OpsPerfStaffRow {
  staffId: string; name: string | null; nameEn: string | null; deptId: string | null; deptName: string | null; deptNameEn: string | null
  cells: Record<string, OpsPerfCell>; subtotal: string; adjust: string; total: string
}
export interface OpsPerfAdjust {
  id: string; kind: 'SCORE' | 'AMOUNT'; deptId: string; deptName: string | null; deptNameEn: string | null; staffId: string | null; staffName: string | null
  staffNameEn: string | null; value: string; reason: string | null; updatedAt: string | null
}
export interface OpsPerfSheet {
  period: string; state: OpsCostPeriod | null; costCalculated: boolean; usesSurplus: boolean; deptCols: OpsPerfCol[]; staffCols: OpsPerfCol[]
  depts: OpsPerfDeptRow[]; staff: OpsPerfStaffRow[]; deptTotal: string; personalTotal: string; total: string; adjusts: OpsPerfAdjust[]
}
export interface OpsPerfStaffOption { id: string; code: string; name: string; nameEn: string | null; deptId: string | null; staffType: string | null }
export interface OpsPerfAdjustForm { period: string; deptId: string; staffId?: string | null; value: number; reason: string }

// ---------------------------------------------------------------- 人事排班（OPS-04）
export type HrExpiry = 'VALID' | 'EXPIRING' | 'EXPIRED' | 'NONE'
export interface HrProfileRow {
  staffId: string; code: string; name: string; nameEn: string | null; deptId: string | null; deptName: string | null; deptNameEn: string | null
  staffType: string | null; titleCode: string | null; gender: string | null; entryDate: string | null; status: number
  licenseStatus: HrExpiry | null; licenseDaysLeft: number | null; licenseExpiry: string | null
  education: string | null; degree: string | null; employType: string | null; workStart: string | null; contractEnd: string | null
  contractStatus: HrExpiry; contractDaysLeft: number | null; nurseLevel: string | null; certCount: number; certWarnCount: number; warn: boolean
}
export interface HrProfileSummary { total: number; contractWarn: number; certWarn: number; licenseWarn: number; noProfile: number }
export interface HrProfileList { page: { total: number; page: number; size: number; records: HrProfileRow[] }; summary: HrProfileSummary; warnDays: number }
export interface HrProfileForm {
  education: string | null; degree: string | null; school: string | null; major: string | null; gradDate: string | null; employType: string | null
  workStart: string | null; contractStart: string | null; contractEnd: string | null; titleDate: string | null; nurseLevel: string | null; remark: string | null
}
export interface HrCertForm {
  staffId: string; certType: string; certName: string | null; certNo: string | null; issuer: string | null; issuedOn: string | null; expiresOn: string | null
  remark: string | null
}
export interface HrCert extends HrCertForm { id: string; status: HrExpiry; daysLeft: number | null }
export interface HrProfileDetail { row: HrProfileRow; profile: HrProfileForm | null; certs: HrCert[] }

export type HrShiftKind = 'WORK' | 'REST' | 'LEAVE'
export interface HrShiftForm {
  code: string; abbr: string; abbrEn: string | null; name: string; nameEn: string | null; kind: HrShiftKind; startTime: string | null; endTime: string | null
  hours: number | string; color: string | null; minStaff: number; sortNo: number; status: number
}
export interface HrShift extends HrShiftForm { id: string }
export interface HrRosterDept { id: string; code: string; name: string; nameEn: string | null; unitType: string; editable: boolean }
export interface HrWarn { code: 'REST_SHORT' | 'OVER_HOURS'; date: string | null; arg: string }
export interface HrElsewhere { date: string; deptId: string; deptName: string | null; deptNameEn: string | null; shiftId: string }
export interface HrMember {
  staffId: string; code: string; name: string; nameEn: string | null; titleCode: string | null; nurseLevel: string | null; home: boolean
  cells: Record<string, string[]>; hours: string; warns: HrWarn[]; elsewhere: HrElsewhere[]
}
export interface HrShortage { date: string; shiftId: string; count: number; min: number }
export type HrWeekStatus = 'NONE' | 'DRAFT' | 'PUBLISHED'
export interface HrWeek {
  deptId: string; deptName: string; deptNameEn: string | null; weekStart: string; days: string[]; status: HrWeekStatus; visible: boolean; editable: boolean
  publishedAt: string | null; publishedName: string | null; remark: string | null; shifts: HrShift[]; members: HrMember[]; shortages: HrShortage[]
  warnCount: number; maxWeekHours: number; minRestHours: number
}
export interface HrCopyResult { week: HrWeek; copied: number; skipped: number }
export interface HrMyItem { date: string; deptId: string; deptName: string | null; deptNameEn: string | null; shift: HrShift }

// ---------------------------------------------------------------- 离线应急（EMG-01..04）
export type EmgMode = 'MAIN' | 'EMERGENCY'
export interface EmgModeInfo { mode: EmgMode; serverCode: string | null }
export interface EmgNewPatient { name: string; genderCode: string; birthDate: string | null; idNo: string | null; phone: string | null }
export interface EmgPatientRef { mainPatientId?: string | null; emgPatientId?: string | null; newPatient?: EmgNewPatient | null }
export interface EmgPatientHit {
  source: 'MAIN' | 'EMG'; mainPatientId: string | null; emgPatientId: string | null; patientNo: string | null; name: string; genderCode: string | null
  birthDate: string | null; idNoMasked: string | null; phoneMasked: string | null; allergy: boolean; temporary: boolean
}
export interface EmgDeptOpt { id: string; code: string; name: string; nameEn: string | null; unitType: string | null }
export interface EmgOptions { serverCode: string; depts: EmgDeptOpt[]; pharmacies: EmgDeptOpt[]; payMethods: string[]; snapshotAt: string | null }
export interface EmgScheduleRow {
  id: string; deptId: string; deptName: string | null; deptNameEn: string | null; doctorId: string | null; doctorName: string | null; doctorNameEn: string | null
  titleCode: string | null; workDate: string; period: string | null; startTime: string | null; endTime: string | null; clinicType: string | null
  chargeItemCode: string | null; chargeItemName: string | null; chargeItemNameEn: string | null; fee: number | null; capacity: number; used: number
  localUsed: number; remaining: number; status: string
}
export interface EmgStockAt { pharmacyId: string; qty: number }
export interface EmgItemHit {
  itemType: 'CHARGE' | 'DRUG'; code: string; name: string; nameEn: string | null; spec: string | null; unit: string | null; feeCategory: string | null
  price: number; qtyDecimals: number | null; stock: EmgStockAt[]
}
export interface EmgLine { kind: 'CHARGE' | 'DRUG'; code: string; qty: number; pharmacyId: string | null }
export interface EmgRegForm { patient: EmgPatientRef; scheduleId: string; payMethod: string; payRef: string | null }
export interface EmgChargeForm {
  patient: EmgPatientRef; visitId: string | null; deptId: string | null; doctorId: string | null; lines: EmgLine[]; payMethod: string; payRef: string | null
}
export interface EmgStockWarn { code: string; name: string; pharmacyId: string; need: number; available: number }
export interface EmgItemVO {
  id: string; kind: 'REG' | 'CHARGE' | 'DRUG'; code: string; name: string; nameEn: string | null; spec: string | null; unit: string | null; price: number
  qty: number; amount: number; pharmacyId: string | null; pharmacyName: string | null; pharmacyNameEn: string | null; dispensed: boolean
  dispensedAt: string | null; dispensedByName: string | null
}
export interface EmgBill {
  id: string; billNo: string; patientId: string; patientName: string; genderCode: string | null; birthDate: string | null; patientNo: string | null
  visitNo: string | null; deptId: string | null; deptName: string | null; deptNameEn: string | null; doctorName: string | null; doctorNameEn: string | null
  total: number; payMethod: string; payRef: string | null; status: 'PAID' | 'REFUNDED'; paidAt: string; cashierName: string
  refundedAt: string | null; refundByName: string | null; refundReason: string | null; dispenseStatus: 'NONE' | 'PENDING' | 'DONE'
  uploadStatus: 'LOCAL' | 'UPLOADED' | 'RECEIVED'; uploadedAt: string | null; items: EmgItemVO[] | null; warnings: EmgStockWarn[] | null
}
export interface EmgVisit {
  id: string; visitNo: string; patientId: string; patientName: string; deptId: string; deptName: string | null; deptNameEn: string | null
  doctorId: string | null; doctorName: string | null; doctorNameEn: string | null; visitAt: string; status: string
}
export interface EmgManifestRow {
  cashierId: string; cashierName: string; payMethod: string; paidCount: number; paidAmount: number; refundCount: number; refundAmount: number
}
export interface EmgSummary {
  from: string; to: string; rows: EmgManifestRow[]; paidCount: number; paidAmount: number; refundCount: number; refundAmount: number
  localCount: number; uploadedCount: number; pendingDispense: number
}
export interface EmgUploadRow {
  id: string; billNo: string; patientName: string; total: number; payMethod: string; status: string; paidAt: string; cashierName: string
  dispenseStatus: string; uploadable: boolean
}
export interface EmgUploadOutcome { batchNo: string; accepted: number; duplicates: number; conflicts: string[]; uploaded: number }
export interface EmgSyncStatus {
  mode: EmgMode; serverCode: string; mainUrl: string | null; keyReady: boolean; syncMinutes: number; lastOkAt: string | null; snapshotAt: string | null
  lastCounts: string | null; lastFailAt: string | null; lastError: string | null; syncing: boolean
}
export interface EmgSyncLog {
  id: string; kind: string; serverCode: string; ok: number | boolean; generatedAt: string | null; counts: string | null; message: string | null
  clientIp: string | null; createdAt: string
}
export interface EmgSentBatch {
  id: string; serverCode: string; batchNo: string; billCount: number; paidAmount: number; refundAmount: number; issuedCount: number
  billMin: string | null; billMax: string | null; status: string; sentAt: string; uploaderName: string | null; message: string | null
}
export interface EmgBatchRow {
  id: string; serverCode: string; batchNo: string; billCount: number; paidAmount: number; refundAmount: number; status: string; sentAt: string
  uploaderName: string | null; receivedAt: string | null; postedAt: string | null; postedByName: string | null; message: string | null; pendingCount: number
}
export interface EmgCandidate {
  patientId: string; patientNo: string; name: string; genderCode: string | null; birthDate: string | null; idNoMasked: string | null
  phoneMasked: string | null; reason: string
}
export interface EmgPatientCheck {
  id: string; name: string; genderCode: string | null; birthDate: string | null; idNoMasked: string | null; phoneMasked: string | null
  mainPatientId: string | null; mainPatientNo: string | null; state: 'RESOLVED' | 'AUTO' | 'MISSING' | 'UNRESOLVED'; resolveAction: string | null
  resolvedPatientId: string | null; resolvedPatientNo: string | null; candidates: EmgCandidate[]; billCount: number; locked: boolean
}
export interface EmgStockShort {
  pharmacyId: string; pharmacyName: string | null; pharmacyNameEn: string | null; drugCode: string; drugName: string; need: number; available: number
}
export interface EmgPriceDiff { billNo: string; kind: string; itemCode: string; itemName: string; emgPrice: number; mainPrice: number | null }
export interface EmgItemRow {
  kind: string; code: string; name: string; nameEn: string | null; spec: string | null; unit: string | null; price: number; qty: number; amount: number
  pharmacyId: string | null; dispensed: boolean
}
export interface EmgBillRow {
  id: string; billNo: string; patientId: string; patientName: string; visitNo: string | null; total: number; payMethod: string; status: string
  paidAt: string; cashierName: string; refundedAt: string | null; refundReason: string | null; dispenseStatus: string; postStatus: string
  postedAt: string | null; items: EmgItemRow[]
}
export interface EmgBatchDetail {
  batch: EmgBatchRow; manifest: EmgManifestRow[]; bills: EmgBillRow[]; patients: EmgPatientCheck[]; shortages: EmgStockShort[]
  priceDiffs: EmgPriceDiff[]; blockers: string[]
}
export interface EmgResolveForm { action: 'LINK' | 'NEW' | 'RESET'; patientId: string | null }
export interface EmgPostResult { posted: number; patientsCreated: number; stockLines: number }
export interface EmgReconRow {
  cashierId: string; cashierName: string; payMethod: string; declaredPaidCount: number; declaredPaid: number; declaredRefundCount: number
  declaredRefund: number; receivedPaidCount: number; receivedPaid: number; receivedRefundCount: number; receivedRefund: number
  postedPaidCount: number; postedPaid: number; match: boolean
}
export interface EmgRecon {
  serverCode: string; latestBatchNo: string | null; declaredAt: string | null; issuedCount: number; receivedCount: number; postedCount: number
  pendingCount: number; billMin: string | null; billMax: string | null; gapCount: number; gaps: string[]; rows: EmgReconRow[]; balanced: boolean
}
export interface EmgServerRow {
  serverCode: string; lastSnapshotAt: string | null; lastSnapshotCounts: string | null; lastUploadAt: string | null; batches: number
  receivedBills: number; pendingBills: number
}
export interface EmgLogRow {
  id: string; kind: string; serverCode: string; ok: boolean; createdAt: string; generatedAt: string | null; counts: string | null; message: string | null
  clientIp: string | null
}
