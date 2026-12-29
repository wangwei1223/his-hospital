import { escapeHtml } from '@/print/engine'
import type { FpDiag, FrontPage } from '@/api/types'

/** 首页费用分组（卫健委住院病案首页 10 类 24 项，F09a 等为"其中"项） */
export const FEE_GROUPS: { group: string; items: string[] }[] = [
  { group: 'g1', items: ['F01', 'F02', 'F03', 'F04'] },
  { group: 'g2', items: ['F05', 'F06', 'F07', 'F08'] },
  { group: 'g3', items: ['F09', 'F09a', 'F10', 'F10a', 'F10b'] },
  { group: 'g4', items: ['F11'] },
  { group: 'g5', items: ['F12'] },
  { group: 'g6', items: ['F13', 'F13a'] },
  { group: 'g7', items: ['F14', 'F15'] },
  { group: 'g8', items: ['F16', 'F17', 'F18', 'F19', 'F20'] },
  { group: 'g9', items: ['F21', 'F22', 'F23'] },
  { group: 'g10', items: ['F24'] },
]

interface Ctx {
  t: (k: string, p?: Record<string, unknown>) => string
  dictLabel: (type: string, code?: string | null) => string
}

/** 住院病案首页打印（A4 两页）：标签随界面语言，内容为首页保存的值。 */
export function frontSheetHtml(p: FrontPage, { t, dictLabel }: Ctx): string {
  const d = p.data
  const e = (v?: string | number | null) => escapeHtml(v == null ? '' : String(v))
  const f = (k: string) => t(`fp.f.${k}`)
  const val = (k: string) => e(d[k])
  const sec = (k: string) => e(p.secret[k])
  const dl = (type: string, k: string) => e(dictLabel(type, d[k]))
  const cell = (label: string, value: string, span = 1) => `<td colspan="${span}"><span class="l">${e(label)}</span> <span class="v">${value || '&nbsp;'}</span></td>`
  const row = (...cells: string[]) => `<tr>${cells.join('')}</tr>`
  const diags = (kind: string) => p.diagnoses.filter((x) => x.kind === kind)
  const one = (kind: string): FpDiag | undefined => diags(kind)[0]
  const out = one('OUTPATIENT'), ext = one('EXTERNAL'), path = one('PATHOLOGY')
  const dis = [...diags('MAIN'), ...diags('OTHER')]
  const coma = (pre: string) => `${val(pre + 'D')} ${e(t('fp.days'))} ${val(pre + 'H')} ${e(t('fp.hours'))} ${val(pre + 'M')} ${e(t('fp.minutes'))}`

  const page1 = `
<div class="page fs">
  <div class="org">${val('orgName')}</div>
  <div class="title">${e(t('fp.title'))}</div>
  <table class="grid">
    ${row(cell(f('payMethod'), dl('FP_PAY_METHOD', 'payMethod'), 2), cell(f('healthCardNo'), val('healthCardNo'), 2),
      cell(f('admitTimes'), val('admitTimes')), cell(f('recordNo'), val('recordNo')))}
    ${row(cell(f('name'), val('name')), cell(f('gender'), dl('GENDER', 'gender')), cell(f('birthDate'), val('birthDate')),
      cell(f('age'), val('age')), cell(f('nationality'), dl('NATIONALITY', 'nationality')), cell(f('ageMonths'), val('ageMonths')))}
    ${row(cell(f('newbornBirthWeight'), val('newbornBirthWeight'), 3), cell(f('newbornAdmitWeight'), val('newbornAdmitWeight'), 3))}
    ${row(cell(f('birthplace'), val('birthplace'), 2), cell(f('nativePlace'), val('nativePlace'), 2), cell(f('ethnicity'), dl('ETHNICITY', 'ethnicity'), 2))}
    ${row(cell(f('idNo'), sec('idNo'), 2), cell(f('occupation'), dl('OCCUPATION', 'occupation'), 2), cell(f('marital'), dl('MARITAL', 'marital'), 2))}
    ${row(cell(f('currentAddress'), sec('currentAddress'), 3), cell(f('phone'), sec('phone'), 2), cell(f('currentPostcode'), val('currentPostcode')))}
    ${row(cell(f('householdAddress'), sec('householdAddress'), 5), cell(f('householdPostcode'), val('householdPostcode')))}
    ${row(cell(f('workUnit'), val('workUnit') + ' ' + sec('workAddress'), 3), cell(f('workPhone'), sec('workPhone'), 2), cell(f('workPostcode'), val('workPostcode')))}
    ${row(cell(f('contactName'), val('contactName'), 2), cell(f('contactRelation'), dl('CONTACT_RELATION', 'contactRelation')),
      cell(f('contactAddress'), sec('contactAddress'), 2), cell(f('contactPhone'), sec('contactPhone')))}
    ${row(cell(f('admitRoute'), dl('FP_ADMIT_ROUTE', 'admitRoute'), 6))}
    ${row(cell(f('admitTime'), val('admitTime'), 2), cell(f('admitDept'), val('admitDept'), 2), cell(f('admitWard'), val('admitWard')), cell(f('transferDepts'), val('transferDepts')))}
    ${row(cell(f('dischargeTime'), val('dischargeTime'), 2), cell(f('dischargeDept'), val('dischargeDept'), 2), cell(f('dischargeWard'), val('dischargeWard')), cell(f('losDays'), val('losDays')))}
    ${row(cell(f('outpatientDiag'), e(out?.name), 4), cell(t('fp.codeCol'), e(out?.code), 2))}
  </table>
  <table class="list">
    <tr><th>${e(t('fp.kindCol'))}</th><th>${e(f('diagnoses'))}</th><th>${e(t('fp.codeCol'))}</th><th>${e(t('fp.condCol'))}</th></tr>
    ${dis.map((x) => `<tr><td>${e(t(`fp.kind.${x.kind}`))}</td><td>${e(x.name)}</td><td>${e(x.code)}</td><td>${e(dictLabel('FP_ADMIT_COND', x.admitCondition))}</td></tr>`).join('')}
    ${Array.from({ length: Math.max(0, 8 - dis.length) }, () => '<tr><td>&nbsp;</td><td></td><td></td><td></td></tr>').join('')}
  </table>
  <table class="grid">
    ${row(cell(f('externalCause'), e(ext?.name), 4), cell(t('fp.codeCol'), e(ext?.code), 2))}
    ${row(cell(f('pathology'), e(path?.name), 3), cell(t('fp.codeCol'), e(path?.code), 2), cell(f('pathologyNo'), val('pathologyNo')))}
    ${row(cell(f('allergyFlag'), dl('FP_ALLERGY', 'allergyFlag')), cell(f('allergyDrugs'), val('allergyDrugs'), 3), cell(f('autopsy'), dl('FP_AUTOPSY', 'autopsy'), 2))}
    ${row(cell(f('abo'), dl('FP_ABO', 'abo'), 3), cell(f('rh'), dl('FP_RH', 'rh'), 3))}
    ${row(cell(f('director'), val('director'), 2), cell(f('chief'), val('chief'), 2), cell(f('attending'), val('attending'), 2))}
    ${row(cell(f('resident'), val('resident'), 2), cell(f('primaryNurse'), val('primaryNurse'), 2), cell(f('refresher'), val('refresher'), 2))}
    ${row(cell(f('intern'), val('intern'), 2), cell(f('coder'), val('coder'), 4))}
    ${row(cell(f('qualityGrade'), dl('FP_QUALITY', 'qualityGrade'), 2), cell(f('qcDoctor'), val('qcDoctor')), cell(f('qcNurse'), val('qcNurse')), cell(f('qcDate'), val('qcDate'), 2))}
  </table>
</div>`

  const ops = p.operations
  const page2 = `
<div class="page fs">
  <table class="list ops">
    <tr><th>${e(t('fp.codeCol'))}</th><th>${e(t('fp.opDate'))}</th><th>${e(t('fp.opLevel'))}</th><th>${e(t('fp.nameCol'))}</th><th>${e(t('fp.surgeon'))}</th>
      <th>${e(t('fp.assistant1'))}</th><th>${e(t('fp.assistant2'))}</th><th>${e(t('fp.incision'))}/${e(t('fp.healing'))}</th><th>${e(t('fp.anesthesia'))}</th><th>${e(t('fp.anesthetist'))}</th></tr>
    ${ops.map((o) => `<tr><td>${e(o.code)}</td><td>${e(o.opDate?.slice(0, 16).replace('T', ' '))}</td><td>${e(dictLabel('FP_OP_LEVEL', o.opLevel == null ? null : String(o.opLevel)))}</td>
      <td>${e(o.name)}</td><td>${e(o.surgeon)}</td><td>${e(o.assistant1)}</td><td>${e(o.assistant2)}</td>
      <td>${e(dictLabel('FP_INCISION', o.incision))}${o.healing ? '/' + e(dictLabel('FP_HEALING', o.healing)) : ''}</td><td>${e(dictLabel('FP_ANESTHESIA', o.anesthesia))}</td><td>${e(o.anesthetist)}</td></tr>`).join('')}
    ${Array.from({ length: Math.max(0, 5 - ops.length) }, () => '<tr>' + '<td>&nbsp;</td>'.repeat(10) + '</tr>').join('')}
  </table>
  <table class="grid">
    ${row(cell(f('dischargeWay'), dl('DISCHARGE_WAY', 'dischargeWay'), 3), cell(f('receivingOrg'), val('receivingOrg'), 3))}
    ${row(cell(f('readmit31'), dl('FP_READMIT', 'readmit31'), 3), cell(f('readmitPurpose'), val('readmitPurpose'), 3))}
    ${row(cell(f('coma') + ' · ' + f('comaBefore'), coma('comaBefore'), 3), cell(f('comaAfter'), coma('comaAfter'), 3))}
  </table>
  <table class="list fees">
    <tr><th colspan="2">${e(t('fp.sec.fees'))}</th><th colspan="2">${e(t('fp.fee.feeTotal'))}：${val('feeTotal')}　${e(t('fp.fee.feeSelf'))}：${val('feeSelf')}</th></tr>
    ${FEE_GROUPS.map((g) => `<tr><td class="g">${e(t(`fp.feeGroup.${g.group}`))}</td><td colspan="3">${g.items.map((k) => `${e(t(`fp.fee.${k}`))}：${val(k)}`).join('　')}</td></tr>`).join('')}
  </table>
  <div class="foot">${e(p.admissionNo)} · ${e(t(`fp.status.${p.status}`))}${p.codedName ? ' · ' + e(t('fp.codedBy', { name: p.codedName, at: (p.codedAt ?? '').slice(0, 16).replace('T', ' ') })) : ''}</div>
</div>`

  const css = `<style>
.fs{width:210mm;height:297mm;padding:10mm 10mm;box-sizing:border-box;font-size:9pt;line-height:1.35}
.fs .org{text-align:center;font-size:12pt}
.fs .title{text-align:center;font-size:16pt;font-weight:700;letter-spacing:4px;margin:1mm 0 3mm}
.fs table{width:100%;border-collapse:collapse;margin-bottom:2mm;table-layout:fixed}
.fs td,.fs th{border:1px solid #000;padding:1mm 1.2mm;vertical-align:top;word-break:break-all}
.fs th{font-weight:600;background:#f2f2f2}
.fs .l{color:#333}
.fs .v{font-weight:600}
.fs .list td{height:5mm}
.fs .fees td.g{width:32mm;font-weight:600}
.fs .foot{margin-top:4mm;text-align:right;color:#555}
</style>`
  return css + page1 + page2
}
