/**
 * 电话号码校验与规范化，规则与后端 com.his.common.util.PhoneNo 一致：
 * 11 位手机号（可带 +86）、带区号的固定电话、+ 国家码开头的境外号码。
 */
export function normalizePhone(v?: string | null): string {
  let s = (v ?? '').trim().replace(/[\s\-()（）]/g, '')
  if (s.startsWith('+86')) s = s.slice(3)
  else if (s.startsWith('0086')) s = s.slice(4)
  else if (/^861[3-9]\d{9}$/.test(s)) s = s.slice(2)
  return s
}

export function isValidPhone(v?: string | null): boolean {
  const s = normalizePhone(v)
  return /^1[3-9]\d{9}$/.test(s) || /^0[1-9]\d{8,10}$/.test(s) || /^\+[1-9]\d{5,14}$/.test(s)
}
