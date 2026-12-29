/** 医疗字典页面配置：列、筛选条件、表单字段。页面组件 CatalogPage 按配置渲染。 */
export type FieldType = 'text' | 'number' | 'dict' | 'enum' | 'dept' | 'flag' | 'procedure' | 'frequency' | 'textarea' | 'level'
export type Row = Record<string, unknown>

export interface Field {
  key: string; label: string; type: FieldType; dict?: string; enumGroup?: string; options?: string[]
  required?: boolean; span?: number; precision?: number; min?: number; max?: number; placeholder?: string
  show?: (f: Row) => boolean
}
export interface Section { title?: string; fields: Field[] }
export type ColumnType = 'text' | 'name' | 'dict' | 'enum' | 'dept' | 'flag' | 'price' | 'external' | 'pack' | 'scenes'
  | 'level' | 'drugFlags' | 'charges' | 'execDept'
export interface Column { key: string; label: string; type?: ColumnType; width?: number; minWidth?: number; dict?: string; enumGroup?: string; mono?: boolean }
export interface Filter { key: string; label: string; type: 'dict' | 'enum'; dict?: string; enumGroup?: string; options?: string[] }
export interface CatalogConfig {
  kind: string; titleKey: string; editPerm: string; mapEntity?: string; searchPh: string
  columns: Column[]; filters: Filter[]; sections: Section[]; defaults: Row; dicts: string[]
  dialogWidth?: string; charges?: boolean; manualCode?: boolean
}

const REQUEST_TYPES = ['CONSULT', 'LAB', 'EXAM', 'PATH', 'TREAT', 'SURGERY', 'ANES', 'NURSING', 'BED', 'CHECKUP']
const code: Field = { key: 'code', label: 'catalog.code', type: 'text', placeholder: 'catalog.codeAuto' }
const name: Field = { key: 'name', label: 'catalog.name', type: 'text', required: true }
const nameEn: Field = { key: 'nameEn', label: 'common.nameEn', type: 'text' }
const remark: Field = { key: 'remark', label: 'catalog.remark', type: 'textarea', span: 24 }
const decimals = (key: string, label: string): Field => ({ key, label, type: 'number', precision: 0, min: 0, max: 4 })

export const CONFIGS: Record<string, CatalogConfig> = {
  diagnoses: {
    kind: 'diagnoses', titleKey: 'catalog.diagnoses', editPerm: 'catalog:diagnosis:edit', mapEntity: 'DIAGNOSIS',
    searchPh: 'catalog.searchPhIcd', dicts: [],
    columns: [
      { key: 'code', label: 'catalog.code', width: 110, mono: true },
      { key: 'externalCode', label: 'catalog.icdCode', type: 'external', width: 110 },
      { key: 'name', label: 'catalog.name', type: 'name', minWidth: 260 },
      { key: 'category', label: 'catalog.category', type: 'enum', enumGroup: 'diagCategory', width: 110 },
      { key: 'specialty', label: 'catalog.specialty', width: 150 },
      { key: 'pinyin', label: 'catalog.pinyin', width: 140, mono: true },
    ],
    filters: [{ key: 'category', label: 'catalog.category', type: 'enum', enumGroup: 'diagCategory', options: ['WESTERN', 'TCM_DISEASE', 'TCM_SYNDROME'] }],
    sections: [{ fields: [code, name, nameEn,
      { key: 'category', label: 'catalog.category', type: 'enum', enumGroup: 'diagCategory', options: ['WESTERN', 'TCM_DISEASE', 'TCM_SYNDROME'], required: true },
      { key: 'specialty', label: 'catalog.specialty', type: 'text' }] }],
    defaults: { category: 'WESTERN' },
  },
  procedures: {
    kind: 'procedures', titleKey: 'catalog.procedures', editPerm: 'catalog:procedure:edit', mapEntity: 'PROCEDURE',
    searchPh: 'catalog.searchPhIcd', dicts: [],
    columns: [
      { key: 'code', label: 'catalog.code', width: 110, mono: true },
      { key: 'externalCode', label: 'catalog.icdCode', type: 'external', width: 110 },
      { key: 'name', label: 'catalog.name', type: 'name', minWidth: 260 },
      { key: 'opType', label: 'catalog.opType', type: 'enum', enumGroup: 'opType', width: 140 },
      { key: 'opLevel', label: 'catalog.opLevel', type: 'level', width: 100 },
    ],
    filters: [{ key: 'opType', label: 'catalog.opType', type: 'enum', enumGroup: 'opType', options: ['SURGERY', 'PROCEDURE', 'DIAGNOSTIC', 'INTERVENTION'] }],
    sections: [{ fields: [code, name, nameEn,
      { key: 'opType', label: 'catalog.opType', type: 'enum', enumGroup: 'opType', options: ['SURGERY', 'PROCEDURE', 'DIAGNOSTIC', 'INTERVENTION'], required: true },
      { key: 'opLevel', label: 'catalog.opLevel', type: 'level' }] }],
    defaults: { opType: 'SURGERY' },
  },
  items: {
    kind: 'items', titleKey: 'catalog.items', editPerm: 'catalog:item:edit', mapEntity: 'ITEM', searchPh: 'catalog.searchPh',
    dicts: ['ITEM_CATEGORY', 'SPECIMEN'], charges: true, dialogWidth: '760px',
    columns: [
      { key: 'code', label: 'catalog.code', width: 100, mono: true },
      { key: 'name', label: 'catalog.name', type: 'name', minWidth: 180 },
      { key: 'category', label: 'catalog.category', type: 'dict', dict: 'ITEM_CATEGORY', width: 110 },
      { key: 'requestType', label: 'catalog.requestType', type: 'enum', enumGroup: 'requestType', width: 90 },
      { key: 'execDeptId', label: 'catalog.execDept', type: 'execDept', width: 120 },
      { key: 'unit', label: 'catalog.unit', width: 80 },
      { key: 'scenes', label: 'catalog.scenes', type: 'scenes', width: 120 },
      { key: 'currentPrice', label: 'catalog.currentPrice', type: 'price', width: 100 },
      { key: 'chargeLines', label: 'catalog.chargeLines', type: 'charges', width: 90 },
    ],
    filters: [
      { key: 'category', label: 'catalog.category', type: 'dict', dict: 'ITEM_CATEGORY' },
      { key: 'requestType', label: 'catalog.requestType', type: 'enum', enumGroup: 'requestType', options: REQUEST_TYPES },
    ],
    sections: [{ fields: [code, name, nameEn,
      { key: 'category', label: 'catalog.category', type: 'dict', dict: 'ITEM_CATEGORY', required: true },
      { key: 'requestType', label: 'catalog.requestType', type: 'enum', enumGroup: 'requestType', options: REQUEST_TYPES, required: true },
      { key: 'execMode', label: 'catalog.execMode', type: 'enum', enumGroup: 'execMode', options: ['FIXED', 'ORDERING'], required: true },
      { key: 'execDeptId', label: 'catalog.execDept', type: 'dept', required: true, show: (f) => f.execMode === 'FIXED' },
      { key: 'unit', label: 'catalog.unit', type: 'text', required: true },
      decimals('qtyDecimals', 'catalog.qtyDecimals'),
      { key: 'specimen', label: 'catalog.specimen', type: 'dict', dict: 'SPECIMEN', show: (f) => f.requestType === 'LAB' || f.requestType === 'PATH' },
      { key: 'procedureCode', label: 'catalog.procedure', type: 'procedure', show: (f) => ['SURGERY', 'TREAT', 'EXAM'].includes(String(f.requestType)) },
      { key: 'forOutpatient', label: 'catalog.forOutpatient', type: 'flag', span: 6 },
      { key: 'forEmergency', label: 'catalog.forEmergency', type: 'flag', span: 6 },
      { key: 'forInpatient', label: 'catalog.forInpatient', type: 'flag', span: 6 },
      { key: 'forCheckup', label: 'catalog.forCheckup', type: 'flag', span: 6 },
      remark] }],
    defaults: { execMode: 'FIXED', qtyDecimals: 0, forOutpatient: 1, forEmergency: 1, forInpatient: 1, forCheckup: 0 },
  },
  charges: {
    kind: 'charges', titleKey: 'catalog.charges', editPerm: 'catalog:charge:edit', mapEntity: 'CHARGE', searchPh: 'catalog.searchPh',
    dicts: ['FEE_CATEGORY', 'INSURANCE_CLASS'],
    columns: [
      { key: 'code', label: 'catalog.code', width: 110, mono: true },
      { key: 'name', label: 'catalog.name', type: 'name', minWidth: 240 },
      { key: 'unit', label: 'catalog.unit', width: 100 },
      { key: 'feeCategory', label: 'catalog.feeCategory', type: 'dict', dict: 'FEE_CATEGORY', width: 120 },
      { key: 'insuranceClass', label: 'catalog.insuranceClass', type: 'dict', dict: 'INSURANCE_CLASS', width: 110 },
      { key: 'currentPrice', label: 'catalog.currentPrice', type: 'price', width: 110 },
    ],
    filters: [{ key: 'feeCategory', label: 'catalog.feeCategory', type: 'dict', dict: 'FEE_CATEGORY' }],
    sections: [{ fields: [code, name, nameEn,
      { key: 'unit', label: 'catalog.unit', type: 'text', required: true },
      { key: 'feeCategory', label: 'catalog.feeCategory', type: 'dict', dict: 'FEE_CATEGORY', required: true },
      { key: 'insuranceClass', label: 'catalog.insuranceClass', type: 'dict', dict: 'INSURANCE_CLASS' },
      decimals('priceDecimals', 'catalog.priceDecimals'), decimals('qtyDecimals', 'catalog.qtyDecimals'), remark] }],
    defaults: { priceDecimals: 2, qtyDecimals: 0 },
  },
  drugs: {
    kind: 'drugs', titleKey: 'catalog.drugs', editPerm: 'catalog:drug:edit', mapEntity: 'DRUG', searchPh: 'catalog.searchPh',
    dicts: ['DOSAGE_FORM', 'ROUTE', 'INSURANCE_CLASS', 'DECOCT_METHOD'], dialogWidth: '820px',
    columns: [
      { key: 'code', label: 'catalog.code', width: 110, mono: true },
      { key: 'name', label: 'catalog.drugName', type: 'name', minWidth: 240 },
      { key: 'spec', label: 'catalog.spec', width: 120 },
      { key: 'dosageForm', label: 'catalog.dosageForm', type: 'dict', dict: 'DOSAGE_FORM', width: 110 },
      { key: 'pack', label: 'catalog.packing', type: 'pack', width: 120 },
      { key: 'currentPrice', label: 'catalog.currentPrice', type: 'price', width: 120 },
      { key: 'antibacterialLevel', label: 'catalog.antibacterialLevel', type: 'enum', enumGroup: 'antibacterial', width: 130 },
      { key: 'flags', label: 'catalog.flags', type: 'drugFlags', width: 150 },
    ],
    filters: [
      { key: 'drugCategory', label: 'catalog.drugCategory', type: 'enum', enumGroup: 'drugCategory', options: ['WESTERN', 'PATENT', 'HERB_PIECE', 'HERB_GRANULE'] },
      { key: 'antibacterialLevel', label: 'catalog.antibacterialLevel', type: 'enum', enumGroup: 'antibacterial', options: ['NONE', 'UNRESTRICTED', 'RESTRICTED', 'SPECIAL'] },
    ],
    sections: [
      { title: 'catalog.basic', fields: [code, { ...name, label: 'catalog.drugName' }, nameEn,
        { key: 'tradeName', label: 'catalog.tradeName', type: 'text' },
        { key: 'drugCategory', label: 'catalog.drugCategory', type: 'enum', enumGroup: 'drugCategory', options: ['WESTERN', 'PATENT', 'HERB_PIECE', 'HERB_GRANULE'], required: true },
        { key: 'dosageForm', label: 'catalog.dosageForm', type: 'dict', dict: 'DOSAGE_FORM' },
        { key: 'spec', label: 'catalog.spec', type: 'text' },
        { key: 'manufacturer', label: 'catalog.manufacturer', type: 'text' },
        { key: 'approvalNo', label: 'catalog.approvalNo', type: 'text' },
        { key: 'insuranceClass', label: 'catalog.insuranceClass', type: 'dict', dict: 'INSURANCE_CLASS' },
        { key: 'packUnit', label: 'catalog.packUnit', type: 'text', required: true, span: 8 },
        { key: 'packQty', label: 'catalog.packQty', type: 'number', precision: 4, min: 0, required: true, span: 8 },
        { key: 'unit', label: 'catalog.unit', type: 'text', required: true, span: 8 },
        { key: 'dosePerUnit', label: 'catalog.dosePerUnit', type: 'number', precision: 4, min: 0, span: 8 },
        { key: 'doseUnit', label: 'catalog.doseUnit', type: 'text', span: 8 },
        { ...decimals('priceDecimals', 'catalog.priceDecimals'), span: 8 },
        { ...decimals('qtyDecimals', 'catalog.qtyDecimals'), span: 8 }] },
      { title: 'catalog.clinical', fields: [
        { key: 'defaultRoute', label: 'catalog.defaultRoute', type: 'dict', dict: 'ROUTE', span: 8 },
        { key: 'defaultFrequency', label: 'catalog.defaultFrequency', type: 'frequency', span: 8 },
        { key: 'defaultDose', label: 'catalog.defaultDose', type: 'number', precision: 4, min: 0, span: 8 },
        { key: 'maxSingleDose', label: 'catalog.maxSingleDose', type: 'number', precision: 4, min: 0, span: 8 },
        { key: 'maxDailyDose', label: 'catalog.maxDailyDose', type: 'number', precision: 4, min: 0, span: 8 },
        { key: 'antibacterialLevel', label: 'catalog.antibacterialLevel', type: 'enum', enumGroup: 'antibacterial', options: ['NONE', 'UNRESTRICTED', 'RESTRICTED', 'SPECIAL'], span: 8 },
        { key: 'otc', label: 'catalog.otc', type: 'flag', span: 8 },
        { key: 'highAlert', label: 'catalog.highAlert', type: 'flag', span: 8 },
        { key: 'skinTest', label: 'catalog.skinTest', type: 'flag', span: 8 },
        remark] },
      { title: 'catalog.ruleSection', fields: [
        { key: 'ingredient', label: 'catalog.ingredient', type: 'text', span: 8 },
        { key: 'drugClass', label: 'catalog.drugClass', type: 'text', span: 8 },
        { key: 'decoctMethod', label: 'catalog.decoctMethod', type: 'dict', dict: 'DECOCT_METHOD', span: 8 },
        { key: 'pedMaxDosePerKg', label: 'catalog.pedMaxDosePerKg', type: 'number', precision: 4, min: 0, span: 8 },
        { key: 'pedMaxDailyPerKg', label: 'catalog.pedMaxDailyPerKg', type: 'number', precision: 4, min: 0, span: 8 }] },
    ],
    defaults: { drugCategory: 'WESTERN', antibacterialLevel: 'NONE', priceDecimals: 4, qtyDecimals: 0, otc: 0, highAlert: 0, skinTest: 0 },
  },
  materials: {
    kind: 'materials', titleKey: 'catalog.materials', editPerm: 'catalog:material:edit', mapEntity: 'MATERIAL', searchPh: 'catalog.searchPh',
    dicts: ['INSURANCE_CLASS'],
    columns: [
      { key: 'code', label: 'catalog.code', width: 110, mono: true },
      { key: 'name', label: 'catalog.name', type: 'name', minWidth: 240 },
      { key: 'spec', label: 'catalog.spec', width: 120 },
      { key: 'pack', label: 'catalog.packing', type: 'pack', width: 130 },
      { key: 'currentPrice', label: 'catalog.currentPrice', type: 'price', width: 120 },
      { key: 'billable', label: 'catalog.billable', type: 'flag', width: 110 },
    ],
    filters: [],
    sections: [{ fields: [code, name, nameEn,
      { key: 'spec', label: 'catalog.spec', type: 'text' },
      { key: 'manufacturer', label: 'catalog.manufacturer', type: 'text' },
      { key: 'registrationNo', label: 'catalog.registrationNo', type: 'text' },
      { key: 'packUnit', label: 'catalog.packUnit', type: 'text', required: true, span: 8 },
      { key: 'packQty', label: 'catalog.packQty', type: 'number', precision: 4, min: 0, required: true, span: 8 },
      { key: 'unit', label: 'catalog.unit', type: 'text', required: true, span: 8 },
      { ...decimals('priceDecimals', 'catalog.priceDecimals'), span: 8 },
      { ...decimals('qtyDecimals', 'catalog.qtyDecimals'), span: 8 },
      { key: 'billable', label: 'catalog.billable', type: 'flag', span: 8 },
      { key: 'insuranceClass', label: 'catalog.insuranceClass', type: 'dict', dict: 'INSURANCE_CLASS' }, remark] }],
    defaults: { priceDecimals: 4, qtyDecimals: 0, billable: 1 },
  },
  frequencies: {
    kind: 'frequencies', titleKey: 'catalog.frequencies', editPerm: 'catalog:frequency:edit', searchPh: 'catalog.searchPh',
    dicts: [], manualCode: true,
    columns: [
      { key: 'code', label: 'common.code', width: 100, mono: true },
      { key: 'name', label: 'catalog.name', type: 'name', minWidth: 200 },
      { key: 'times', label: 'catalog.times', width: 120 },
      { key: 'periodDays', label: 'catalog.periodDays', width: 110 },
      { key: 'execTimes', label: 'catalog.execTimes', minWidth: 200, mono: true },
      { key: 'sortNo', label: 'catalog.sort', width: 80 },
    ],
    filters: [],
    sections: [{ fields: [{ key: 'code', label: 'common.code', type: 'text', required: true, placeholder: 'QD / BID / Q8H' }, name, nameEn,
      { key: 'times', label: 'catalog.times', type: 'number', precision: 0, min: 1, max: 24 },
      { key: 'periodDays', label: 'catalog.periodDays', type: 'number', precision: 0, min: 1, max: 31 },
      { key: 'execTimes', label: 'catalog.execTimes', type: 'text', placeholder: 'catalog.execTimesPh' },
      { key: 'sortNo', label: 'catalog.sort', type: 'number', precision: 0, min: 0 }] }],
    defaults: { sortNo: 0 },
  },
}
