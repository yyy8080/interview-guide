import assert from 'node:assert/strict';
import test from 'node:test';
import { formatOfflineTime, formatOfflineTimeZone, upcomingOfflineTimes } from './offlineInterviewSettings.ts';

test('预览用公司日历显示星期和时区', () => {
  assert.equal(formatOfflineTime('2026-12-27T23:59'), '12月27日 周日 23:59');
  assert.equal(formatOfflineTime('2026-12-28T00:00'), '12月28日 周一 00:00');
  assert.equal(formatOfflineTimeZone(), '北京时间');
  assert.equal(formatOfflineTimeZone('UTC'), 'UTC');
});

test('按公司时区预填最近时段，当前分钟和已过时段延至下周并跨年排序', () => {
  // 上海时间 2026-12-27 周日 14:30。
  const slots = [
    { dayOfWeek: 7, time: '14:30' },
    { dayOfWeek: 1, time: '00:00' },
    { dayOfWeek: 7, time: '09:00' },
    { dayOfWeek: 7, time: '14:31' },
  ];
  assert.deepEqual(upcomingOfflineTimes(slots, new Date('2026-12-27T06:30:00Z')), [
    '2026-12-27T14:31', '2026-12-28T00:00', '2027-01-03T09:00', '2027-01-03T14:30',
  ]);
});

test('同一时刻按公司时区判定是否已跨周，不受浏览器时区影响', () => {
  const now = new Date('2026-12-27T16:00:25Z');
  const slots = [{ dayOfWeek: 1, time: '00:00' }];
  assert.deepEqual(upcomingOfflineTimes(slots, now, 'Asia/Shanghai'), ['2027-01-04T00:00']);
  assert.deepEqual(upcomingOfflineTimes(slots, now, 'UTC'), ['2026-12-28T00:00']);
});

test('编辑中未填完整的时段不参与预览', () => {
  const now = new Date('2026-12-27T06:30:00Z');
  assert.deepEqual(upcomingOfflineTimes([], now), []);
  assert.deepEqual(upcomingOfflineTimes([
    { dayOfWeek: 1, time: '' },
    { dayOfWeek: 1, time: '24:00' },
    { dayOfWeek: 2, time: '01:60' },
    { dayOfWeek: 0, time: '09:00' },
    { dayOfWeek: 2, time: '09:00' },
  ], now), ['2026-12-29T09:00']);
});
