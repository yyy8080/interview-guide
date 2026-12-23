import { expect, test, type Route } from '@playwright/test';
import type { OfflineInterviewSettings } from '../src/types/offlineInterviewSettings';
import type { OfflineInterviewRequest } from '../src/types/recruitment';
import { E2E_ADMIN_TOKEN, seedAdminAuth } from './helpers/auth';

const settingsUrl = '**/api/admin/settings/offline-interview';
const detailUrl = '**/api/admin/applications/101';
const ok = (route: Route, data: unknown) =>
  route.fulfill({ json: { code: 200, message: 'success', data } });
const detail = {
  id: 101, candidateName: '王小明', jobTitle: '前端工程师', submittedAt: '2026-12-23T10:00:00',
  status: 'HR_APPROVED', offlineInterview: null, logs: [], emails: [],
};
const configured = {
  enabled: true,
  slots: [
    { dayOfWeek: 1, time: '10:00' },
    { dayOfWeek: 7, time: '09:00' },
    { dayOfWeek: 7, time: '14:30' },
  ],
  durationMinutes: 45, roundNumber: 2, location: '总部 A 座', interviewer: '陈总监', notes: '请携带纸质简历',
} satisfies OfflineInterviewSettings;

// 即使 HR 在其他时区登录，也应按公司时区计算最近可用时段。
test.use({ timezoneId: 'UTC' });

test('管理员可保存每周多个线下面试时段与共用信息，刷新后保留', async ({ page }) => {
  await seedAdminAuth(page);
  let saved: OfflineInterviewSettings = {
    enabled: false, slots: [], durationMinutes: 60, roundNumber: 1, location: '', interviewer: null, notes: null,
  };
  await page.route(settingsUrl, route => {
    const req = route.request();
    expect(req.headers().authorization).toBe(`Bearer ${E2E_ADMIN_TOKEN}`);
    if (req.method() !== 'GET') {
      expect(req.method()).toBe('PUT');
      saved = req.postDataJSON();
    }
    return ok(route, { ...saved, timeZone: 'Asia/Shanghai' });
  });

  await page.goto('/settings');
  const toggle = page.getByRole('switch', { name: '启用线下面试预填' });
  await toggle.click();
  for (const [i, slot] of configured.slots.entries()) {
    await page.getByRole('button', { name: '添加时段' }).click();
    await page.getByLabel(`星期 ${i + 1}`).selectOption(String(slot.dayOfWeek));
    await page.getByLabel(`开始时间 ${i + 1}`).fill(slot.time);
  }
  await page.getByLabel('预计时长（分钟）').fill('45');
  await page.getByLabel('轮次').fill('2');
  await page.getByLabel('线下面试地点').fill(configured.location);
  await page.getByLabel('面试官').fill(configured.interviewer);
  await page.getByLabel('携带材料 / 备注说明').fill(configured.notes);
  await page.getByRole('button', { name: '保存线下面试设置' }).click();
  await expect(page.getByText('线下面试设置已保存')).toBeVisible();
  expect(saved).toEqual(configured);
  await page.reload();
  await expect(toggle).toBeChecked();
  await expect(page.getByLabel('开始时间 3')).toHaveValue('14:30');
  await expect(page.getByLabel('线下面试地点')).toHaveValue(configured.location);

  await page.route('**/api/llm-provider/**', route =>
    ok(route, route.request().url().endsWith('/list') ? [] : {}));
  await page.getByRole('link', { name: '模型与语音', exact: true }).click();
  await expect(page.getByText('暂无 Provider，点击上方按钮新增')).toBeVisible();
  await page.getByRole('link', { name: '线下面试', exact: true }).click();
  await expect(toggle).toBeChecked();
});

test('HR 审核通过后预填最近未来时段，临时修改仅用于本次邀约，改期保留原安排', async ({ page }) => {
  await seedAdminAuth(page, 'HR');
  // 周日 9 点已到：今天下午优先于明天上午，9 点场顺延到下一周（跨年）。
  await page.clock.setFixedTime(new Date('2026-12-27T09:00:00+08:00'));
  const invitations: OfflineInterviewRequest[] = [];
  let current = { ...detail, status: 'AI_PASSED' };
  await page.route(settingsUrl, route => {
    expect(route.request().method()).toBe('GET');
    return ok(route, { ...configured, timeZone: 'Asia/Shanghai' });
  });
  await page.route(detailUrl, route => ok(route, current));
  await page.route(`${detailUrl}/approve`, route => {
    current = detail;
    return ok(route, current);
  });
  await page.route(`${detailUrl}/offline-interview`, route => {
    const payload = route.request().postDataJSON();
    invitations.push(payload);
    return ok(route, {
      ...detail, status: 'OFFLINE_SCHEDULED', offlineInterview: { ...payload, confirmStatus: 'PENDING' },
    });
  });

  await page.goto('/admin/applications/101');
  await page.getByRole('button', { name: '审核通过（进入线下邀约）' }).click();
  const time = page.getByLabel('面试时间 *');
  const location = page.getByLabel('线下面试地点 *');
  const slots = page.getByLabel('选择固定时段');
  await expect(time).toHaveValue('2026-12-27T14:30');
  await expect(location).toHaveValue(configured.location);
  await expect(page.getByLabel('预计时长（分钟） *')).toHaveValue('45');
  await expect(page.getByLabel('轮次')).toHaveValue('2');
  await expect(page.getByLabel('面试官')).toHaveValue(configured.interviewer);
  await expect(page.getByLabel('携带材料 / 备注说明')).toHaveValue(configured.notes);
  await expect(page.getByRole('link', { name: '线下面试设置' })).toHaveCount(0);

  await page.reload();
  await expect(time).toHaveValue('2026-12-27T14:30');
  await slots.selectOption('2027-01-03T09:00');
  await expect(time).toHaveValue('2027-01-03T09:00');
  await time.fill('2027-01-04T11:20');
  await location.fill('分部 B 座');
  expect(invitations).toHaveLength(0);
  await page.getByRole('button', { name: '保存并发送线下面试邀请' }).click();
  await expect(page.getByRole('button', { name: '更新安排并重发邀约邮件' })).toBeVisible();
  expect(invitations).toEqual([{
    interviewTime: '2027-01-04T11:20:00', durationMinutes: 45, roundNumber: 2,
    location: '分部 B 座', interviewer: configured.interviewer, notes: configured.notes,
  }]);

  await page.route(detailUrl, route => ok(route, {
    ...detail, status: 'OFFLINE_SCHEDULED',
    offlineInterview: { ...invitations[0], confirmStatus: 'RESCHEDULE_REQUESTED' },
  }));
  await page.reload();
  await expect(page.getByText('候选人申请调整线下面试时间')).toBeVisible();
  await expect(time).toHaveValue('2027-01-04T11:20');
  await expect(location).toHaveValue('分部 B 座');
  await expect(slots).toHaveCount(0);
});

test('公司设置返回较慢时保留已手动填写的字段，其余内容正常预填', async ({ page }) => {
  await seedAdminAuth(page, 'HR');
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  await page.route(detailUrl, route => ok(route, detail));
  await page.route(settingsUrl, async route => {
    await pending;
    await ok(route, { ...configured, timeZone: 'Asia/Shanghai' });
  });
  const requested = page.waitForRequest(settingsUrl);
  await page.goto('/admin/applications/101');
  await requested;
  const location = page.getByLabel('线下面试地点 *');
  await location.fill('临时会客室');
  release();
  await expect(page.getByLabel('面试官')).toHaveValue(configured.interviewer);
  await expect(location).toHaveValue('临时会客室');
});

test('读取预填设置失败仍能手动安排，管理员可直接进入设置', async ({ page }) => {
  await seedAdminAuth(page);
  await page.route(detailUrl, route => ok(route, detail));
  await page.route(settingsUrl, route => route.fulfill({ json: { code: 500, message: '读取失败', data: null } }));
  await page.goto('/admin/applications/101');
  await expect(page.getByText('未能加载公司设置，请手动填写。')).toBeVisible();
  await page.getByLabel('面试时间 *').fill('2027-01-04T11:20');
  await page.getByLabel('线下面试地点 *').fill('总部 A 座');
  await expect(page.getByRole('button', { name: '保存并发送线下面试邀请' })).toBeEnabled();
  await expect(page.getByRole('link', { name: '线下面试设置' })).toHaveAttribute('href', '/settings#offline-interview');
});

test('只读面试官打开已通过的投递不会读取公司设置或显示邀约表单', async ({ page }) => {
  await seedAdminAuth(page, 'INTERVIEWER');
  let requested = false;
  await page.route(settingsUrl, route => {
    requested = true;
    return ok(route, configured);
  });
  await page.route(detailUrl, route => ok(route, detail));
  await page.goto('/admin/applications/101');
  await expect(page.getByRole('heading', { name: detail.candidateName })).toBeVisible();
  await expect(page.getByLabel('面试时间 *')).toHaveCount(0);
  expect(requested).toBe(false);
});
