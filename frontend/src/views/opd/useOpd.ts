import dayjs from 'dayjs'
import { useI18n } from 'vue-i18n'
import { printDocument } from '@/print'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import type { OpdSchedule, OpdVisit } from '@/api/types'

/** 时间 "08:00:00" → "08:00" */
export const hm = (v?: string | null) => (v ? v.slice(0, 5) : '')
export const money = (v?: number | null) => (v == null ? '' : Number(v).toFixed(2))
export const today = () => dayjs().format('YYYY-MM-DD')
/** 已挂号还没看诊：可以退号、补打挂号单，显示排队序号。 */
export const NOT_SEEN = ['REGISTERED', 'WAITING', 'CALLED', 'MISSED']
export const notSeen = (status: string) => NOT_SEEN.includes(status)

/** 门诊页面公用：医生 / 科室名称、号别、打印挂号单。 */
export function useOpd() {
  const { t } = useI18n()
  const { dictLabel, enumLabel, age } = useFormat()
  const { ln } = useLocaleName()

  const doctorName = (x: { doctorName?: string | null; doctorNameEn?: string | null }) =>
    x.doctorName ? ln({ name: x.doctorName, nameEn: x.doctorNameEn ?? undefined }) : t('opd.deptGeneral')
  const deptName = (v: OpdVisit) => ln({ name: v.deptName, nameEn: v.deptNameEn ?? undefined })
  const slotTime = (v: { slotStart: string; slotEnd: string }) => `${hm(v.slotStart)}-${hm(v.slotEnd)}`
  const scheduleLabel = (s: OpdSchedule) =>
    `${enumLabel('period', s.period)} ${hm(s.startTime)}-${hm(s.endTime)} · ${doctorName(s)} · ${enumLabel('clinicType', s.clinicType)}`

  /** 打印挂号单（模板 REG_SLIP）。 */
  async function printSlip(v: OpdVisit) {
    await printDocument('REG_SLIP', {
      patient: { name: v.patientName, genderName: dictLabel('GENDER', v.genderCode), ageText: age(v.age), patientNo: v.patientNo, birthDate: v.birthDate },
      visit: {
        visitNo: v.visitNo, deptName: deptName(v), doctorName: v.doctorName ? doctorName(v) : '', regTypeName: enumLabel('clinicType', v.clinicType),
        queueNo: v.queueNo == null ? '' : String(v.queueNo), fee: v.totalAmount, regTime: v.registeredAt, slotTime: slotTime(v),
      },
    }, { bizId: v.id })
  }

  return { doctorName, deptName, slotTime, scheduleLabel, printSlip }
}
