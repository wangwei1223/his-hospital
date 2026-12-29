/**
 * 四舍五入到分，与后端 BigDecimal HALF_UP 一致。先按 12 位有效数字消掉浮点尾差，
 * 再用科学计数法移位取整，避免 4.5 × 0.95 = 4.27499… 被舍成 4.27。
 */
export function roundCent(v: number): number {
  if (!Number.isFinite(v)) return v
  const sign = v < 0 ? -1 : 1
  return sign * Math.round(Number(`${Math.abs(v).toPrecision(12)}e2`)) / 100
}

/** 人民币金额大写（收据用），如 3000 → 叁仟元整，1234.56 → 壹仟贰佰叁拾肆元伍角陆分。负数前加"负"。 */
const DIGITS = '零壹贰叁肆伍陆柒捌玖'
const UNITS = ['', '拾', '佰', '仟']
const SECTIONS = ['', '万', '亿', '万亿']

function section(n: number): string {
  let out = ''
  let zero = false
  for (let i = 3; i >= 0; i--) {
    const d = Math.floor(n / 10 ** i) % 10
    if (d === 0) { zero = out !== ''; continue }
    if (zero) { out += '零'; zero = false }
    out += DIGITS.charAt(d) + UNITS[i]!
  }
  return out
}

export function amountInWords(v: number | string | null | undefined): string {
  if (v == null || v === '') return ''
  const num = Number(v)
  if (!Number.isFinite(num)) return ''
  const cents = Math.round(Math.abs(num) * 100)
  const yuan = Math.floor(cents / 100)
  const jiao = Math.floor(cents / 10) % 10
  const fen = cents % 10
  let int = ''
  if (yuan > 0) {
    const parts: number[] = []
    for (let y = yuan; y > 0; y = Math.floor(y / 10000)) parts.push(y % 10000)
    let needZero = false
    for (let i = parts.length - 1; i >= 0; i--) {
      const p = parts[i]!
      if (p === 0) { needZero = int !== ''; continue }
      if (int !== '' && (needZero || p < 1000)) int += '零'
      int += section(p) + SECTIONS[i]
      needZero = false
    }
    int += '元'
  }
  let dec = ''
  if (jiao === 0 && fen === 0) dec = '整'
  else {
    if (jiao > 0) dec += DIGITS.charAt(jiao) + '角'
    else if (yuan > 0) dec += '零'
    if (fen > 0) dec += DIGITS.charAt(fen) + '分'
  }
  const text = yuan === 0 && cents === 0 ? '零元整' : int + dec
  return (num < 0 && cents > 0 ? '负' : '') + text
}
