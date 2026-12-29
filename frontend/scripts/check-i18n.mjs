// 检查中英文语言包的键完全一致（I18N-02）。用法：npm run i18n:check
import zh from '../src/i18n/zh-CN.ts'
import en from '../src/i18n/en-US.ts'
const flat = (o, p = '') => Object.entries(o).flatMap(([k, v]) => (typeof v === 'object' ? flat(v, p + k + '.') : [p + k]))
const a = new Set(flat(zh)), b = new Set(flat(en))
const missEn = [...a].filter((k) => !b.has(k)), missZh = [...b].filter((k) => !a.has(k))
if (missEn.length || missZh.length) {
  console.error('missing in en-US:', missEn, '\nmissing in zh-CN:', missZh)
  process.exit(1)
}
console.log(`i18n OK: ${a.size} keys in both language packs`)
