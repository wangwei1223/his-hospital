/**
 * 居民身份证号（GB 11643，18 位）校验与解析。规则与后端 com.his.common.util.IdCard 一致。
 */
const WEIGHTS = [7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2]
const CHECK = '10X98765432'
/** 省级行政区划代码（GB/T 2260 前两位），81/82/83 为港澳台居民居住证。 */
const PROVINCES = new Set(['11', '12', '13', '14', '15', '21', '22', '23', '31', '32', '33', '34', '35', '36', '37',
  '41', '42', '43', '44', '45', '46', '50', '51', '52', '53', '54', '61', '62', '63', '64', '65', '81', '82', '83'])

export type IdCardError = 'length' | 'chars' | 'region' | 'birth' | 'check'
export type IdCardResult =
  | { ok: true; idNo: string; birthDate: string; genderCode: '1' | '2' }
  | { ok: false; error: IdCardError }

export const normalizeIdNo = (v?: string | null) => (v ?? '').trim().toUpperCase()

export function parseIdCard(raw?: string | null): IdCardResult {
  const v = normalizeIdNo(raw)
  if (v.length !== 18) return { ok: false, error: 'length' }
  if (!/^\d{17}[\dX]$/.test(v)) return { ok: false, error: 'chars' }
  if (!PROVINCES.has(v.slice(0, 2))) return { ok: false, error: 'region' }
  const y = +v.slice(6, 10), m = +v.slice(10, 12), d = +v.slice(12, 14)
  const birth = new Date(y, m - 1, d)
  if (birth.getFullYear() !== y || birth.getMonth() !== m - 1 || birth.getDate() !== d || birth > new Date())
    return { ok: false, error: 'birth' }
  let sum = 0
  for (let i = 0; i < 17; i++) sum += +v[i]! * WEIGHTS[i]!
  if (CHECK[sum % 11] !== v[17]) return { ok: false, error: 'check' }
  // GB/T 2261.1：第 17 位奇数为男（1），偶数为女（2）
  return { ok: true, idNo: v, birthDate: `${v.slice(6, 10)}-${v.slice(10, 12)}-${v.slice(12, 14)}`, genderCode: +v[16]! % 2 === 1 ? '1' : '2' }
}

/** 年龄：满 1 岁按岁，不满 1 岁按月，不满 1 月按天（与后端年龄表示 36Y / 5M / 12D 一致）。 */
export function ageOf(birthDate: string, today = new Date()): string {
  const b = new Date(birthDate + 'T00:00:00')
  let months = (today.getFullYear() - b.getFullYear()) * 12 + today.getMonth() - b.getMonth()
  if (today.getDate() < b.getDate()) months--
  if (months >= 12) return `${Math.floor(months / 12)}Y`
  if (months >= 1) return `${months}M`
  return `${Math.max(0, Math.floor((today.getTime() - b.getTime()) / 86400000))}D`
}
