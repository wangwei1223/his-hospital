import dayjs from 'dayjs'

/** 体温单时间点（时）。 */
export const VITAL_HOURS = [2, 6, 10, 14, 18, 22]

/** 最近一个已过的时间点（2/6/10/14/18/22 时），作为录入默认时间。 */
export function slotNow() {
  const n = dayjs()
  const h = [...VITAL_HOURS].reverse().find((x) => n.hour() >= x)
  return (h == null ? n.subtract(1, 'day').hour(22) : n.hour(h)).minute(0).second(0).format('YYYY-MM-DDTHH:mm:ss')
}
