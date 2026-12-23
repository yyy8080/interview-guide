import { randomUUID } from 'node:crypto';
import { expect, test, type Page } from '@playwright/test';
import { E2E_ADMIN_TOKEN } from './helpers/auth';

const username = 'demo-hr';
const remember = (page: Page) => page.getByRole('checkbox', { name: /记住密码/ });
const login = (page: Page) => page.getByRole('button', { name: '登录', exact: true }).click();

async function openLogin(page: Page, manager: 'available' | 'rejected' | 'missing' = 'available') {
  const password = randomUUID();
  const saved: unknown[] = [];
  const requests: unknown[] = [];
  const context = page.context();
  await context.exposeFunction('recordTestCredential', (value: unknown) => saved.push(value));
  await context.addInitScript(mode => {
    class MockPasswordCredential {
      constructor(data: { id: string; password: string }) {
        Object.assign(this, data);
      }
    }
    Object.defineProperty(window, 'PasswordCredential', {
      value: mode === 'missing' ? undefined : MockPasswordCredential,
    });
    Object.defineProperty(navigator, 'credentials', {
      value: {
        async store(credential: MockPasswordCredential) {
          await Reflect.get(window, 'recordTestCredential')(credential);
          if (mode === 'rejected') throw new DOMException('Denied', 'NotAllowedError');
        },
      },
    });
  }, manager);
  await context.route('**/api/admin/auth/login', route => {
    const data = route.request().postDataJSON();
    requests.push(data);
    if (data.password !== password) {
      return route.fulfill({ json: { code: 401, message: '用户名或密码错误' } });
    }
    return route.fulfill({ json: {
      code: 200, message: 'success',
      data: {
        token: E2E_ADMIN_TOKEN, expiresAt: '2099-01-01T00:00:00Z',
        user: { id: 1, username, role: 'HR', enabled: true },
      },
    } });
  });
  await page.goto('/admin/account');
  await expect(remember(page)).not.toBeChecked();
  return { password, saved, requests };
}

test('浏览器填值后仍需手动登录，仅成功时请求保存密码，刷新保留会话而新标签页仍需登录', async ({ page }) => {
  const { password, saved, requests } = await openLogin(page);
  const account = page.locator('input[name="username"]');
  const secret = page.locator('input[name="password"]');
  await expect(account).toHaveAttribute('autocomplete', 'username');
  await expect(secret).toHaveAttribute('autocomplete', 'current-password');
  await expect(secret).toHaveAttribute('type', 'password');
  // 部分密码管理器直接写入 DOM，不触发 React 的 onChange。
  await account.evaluate((input: HTMLInputElement, value) => { input.value = value; }, username);
  await secret.evaluate((input: HTMLInputElement, value) => { input.value = value; }, password);
  await remember(page).check();
  expect(requests).toHaveLength(0);
  expect(saved).toHaveLength(0);
  await login(page);
  await expect(page).toHaveURL(/\/admin\/account$/);
  expect(requests).toEqual([{ username, password }]);
  await expect.poll(() => saved).toEqual([{ id: username, password }]);
  const storage = await page.evaluate(() => ({
    local: JSON.stringify(localStorage),
    session: JSON.stringify(sessionStorage),
    token: sessionStorage.getItem('ig_admin_token'),
  }));
  expect(storage.local).not.toContain(password);
  expect(storage.local).not.toContain(username);
  expect(storage.local).not.toContain(E2E_ADMIN_TOKEN);
  expect(storage.session).not.toContain(password);
  expect(storage.token).toBe(E2E_ADMIN_TOKEN);
  await page.reload();
  await expect(page.getByTitle('退出登录')).toBeVisible();
  const next = await page.context().newPage();
  await next.goto('/admin');
  await expect(remember(next)).toBeChecked();
  await next.close();
  await page.getByTitle('退出登录').click();
  await expect(remember(page)).toBeChecked();
  expect(requests).toHaveLength(1);
  expect(await page.evaluate(() => sessionStorage.getItem('ig_admin_token'))).toBeNull();
});

test('登录失败或取消勾选时不请求浏览器保存账号密码', async ({ page }) => {
  const { password, saved } = await openLogin(page);
  await page.locator('[name="username"]').fill(username);
  await page.locator('[name="password"]').fill(randomUUID());
  await remember(page).check();
  await login(page);
  await expect(page.getByText('用户名或密码错误')).toBeVisible();
  expect(saved).toHaveLength(0);
  await remember(page).uncheck();
  await page.locator('[name="password"]').fill(password);
  await login(page);
  await expect(page).toHaveURL(/\/admin\/account$/);
  expect(saved).toHaveLength(0);
});

for (const mode of ['missing', 'rejected'] as const) {
  test(`浏览器${mode === 'missing' ? '不支持' : '拒绝'}保存密码时仍可正常登录`, async ({ page }) => {
    const { password, saved } = await openLogin(page, mode);
    await page.locator('[name="username"]').fill(username);
    await page.locator('[name="password"]').fill(password);
    await remember(page).check();
    await login(page);
    await expect(page).toHaveURL(/\/admin\/account$/);
    await expect.poll(() => saved.length).toBe(mode === 'rejected' ? 1 : 0);
  });
}
