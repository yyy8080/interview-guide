const REMEMBER_KEY = 'ig_admin_remember_password';

export function remembersAdminPassword(): boolean {
  return localStorage.getItem(REMEMBER_KEY) === '1';
}

/** 网站只记录勾选偏好，账号密码交给浏览器的密码管理器，不主动取回或提交。 */
export async function savePasswordPreference(remember: boolean, username: string, password: string) {
  try {
    if (!remember) {
      localStorage.removeItem(REMEMBER_KEY);
      return;
    }
    localStorage.setItem(REMEMBER_KEY, '1');

    // 未实现 PasswordCredential 的浏览器仍可通过标准表单的 autocomplete 保存和填充。
    const { PasswordCredential } = window as Window & {
      PasswordCredential?: new (data: { id: string; password: string }) => Credential;
    };
    if (window.isSecureContext && PasswordCredential && navigator.credentials?.store) {
      await navigator.credentials.store(new PasswordCredential({ id: username, password }));
    }
  } catch {
    // 用户拒绝保存、浏览器策略或存储限制都不应影响已经成功的登录。
    return;
  }
}
