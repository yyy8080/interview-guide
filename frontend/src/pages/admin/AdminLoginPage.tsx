import { FormEvent, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Loader2, LockKeyhole, Sparkles, User } from 'lucide-react';
import { authApi } from '../../api/auth';
import { getErrorMessage } from '../../api/request';
import { saveAuth } from '../../utils/authStorage';
import { remembersAdminPassword, savePasswordPreference } from '../../utils/adminPassword';
import { ADMIN_HOME_PATH } from '../../constants/routes';

/** 只允许站内相对路径作为登录后跳转目标，防止开放重定向 */
function resolveRedirect(raw: string | null): string {
  if (
    !raw
    || !raw.startsWith('/')
    || raw.startsWith('//')
    || raw.startsWith('/admin/login')
    // 根路径与 /careers 属于面试者门户，后台登录后统一进入后台首页
    || raw === '/'
    || raw.startsWith('/careers')
  ) {
    return ADMIN_HOME_PATH;
  }
  return raw;
}

export default function AdminLoginPage() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const redirect = resolveRedirect(searchParams.get('redirect'));

  const [remember, setRemember] = useState(remembersAdminPassword);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (submitting) return;
    // 密码管理器填表时不一定触发 React 的 onChange，以点击登录时的实际值为准。
    const fields = new FormData(event.currentTarget);
    const username = String(fields.get('username') ?? '').trim();
    const password = String(fields.get('password') ?? '');
    if (!username || !password) {
      setError('请输入用户名和密码');
      return;
    }
    setSubmitting(true);
    setError(null);
    try {
      const response = await authApi.login({ username, password });
      saveAuth(response);
      void savePasswordPreference(remember, username, password);
      navigate(redirect, { replace: true });
    } catch (err) {
      setError(getErrorMessage(err));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="flex min-h-screen items-center justify-center bg-gradient-to-br from-slate-50 to-indigo-50 px-4 dark:from-slate-900 dark:to-slate-800">
      <div className="dark-card w-full max-w-md p-8">
        <div className="mb-8 flex flex-col items-center gap-3 text-center">
          <div className="flex h-12 w-12 items-center justify-center rounded-xl bg-gradient-to-br from-primary-500 to-primary-600 text-white shadow-lg shadow-primary-500/30">
            <Sparkles className="h-6 w-6" />
          </div>
          <div>
            <h1 className="text-2xl font-bold text-slate-900 dark:text-white">招聘管理后台</h1>
            <p className="mt-1 text-sm text-slate-500 dark:text-slate-400">请使用 HR 账号登录</p>
          </div>
        </div>

        <form name="admin-login" method="post" autoComplete="on" className="space-y-5" onSubmit={handleSubmit}>
          <label className="block">
            <span className="mb-1.5 block text-sm font-medium text-slate-700 dark:text-slate-300">用户名</span>
            <div className="relative">
              <User className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
              <input
                id="admin-username"
                name="username"
                className="dark-input w-full rounded-xl py-2.5 pl-10 pr-3 outline-none"
                autoComplete="username"
                autoCapitalize="none"
                spellCheck={false}
                autoFocus
                placeholder="请输入用户名"
              />
            </div>
          </label>

          <label className="block">
            <span className="mb-1.5 block text-sm font-medium text-slate-700 dark:text-slate-300">密码</span>
            <div className="relative">
              <LockKeyhole className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
              <input
                id="admin-password"
                name="password"
                className="dark-input w-full rounded-xl py-2.5 pl-10 pr-3 outline-none"
                type="password"
                autoComplete="current-password"
                placeholder="请输入密码"
              />
            </div>
          </label>

          <div>
            <label className="flex w-fit cursor-pointer items-center gap-2 text-sm text-slate-700 dark:text-slate-300">
              <input
                type="checkbox"
                className="h-4 w-4 accent-primary-500"
                checked={remember}
                disabled={submitting}
                onChange={e => setRemember(e.target.checked)}
                aria-describedby={remember ? 'admin-remember-hint' : undefined}
              />
              记住密码
            </label>
            {remember && (
              <p id="admin-remember-hint" className="mt-1.5 pl-6 text-xs text-slate-500 dark:text-slate-400">
                在浏览器提示时选择“保存”，下次自动填入后仍需点击登录。
              </p>
            )}
          </div>

          {error && (
            <p role="alert" className="rounded-lg bg-red-50 px-3 py-2 text-sm text-red-600 dark:bg-red-900/20 dark:text-red-400">{error}</p>
          )}

          <button
            type="submit"
            disabled={submitting}
            className="btn-primary flex w-full items-center justify-center gap-2 rounded-xl py-2.5 disabled:cursor-not-allowed disabled:opacity-60"
          >
            {submitting && <Loader2 className="h-4 w-4 animate-spin" />}
            登录
          </button>
        </form>
      </div>
    </div>
  );
}
