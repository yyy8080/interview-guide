import { randomUUID } from 'node:crypto';
import { expect, test, type Page, type Route } from '@playwright/test';
import type { WeComNotificationSettings } from '../src/types/recruitment';
import { E2E_ADMIN_TOKEN, seedAdminAuth } from './helpers/auth';

const url = '**/api/admin/mail/wecom/notifications';
const ok = (route: Route, data: unknown) =>
  route.fulfill({ json: { code: 200, message: 'success', data } });

const defaults: WeComNotificationSettings = {
  enabled: false, webhookSet: false, notifyApplication: true, notifyInterview: true, notifyReply: false,
  inboxChannel: 'IMAP', wecomInboxAvailable: false,
  imapHost: null, imapUsername: null, imapPasswordSet: false, lastCheckedAt: null, inboxError: null,
  lastSentAt: null, deliveryError: null,
};

async function openMailSettings(page: Page) {
  await seedAdminAuth(page);
  await page.route('**/api/admin/mail/settings', route => {
    expect(route.request().method()).toBe('GET');
    return ok(route, { enabled: false, channel: 'SMTP' });
  });
  await page.route('**/api/admin/mail/templates', route => ok(route, []));
  await page.goto('/admin/mail');
  await expect(page.getByRole('button', { name: '保存 SMTP 配置' })).toBeVisible();
}

test('企微通知独立加载，校验官方地址，保存后可在未启用时发送测试消息', async ({ page }) => {
  const webhookUrl = 'https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=' + randomUUID();
  let loaded = false;
  let saved = false;
  await page.route(url, route => {
    const req = route.request();
    expect(req.headers().authorization).toBe(`Bearer ${E2E_ADMIN_TOKEN}`);
    if (req.method() === 'GET') {
      loaded = true;
      return ok(route, defaults);
    }
    expect(req.method()).toBe('PUT');
    expect(req.postDataJSON()).toEqual({
      enabled: false, webhookUrl, notifyApplication: true, notifyInterview: true, notifyReply: false,
    });
    saved = true;
    return ok(route, { ...defaults, webhookSet: true });
  });
  await page.route(`${url}/test`, route => {
    expect(route.request().method()).toBe('POST');
    expect(route.request().postData()).toBeFalsy();
    return ok(route, null);
  });
  await openMailSettings(page);
  expect(loaded).toBe(false);
  await page.getByRole('button', { name: '企微通知' }).click();
  const address = page.getByLabel('群机器人 Webhook 地址');
  const testButton = page.getByRole('button', { name: '发送测试通知' });
  const save = page.getByRole('button', { name: '保存企微通知' });
  await expect(testButton).toBeDisabled();
  await expect(address).toHaveAttribute('type', 'password');
  await address.fill('https://qyapi.weixin.qq.com.example.com/cgi-bin/webhook/send?key=invalid');
  await save.click();
  await expect(page.getByRole('alert')).toContainText('请粘贴完整');
  expect(saved).toBe(false);
  await address.fill(webhookUrl);
  await save.click();
  await expect(address).toHaveValue('');
  expect(saved).toBe(true);
  await testButton.click();
  await expect(page.getByText('测试消息已发送，请到企业微信群查看。')).toBeVisible();
});

test('邮件回复默认复用已保存的企微发件配置，不要求授权码，保存后可测试收件箱', async ({ page }) => {
  const settings = { ...defaults, inboxChannel: 'WECOM_API', wecomInboxAvailable: true, webhookSet: true };
  const updates: unknown[] = [];
  await page.route(url, route => {
    if (route.request().method() === 'GET') return ok(route, settings);
    expect(route.request().method()).toBe('PUT');
    updates.push(route.request().postDataJSON());
    return ok(route, { ...settings, enabled: true, notifyReply: true });
  });
  await page.route(`${url}/test-inbox`, route => {
    expect(route.request().method()).toBe('POST');
    expect(route.request().postData()).toBeFalsy();
    return ok(route, null);
  });
  await openMailSettings(page);
  await page.getByRole('button', { name: '企微通知' }).click();
  await page.getByRole('checkbox', { name: '启用企业微信群通知' }).check();
  await page.getByRole('checkbox', { name: /邮件回复/ }).check();
  const api = page.getByRole('radio', { name: /复用发件配置/ });
  const testInbox = page.getByRole('button', { name: '测试收件箱' });
  await expect(api).toBeChecked();
  await expect(page.getByText(/只解析邮件头/)).toBeVisible();
  await expect(testInbox).toBeDisabled();
  await page.getByRole('radio', { name: /IMAPS/ }).check();
  await page.getByLabel('收件邮箱账号').fill('hr@example.com');
  await page.getByLabel('收件箱授权码 / 密码').fill(randomUUID());
  await api.check();
  await expect(page.getByLabel('收件邮箱账号')).toHaveCount(0);
  await expect(page.getByLabel('收件箱授权码 / 密码')).toHaveCount(0);
  await page.getByRole('button', { name: '保存企微通知' }).click();
  await expect(page.getByText('企微通知已启用。')).toBeVisible();
  expect(updates).toEqual([{
    enabled: true, notifyApplication: true, notifyInterview: true, notifyReply: true,
    inboxChannel: 'WECOM_API',
  }]);
  await testInbox.click();
  await expect(page.getByText('收件箱连接成功。')).toBeVisible();
  await page.getByRole('radio', { name: /IMAPS/ }).check();
  await expect(testInbox).toBeDisabled();
});

test('切换企微收件未保存时禁止测试，缺少已保存的发件配置时提示并拦截保存', async ({ page }) => {
  await page.route(url, route => {
    expect(route.request().method()).toBe('GET');
    return ok(route, {
      ...defaults, notifyReply: true, imapHost: 'imap.exmail.qq.com',
      imapUsername: 'hr@example.com', imapPasswordSet: true,
    });
  });
  await openMailSettings(page);
  await page.getByRole('button', { name: '企微通知' }).click();
  const testInbox = page.getByRole('button', { name: '测试收件箱' });
  await expect(testInbox).toBeEnabled();
  await page.getByRole('radio', { name: /复用发件配置/ }).check();
  await expect(testInbox).toBeDisabled();
  await expect(page.getByText(/请先在「发件通道配置」/)).toBeVisible();
  await page.getByRole('button', { name: '保存企微通知' }).click();
  await expect(page.getByRole('alert')).toContainText('发件通道配置');
  await page.getByRole('radio', { name: /IMAPS/ }).check();
  await expect(testInbox).toBeEnabled();
});

test('IMAPS 模式需独立授权，已保存密钥不回显、更换账号需重填', async ({ page }) => {
  const imapPassword = randomUUID();
  const imapUsername = 'hr@example.com';
  const updates: unknown[] = [];
  await page.route(url, route => {
    if (route.request().method() === 'GET') return ok(route, { ...defaults, webhookSet: true, wecomInboxAvailable: true });
    updates.push(route.request().postDataJSON());
    return ok(route, {
      ...defaults, enabled: true, webhookSet: true, notifyReply: true, wecomInboxAvailable: true,
      imapHost: 'imap.exmail.qq.com', imapUsername, imapPasswordSet: true,
    });
  });
  await page.route(`${url}/test-inbox`, route => {
    expect(route.request().method()).toBe('POST');
    expect(route.request().postData()).toBeFalsy();
    return ok(route, null);
  });
  await openMailSettings(page);
  await page.getByRole('button', { name: '企微通知' }).click();
  await page.getByRole('checkbox', { name: '启用企业微信群通知' }).check();
  await page.getByRole('checkbox', { name: /邮件回复/ }).check();
  const account = page.getByLabel('收件邮箱账号');
  const password = page.getByLabel('收件箱授权码 / 密码');
  const save = page.getByRole('button', { name: '保存企微通知' });
  const testInbox = page.getByRole('button', { name: '测试收件箱' });
  await expect(testInbox).toBeDisabled();
  await account.fill(imapUsername);
  await password.fill(imapPassword);
  await save.click();
  await expect(password).toHaveValue('');
  const options = {
    enabled: true, notifyApplication: true, notifyInterview: true, notifyReply: true,
    inboxChannel: 'IMAP', imapHost: 'imap.exmail.qq.com', imapUsername,
  };
  expect(updates).toEqual([{ ...options, imapPassword }]);
  await testInbox.click();
  await expect(page.getByText('收件箱连接成功。')).toBeVisible();
  await account.fill('another@example.com');
  await expect(testInbox).toBeDisabled();
  await save.click();
  await expect(page.getByRole('alert')).toContainText('请重新填写授权码');
  await account.fill(imapUsername);
  await save.click();
  await expect(page.getByText('企微通知已启用。')).toBeVisible();
  expect(updates[1]).toEqual(options);
  await expect(testInbox).toBeEnabled();
  await page.getByRole('radio', { name: /复用发件配置/ }).check();
  await expect(testInbox).toBeDisabled();
  await expect(page.getByText('请先保存企微通知，再测试收件箱。')).toBeVisible();
});

test('非管理员不可访问企微通知配置', async ({ page }) => {
  await seedAdminAuth(page, 'HR');
  await page.goto('/admin/mail');
  await expect(page.getByText('没有访问权限')).toBeVisible();
  await expect(page.getByRole('button', { name: '企微通知' })).toHaveCount(0);
});

test('读取失败可重试，保存失败保留输入且不测试未保存的地址', async ({ page }) => {
  let retry = false;
  await page.route(url, route => {
    if (route.request().method() === 'GET' && retry) {
      return ok(route, { ...defaults, webhookSet: true });
    }
    return route.fulfill({ json: { code: 500, message: '通知配置暂时不可用', data: null } });
  });
  await openMailSettings(page);
  await page.getByRole('button', { name: '企微通知' }).click();
  await expect(page.getByRole('alert')).toContainText('无法读取企微通知配置');
  retry = true;
  await page.getByRole('button', { name: '重试' }).click();
  const address = page.getByLabel('群机器人 Webhook 地址');
  const newWebhook = 'https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=' + randomUUID();
  await address.fill(newWebhook);
  await page.getByRole('button', { name: '保存企微通知' }).click();
  await expect(page.getByRole('alert')).toContainText('通知配置暂时不可用');
  await expect(address).toHaveValue(newWebhook);
  await expect(page.getByRole('button', { name: '发送测试通知' })).toBeDisabled();
});
