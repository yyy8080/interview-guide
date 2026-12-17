import { useEffect, useState, type FormEvent } from 'react';
import { AlertCircle, CheckCircle2, Inbox, Loader2, Save, Send } from 'lucide-react';
import { mailApi } from '../api/mail';
import { getErrorMessage } from '../api/request';
import type { WeComNotificationSettings } from '../types/recruitment';
import { formatDateTime } from '../utils/date';

const IMAP_HOSTS = [
  'imap.exmail.qq.com', 'imap.qq.com', 'imap.163.com', 'imap.126.com',
  'imap.aliyun.com', 'imap.qiye.aliyun.com', 'imap.gmail.com', 'outlook.office365.com',
];
const INBOX_CHANNELS = [
  { value: 'WECOM_API', label: '企业微信邮件 API（复用发件配置）' },
  { value: 'IMAP', label: 'IMAPS（SSL 993）' },
] as const;
const WECOM_SETUP_HINT = '请先在「发件通道配置」中保存企业微信邮件 API 的企业 ID 和应用 Secret。';
const TOPICS = [
  { key: 'notifyApplication', title: '简历投递', detail: '首次投递或修改后重新提交' },
  { key: 'notifyInterview', title: '面试动态', detail: '在线面试交卷、确认线下面试或申请改期' },
  { key: 'notifyReply', title: '邮件回复', detail: '候选人直接回复招聘邮件' },
] as const;
const inputClass =
  'w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm text-slate-800 focus:border-primary-500 focus:outline-none dark:border-slate-700 dark:bg-slate-800 dark:text-slate-100';
const labelClass = 'mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300';
const helpClass = 'mt-1.5 text-xs leading-relaxed text-slate-500 dark:text-slate-400';
const testButtonClass = 'btn-secondary inline-flex shrink-0 items-center justify-center gap-2 rounded-xl px-4 py-2 text-sm disabled:opacity-50';

type Action = 'save' | 'test' | 'testInbox';

export default function WeComNotificationPanel() {
  const [settings, setSettings] = useState<WeComNotificationSettings | null>(null);
  const [loadError, setLoadError] = useState('');
  const [retry, setRetry] = useState(0);

  useEffect(() => {
    let cancelled = false;
    setLoadError('');
    mailApi.getWeComNotifications()
      .then(data => { if (!cancelled) setSettings(data); })
      .catch(err => { if (!cancelled) setLoadError(getErrorMessage(err)); });
    return () => { cancelled = true; };
  }, [retry]);

  if (loadError) {
    return (
      <div role="alert" className="flex items-center gap-3 text-sm text-rose-600 dark:text-rose-400">
        无法读取企微通知配置：{loadError}
        <button type="button" className={testButtonClass} onClick={() => setRetry(n => n + 1)}>重试</button>
      </div>
    );
  }
  if (!settings) {
    return (
      <div role="status" className="flex items-center justify-center gap-2 py-16 text-sm text-slate-500">
        <Loader2 className="h-5 w-5 animate-spin" />正在读取企微通知配置…
      </div>
    );
  }
  return <NotificationForm initial={settings} />;
}

function NotificationForm({ initial }: { initial: WeComNotificationSettings }) {
  const [saved, setSaved] = useState(initial);
  const [draft, setDraft] = useState(initial);
  const [webhook, setWebhook] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState<Action | null>(null);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  const webhookUrl = webhook.trim();
  const wecomInbox = draft.inboxChannel === 'WECOM_API';
  const imapHost = draft.imapHost || IMAP_HOSTS[0];
  const imapUsername = draft.imapUsername?.trim().toLowerCase() || '';
  const accountChanged = imapHost !== saved.imapHost || imapUsername !== saved.imapUsername;
  const canReusePassword = saved.imapPasswordSet && !accountChanged;
  const inboxChanged = !saved.notifyReply || draft.inboxChannel !== saved.inboxChannel ||
    (!wecomInbox && (accountChanged || !!password));
  const canTestInbox = !inboxChanged && (wecomInbox ? saved.wecomInboxAvailable : saved.imapPasswordSet);

  function validate() {
    if (webhookUrl && !/^https:\/\/qyapi\.weixin\.qq\.com\/cgi-bin\/webhook\/send\?key=[\w-]{8,128}$/.test(webhookUrl)) {
      return '请粘贴完整的企业微信群机器人 Webhook 地址，域名应为 qyapi.weixin.qq.com。';
    }
    if (draft.enabled && !webhookUrl && !saved.webhookSet) return '请先填写群机器人 Webhook 地址。';
    if (draft.enabled && !TOPICS.some(topic => draft[topic.key])) return '请至少选择一项通知内容。';
    if (!draft.notifyReply) return;
    if (wecomInbox) {
      if (!saved.wecomInboxAvailable) return WECOM_SETUP_HINT;
    } else {
      if (!imapUsername) return '请填写可收到候选人回复的邮箱账号。';
      if (!canReusePassword && !password.trim()) {
        return saved.imapPasswordSet ? '更换收件服务器或账号后，请重新填写授权码。' : '请填写收件箱授权码或密码。';
      }
    }
  }

  async function run(action: Action) {
    setError('');
    setNotice('');
    if (action === 'save') {
      const validationError = validate();
      if (validationError) {
        setError(validationError);
        return;
      }
    }
    setBusy(action);
    try {
      if (action === 'test') {
        await mailApi.testWeComNotifications();
        setNotice('测试消息已发送，请到企业微信群查看。');
      } else if (action === 'testInbox') {
        await mailApi.testWeComInbox();
        setNotice('收件箱连接成功。');
      } else {
        const updated = await mailApi.updateWeComNotifications({
          enabled: draft.enabled,
          notifyApplication: draft.notifyApplication,
          notifyInterview: draft.notifyInterview,
          notifyReply: draft.notifyReply,
          webhookUrl: webhookUrl || undefined,
          inboxChannel: draft.notifyReply ? draft.inboxChannel : undefined,
          ...(draft.notifyReply && !wecomInbox && { imapHost, imapUsername, imapPassword: password || undefined }),
        });
        setSaved(updated);
        setDraft(updated);
        setWebhook('');
        setPassword('');
        setNotice(updated.enabled ? '企微通知已启用。' : '设置已保存，企微通知未启用。');
      }
    } catch (err) {
      setError(getErrorMessage(err));
    } finally {
      setBusy(null);
    }
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    void run('save');
  }

  return (
    <form className="dark-card p-4 sm:p-6" onSubmit={submit} onChange={() => { setError(''); setNotice(''); }}>
      <fieldset disabled={busy !== null} className="min-w-0 space-y-5">
        <div>
          <label className="flex items-center gap-2 text-sm font-semibold text-slate-900 dark:text-white">
            <input
              type="checkbox"
              className="h-4 w-4 accent-primary-500"
              checked={draft.enabled}
              onChange={e => setDraft({ ...draft, enabled: e.target.checked })}
            />
            启用企业微信群通知
          </label>
          <p className={helpClass}>通过群机器人通知招聘团队，不影响候选人邮件的发送。</p>
        </div>

        <div>
          <label className={labelClass} htmlFor="wecom-webhook">群机器人 Webhook 地址</label>
          <div className="flex flex-col gap-2 sm:flex-row">
            <input
              id="wecom-webhook"
              type="password"
              autoComplete="new-password"
              className={`min-w-0 flex-1 ${inputClass}`}
              value={webhook}
              placeholder={saved.webhookSet ? '已加密保存，留空不修改' : 'https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=…'}
              onChange={e => setWebhook(e.target.value)}
            />
            <button
              type="button" className={testButtonClass}
              disabled={!saved.webhookSet || !!webhookUrl}
              onClick={() => void run('test')}
            >
              {busy === 'test' ? <Loader2 className="h-4 w-4 animate-spin" /> : <Send className="h-4 w-4" />}
              发送测试通知
            </button>
          </div>
          <p className={helpClass}>
            {saved.webhookSet && webhookUrl
              ? '更换机器人后不会补发积压的通知或历史邮件回复。请保存后再测试。'
              : '在企业微信群中添加群机器人，复制 Webhook 地址。保存后即可测试，无需先启用。'}
          </p>
          {saved.lastSentAt && <p className={helpClass}>上次推送：{formatDateTime(saved.lastSentAt)}</p>}
          {saved.deliveryError && <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">推送失败：{saved.deliveryError}</p>}
        </div>

        <fieldset className="min-w-0">
          <legend className={labelClass}>通知内容</legend>
          <div className="grid gap-3 sm:grid-cols-3">
            {TOPICS.map(({ key, title, detail }) => (
              <label key={key} className={`flex items-start gap-2 rounded-xl border p-3 ${
                draft[key]
                  ? 'border-primary-500 bg-primary-50/70 dark:border-primary-400 dark:bg-primary-900/20'
                  : 'border-slate-200 dark:border-slate-700'
              }`}>
                <input
                  type="checkbox"
                  className="mt-0.5 h-4 w-4 shrink-0 accent-primary-500"
                  checked={draft[key]}
                  onChange={e => setDraft({ ...draft, [key]: e.target.checked })}
                />
                <span>
                  <span className="block text-sm font-medium text-slate-900 dark:text-white">{title}</span>
                  <span className={`block ${helpClass}`}>{detail}</span>
                </span>
              </label>
            ))}
          </div>
        </fieldset>

        {draft.notifyReply && (
          <div className="border-t border-slate-100 pt-4 dark:border-slate-800">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h3 className="text-sm font-semibold text-slate-900 dark:text-white">回复收件箱</h3>
              <button
                type="button" className={testButtonClass}
                disabled={!canTestInbox}
                onClick={() => void run('testInbox')}
              >
                {busy === 'testInbox' ? <Loader2 className="h-4 w-4 animate-spin" /> : <Inbox className="h-4 w-4" />}
                测试收件箱
              </button>
            </div>
            <fieldset className="mt-3 flex min-w-0 flex-wrap gap-x-5 gap-y-2">
              <legend className="sr-only">收件方式</legend>
              {INBOX_CHANNELS.map(({ value, label }) => (
                <label key={value} className="flex items-center gap-2 text-sm text-slate-800 dark:text-slate-100">
                  <input
                    type="radio" name="inboxChannel" className="h-4 w-4 shrink-0 accent-primary-500"
                    value={value} checked={draft.inboxChannel === value}
                    onChange={() => { setPassword(''); setDraft({ ...draft, inboxChannel: value }); }}
                  />
                  {label}
                </label>
              ))}
            </fieldset>
            {wecomInbox ? (
              <>
                {!saved.wecomInboxAvailable && error !== WECOM_SETUP_HINT && (
                  <p className="mt-2 text-xs text-amber-700 dark:text-amber-300">{WECOM_SETUP_HINT}</p>
                )}
                <p className={helpClass}>
                  仅匹配应用邮箱新收到的招聘邮件回复，无需 IMAP 授权码。企微接口返回完整邮件，系统只解析邮件头，不保存或推送正文和附件。
                </p>
              </>
            ) : (
              <>
                <p className={helpClass}>
                  请使用能收到候选人回复的邮箱及其 IMAP 授权码或密码。启用后只读取新邮件的邮件头，不下载正文和附件。
                </p>
                <div className="mt-3 grid gap-3 sm:grid-cols-3">
                  <div>
                    <label className={labelClass} htmlFor="imap-host">收件服务器</label>
                    <select
                      id="imap-host" className={inputClass} value={imapHost}
                      onChange={e => { setPassword(''); setDraft({ ...draft, imapHost: e.target.value }); }}
                    >
                      {IMAP_HOSTS.map(host => <option key={host} value={host}>{host}</option>)}
                    </select>
                  </div>
                  <div>
                    <label className={labelClass} htmlFor="imap-account">收件邮箱账号</label>
                    <input
                      id="imap-account" type="email" className={inputClass} value={draft.imapUsername ?? ''}
                      placeholder="hr@company.com" autoComplete="off"
                      onChange={e => setDraft({ ...draft, imapUsername: e.target.value })}
                    />
                  </div>
                  <div>
                    <label className={labelClass} htmlFor="imap-secret">收件箱授权码 / 密码</label>
                    <input
                      id="imap-secret" type="password" className={inputClass} autoComplete="new-password"
                      value={password} onChange={e => setPassword(e.target.value)}
                      placeholder={canReusePassword ? '已加密保存，留空不修改' : '请输入授权码或密码'}
                    />
                  </div>
                </div>
              </>
            )}
            {inboxChanged && (!wecomInbox || saved.wecomInboxAvailable) && <p className={helpClass}>请先保存企微通知，再测试收件箱。</p>}
            {!inboxChanged && saved.lastCheckedAt && <p className={helpClass}>上次检查：{formatDateTime(saved.lastCheckedAt)}</p>}
            {!inboxChanged && saved.inboxError && <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">收件失败：{saved.inboxError}</p>}
          </div>
        )}

        <div className="flex flex-wrap items-center justify-end gap-3">
          {error && (
            <p role="alert" className="mr-auto flex items-center gap-2 text-sm text-rose-600 dark:text-rose-400">
              <AlertCircle className="h-4 w-4 shrink-0" />{error}
            </p>
          )}
          {notice && (
            <p role="status" className="mr-auto flex items-center gap-2 text-sm text-emerald-600 dark:text-emerald-400">
              <CheckCircle2 className="h-4 w-4 shrink-0" />{notice}
            </p>
          )}
          <button type="submit" className="btn-primary flex items-center gap-2 rounded-xl px-5 py-2 text-sm disabled:opacity-60">
            {busy === 'save' ? <Loader2 className="h-4 w-4 animate-spin" /> : <Save className="h-4 w-4" />}
            {busy === 'save' ? '正在保存…' : '保存企微通知'}
          </button>
        </div>
      </fieldset>
    </form>
  );
}
