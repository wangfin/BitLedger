/**
 * 中国大陆法定节假日（仅用于 PC 日历格子的视觉标注，不参与任何记账/统计口径）。
 *
 * 来源（随代码发布，不在运行时请求外部服务）：
 *   国务院办公厅关于 2026 年部分节假日安排的通知（国办发明电〔2025〕7 号）
 *   https://www.gov.cn/zhengce/content/202511/content_7047090.htm
 *
 * 已核对：
 *   休 01/01–01/03、02/15–02/23、04/04–04/06、05/01–05/05、
 *     06/19–06/21、09/25–09/27、10/01–10/07
 *   班 01/04、02/14、02/28、05/09、09/20、10/10
 *
 * 范围说明：仅 2026 年有官方安排；其他年份只区分通常工作日/周末，不推断农历或节日。
 */

export const HOLIDAY_SOURCE = Object.freeze({
  title: '国务院办公厅关于2026年部分节假日安排的通知（国办发明电〔2025〕7号）',
  url: 'https://www.gov.cn/zhengce/content/202511/content_7047090.htm',
  coveredYears: Object.freeze([2026]),
})

// [起, 止]（含首尾）
const HOLIDAY_RANGES_2026 = Object.freeze([
  ['2026-01-01', '2026-01-03'],
  ['2026-02-15', '2026-02-23'],
  ['2026-04-04', '2026-04-06'],
  ['2026-05-01', '2026-05-05'],
  ['2026-06-19', '2026-06-21'],
  ['2026-09-25', '2026-09-27'],
  ['2026-10-01', '2026-10-07'],
])

const MAKEUP_2026 = Object.freeze([
  '2026-01-04',
  '2026-02-14',
  '2026-02-28',
  '2026-05-09',
  '2026-09-20',
  '2026-10-10',
])

function pad2(n) {
  return n < 10 ? '0' + n : '' + n
}

function toDateStr(date) {
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}`
}

function expandRanges(ranges) {
  const set = new Set()
  ranges.forEach(([start, end]) => {
    const [sy, sm, sd] = String(start).split('-').map(Number)
    const [ey, em, ed] = String(end).split('-').map(Number)
    const cursor = new Date(sy, sm - 1, sd)
    const last = new Date(ey, em - 1, ed)
    while (cursor <= last) {
      set.add(toDateStr(cursor))
      cursor.setDate(cursor.getDate() + 1)
    }
  })
  return set
}

const HOLIDAY_SET = expandRanges(HOLIDAY_RANGES_2026)
const MAKEUP_SET = new Set(MAKEUP_2026)

/**
 * 返回某日的日历标注。
 * 优先级：补班/休假 > 周末 > 工作日。
 * @param {String} dateStr yyyy-MM-dd
 * @returns {{kind:'makeup'|'holiday'|'weekend'|'weekday', tag:'班'|'休'|'', covered:Boolean, weekend:Boolean}}
 */
export function getCalendarDayKind(dateStr) {
  const text = String(dateStr || '')
  const matched = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text)
  if (!matched) return { kind: 'weekday', tag: '', covered: false, weekend: false }
  const year = Number(matched[1])
  const month = Number(matched[2])
  const day = Number(matched[3])
  const date = new Date(year, month - 1, day)
  const weekend = date.getDay() === 0 || date.getDay() === 6
  const covered = HOLIDAY_SOURCE.coveredYears.indexOf(year) !== -1
  if (MAKEUP_SET.has(text)) return { kind: 'makeup', tag: '班', covered, weekend }
  if (HOLIDAY_SET.has(text)) return { kind: 'holiday', tag: '休', covered, weekend }
  if (weekend) return { kind: 'weekend', tag: '', covered, weekend: true }
  return { kind: 'weekday', tag: '', covered, weekend: false }
}
