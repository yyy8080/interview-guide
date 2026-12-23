import type { OfflineInterviewSettings } from '../types/offlineInterviewSettings';

const DEFAULT_OFFLINE_TIME_ZONE = 'Asia/Shanghai';
export const OFFLINE_WEEKDAYS = ['周一', '周二', '周三', '周四', '周五', '周六', '周日'];

export function formatOfflineTimeZone(timeZone = DEFAULT_OFFLINE_TIME_ZONE): string {
  return timeZone === DEFAULT_OFFLINE_TIME_ZONE ? '北京时间' : timeZone;
}

export function formatOfflineTime(value: string): string {
  const date = new Date(`${value}Z`);
  const weekday = OFFLINE_WEEKDAYS[(date.getUTCDay() + 6) % 7];
  return `${date.getUTCMonth() + 1}月${date.getUTCDate()}日 ${weekday} ${value.slice(11, 16)}`;
}

/** 按公司日历取每个周时段的下一次，返回不带时区偏移的 datetime-local 值。 */
export function upcomingOfflineTimes(
  slots: OfflineInterviewSettings['slots'],
  now = new Date(),
  timeZone = DEFAULT_OFFLINE_TIME_ZONE,
): string[] {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone, year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
  }).formatToParts(now);
  const { year, month, day, hour, minute } = Object.fromEntries(parts.map(p => [p.type, Number(p.value)]));
  // 将公司墙钟时间放在同一日历上做日期加减，不受浏览器所在时区或夏令时影响。
  const today = new Date(Date.UTC(year, month - 1, day, hour, minute));
  const times: string[] = [];
  for (const { dayOfWeek, time } of slots) {
    if (!Number.isInteger(dayOfWeek) || dayOfWeek < 1 || dayOfWeek > 7 || !/^([01]\d|2[0-3]):[0-5]\d$/.test(time)) {
      continue;
    }
    const [slotHour, slotMinute] = time.split(':').map(Number);
    const daysAhead = (dayOfWeek - today.getUTCDay() + 7) % 7;
    const next = new Date(Date.UTC(year, month - 1, day + daysAhead, slotHour, slotMinute));
    if (next <= today) next.setUTCDate(next.getUTCDate() + 7);
    times.push(next.toISOString().slice(0, 16));
  }
  return times.sort();
}
