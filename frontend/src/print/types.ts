/** 打印版式：单位 mm，字号 pt。 */
export type ElementType = 'text' | 'barcode' | 'qrcode' | 'line' | 'rect' | 'table' | 'image'
export interface TableColumn { title: string; width: number; text: string; align?: 'left' | 'center' | 'right' }
export interface PrintElement {
  id: string; type: ElementType; x: number; y: number; w: number; h: number
  text?: string; fontSize?: number; bold?: boolean; align?: 'left' | 'center' | 'right'; border?: number
  field?: string; showText?: boolean
  columns?: TableColumn[]; header?: boolean; headerHeight?: number; rowHeight?: number
  src?: string
}
export interface PrintLayout { elements: PrintElement[] }
export interface PrintTemplateDto {
  id?: string; code: string; name: string; nameEn?: string | null; bizType: string; paperWidth: number; paperHeight: number
  content?: string | null; isDefault?: number; revision?: number; remark?: string | null; status?: number; updatedAt?: string
}
export type Scope = Record<string, unknown>
