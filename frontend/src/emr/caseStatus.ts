/** 终末质控与归档状态的标签颜色（工作单、病案页、归档页共用）。 */
type Tag = 'primary' | 'success' | 'info' | 'warning' | 'danger'
export const CASE_TAG: Record<string, Tag> = { NONE: 'info', SCORING: 'primary', RETURNED: 'danger', RECTIFIED: 'warning', PASSED: 'success', ARCHIVED: 'success' }
export const GRADE_TAG: Record<string, Tag> = { A: 'success', B: 'warning', C: 'danger' }
export const FP_TAG: Record<string, Tag> = { NONE: 'info', DRAFT: 'warning', SUBMITTED: 'primary', RETURNED: 'danger', CODED: 'success' }
export const FIX_TAG: Record<string, Tag> = { NONE: 'info', PENDING: 'danger', FIXED: 'warning', VERIFIED: 'success' }
export const DOC_TAG: Record<string, Tag> = { DRAFT: 'warning', PENDING_SIGN: 'primary', SUBMITTED: 'success' }
