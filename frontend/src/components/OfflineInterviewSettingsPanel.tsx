import { useEffect, useState, type FormEvent } from 'react';
import { CheckCircle2, Clock, Loader2, Plus, Save, Trash2 } from 'lucide-react';
import { offlineInterviewSettingsApi } from '../api/offlineInterviewSettings';
import { getErrorMessage } from '../api/request';
import type { OfflineInterviewSettings } from '../types/offlineInterviewSettings';
import {
  formatOfflineTime, formatOfflineTimeZone, OFFLINE_WEEKDAYS, upcomingOfflineTimes,
} from '../utils/offlineInterviewSettings';

const MAX_SLOTS = 14;
const inputClass = 'dark-input w-full min-w-0 rounded-lg px-3 py-2 text-sm outline-none';
const labelClass = 'flex flex-col gap-1.5 text-sm font-medium text-slate-700 dark:text-slate-200';

export default function OfflineInterviewSettingsPanel() {
  const [settings, setSettings] = useState<OfflineInterviewSettings | null>(null);
  const [retry, setRetry] = useState(0);
  const [error, setError] = useState('');
  const [saving, setSaving] = useState(false);
  const [saved, setSaved] = useState(false);

  useEffect(() => {
    let cancelled = false;
    setError('');
    offlineInterviewSettingsApi.get()
      .then(data => { if (!cancelled) setSettings(data); })
      .catch(err => { if (!cancelled) setError(getErrorMessage(err)); });
    return () => { cancelled = true; };
  }, [retry]);

  if (!settings) {
    return (
      <div className="dark-card flex items-center justify-center gap-3 p-8 text-sm">
        {error ? (
          <>
            <span role="alert" className="text-red-600 dark:text-red-400">读取线下面试设置失败：{error}</span>
            <button className="btn-secondary rounded-lg px-3 py-2" onClick={() => setRetry(retry + 1)}>重试</button>
          </>
        ) : (
          <Loader2 aria-label="正在读取线下面试设置" className="h-6 w-6 animate-spin text-primary-500" />
        )}
      </div>
    );
  }

  const { enabled, slots, durationMinutes, roundNumber, location, interviewer, notes, timeZone } = settings;
  const [nextTime] = upcomingOfflineTimes(slots, new Date(), timeZone);

  const edit = (patch: Partial<OfflineInterviewSettings>) => {
    setSettings({ ...settings, ...patch });
    setSaved(false);
    setError('');
  };

  const addSlot = () => {
    // 优先选择尚未添加的工作日，避免连续添加相同时段。
    for (const time of ['10:00', '14:00']) {
      for (let dayOfWeek = 1; dayOfWeek <= 7; dayOfWeek++) {
        if (!slots.some(slot => slot.dayOfWeek === dayOfWeek && slot.time === time)) {
          edit({ slots: [...slots, { dayOfWeek, time }] });
          return;
        }
      }
    }
  };

  const editSlot = (index: number, patch: Partial<OfflineInterviewSettings['slots'][number]>) => {
    edit({ slots: slots.map((slot, i) => i === index ? { ...slot, ...patch } : slot) });
  };

  const save = async (event: FormEvent) => {
    event.preventDefault();
    if (saving) return;
    if (enabled && !slots.length) {
      setError('请至少添加一个每周面试时段');
      return;
    }
    if (enabled && !location.trim()) {
      setError('请填写线下面试地点');
      return;
    }
    if (new Set(slots.map(slot => `${slot.dayOfWeek}-${slot.time}`)).size !== slots.length) {
      setError('面试时段重复，请调整星期或开始时间');
      return;
    }
    setSaving(true);
    setSaved(false);
    setError('');
    try {
      setSettings(await offlineInterviewSettingsApi.update({
        ...settings,
        location: location.trim(),
        interviewer: interviewer?.trim() || null,
        notes: notes?.trim() || null,
      }));
      setSaved(true);
    } catch (err) {
      setError(getErrorMessage(err));
    } finally {
      setSaving(false);
    }
  };

  return (
    <section id="offline-interview" className="dark-card scroll-mt-36 p-6">
      <form onSubmit={save}>
        <fieldset disabled={saving} className="min-w-0 space-y-5">
          <div>
            <div className="flex flex-wrap items-center justify-between gap-3">
              <h2 className="dark-text text-lg font-bold">线下面试设置</h2>
              <label className="flex cursor-pointer items-center gap-2 text-sm font-medium">
                启用线下面试预填
                <input
                  type="checkbox"
                  role="switch"
                  checked={enabled}
                  onChange={e => edit({ enabled: e.target.checked })}
                  className="h-6 w-11 cursor-pointer appearance-none rounded-full bg-slate-300 p-1 transition-colors
                    before:block before:h-4 before:w-4 before:rounded-full before:bg-white before:shadow-sm before:transition-transform
                    checked:bg-primary-600 checked:before:translate-x-5 dark:bg-slate-600 dark:checked:bg-primary-500"
                />
              </label>
            </div>
            <p className="dark-text-muted mt-2 text-sm leading-relaxed">
              全部岗位共用。审核通过后自动填入最近的面试时段和邀约信息，确认后才会发送。已发出的邀约不受影响。
            </p>
          </div>

          <div className="space-y-3 rounded-xl bg-slate-50 p-4 dark:bg-slate-900/50">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h3 className="dark-text flex items-center gap-2 text-sm font-semibold">
                <Clock className="h-4 w-4 text-primary-500" />
                每周面试时段（{formatOfflineTimeZone(timeZone)}）
                <span className="dark-text-muted text-xs font-normal">{slots.length}/{MAX_SLOTS}</span>
              </h3>
              <button
                type="button"
                disabled={slots.length >= MAX_SLOTS}
                onClick={addSlot}
                className="flex items-center gap-1 rounded-lg px-2 py-1 text-sm font-medium text-primary-600 hover:bg-primary-100 disabled:opacity-50 dark:text-primary-300 dark:hover:bg-primary-900/50"
              >
                <Plus className="h-4 w-4" />添加时段
              </button>
            </div>
            {slots.length === 0 ? (
              <p className="dark-text-muted text-sm">暂无时段。启用预填前，请至少添加一个时段。</p>
            ) : (
              <div className="grid gap-3 lg:grid-cols-2 lg:gap-x-6">
                {slots.map((slot, index) => (
                  <div key={index} className="grid grid-cols-[1fr_1.3fr_auto] items-center gap-2">
                    <select
                      aria-label={`星期 ${index + 1}`}
                      value={slot.dayOfWeek}
                      onChange={e => editSlot(index, { dayOfWeek: Number(e.target.value) })}
                      className={inputClass}
                    >
                      {OFFLINE_WEEKDAYS.map((name, i) => <option key={name} value={i + 1}>{name}</option>)}
                    </select>
                    <input
                      aria-label={`开始时间 ${index + 1}`}
                      type="time"
                      required
                      value={slot.time}
                      onChange={e => editSlot(index, { time: e.target.value })}
                      className={inputClass}
                    />
                    <button
                      type="button"
                      aria-label={`删除时段 ${index + 1}`}
                      onClick={() => edit({ slots: slots.filter((_, i) => i !== index) })}
                      className="rounded-lg p-2 text-slate-500 hover:bg-red-100 hover:text-red-600 dark:text-slate-400 dark:hover:bg-red-900/40 dark:hover:text-red-300"
                    >
                      <Trash2 className="h-4 w-4" />
                    </button>
                  </div>
                ))}
              </div>
            )}
            {nextTime && (
              <p className="text-sm text-primary-700 dark:text-primary-300">最近时段预览：{formatOfflineTime(nextTime)}</p>
            )}
          </div>

          <div className="grid gap-4 md:grid-cols-3">
            <label className={labelClass}>
              预计时长（分钟）
              <input
                type="number" min={10} max={480} required className={inputClass}
                value={durationMinutes || ''} onChange={e => edit({ durationMinutes: Number(e.target.value) })}
              />
            </label>
            <label className={labelClass}>
              轮次
              <input
                type="number" min={1} max={20} required className={inputClass}
                value={roundNumber || ''} onChange={e => edit({ roundNumber: Number(e.target.value) })}
              />
            </label>
            <label className={labelClass}>
              面试官
              <input
                maxLength={255} placeholder="如：张工" className={inputClass}
                value={interviewer ?? ''} onChange={e => edit({ interviewer: e.target.value })}
              />
            </label>
            <label className={`${labelClass} md:col-span-3`}>
              线下面试地点
              <input
                required={enabled} maxLength={512} placeholder="启用后必填，请写明地址和到访楼层" className={inputClass}
                value={location} onChange={e => edit({ location: e.target.value })}
              />
            </label>
            <label className={`${labelClass} md:col-span-3`}>
              携带材料 / 备注说明
              <textarea
                rows={2} maxLength={2000} placeholder="如：请携带纸质简历，提前 10 分钟到达前台" className={inputClass}
                value={notes ?? ''} onChange={e => edit({ notes: e.target.value })}
              />
            </label>
          </div>

          <div className="flex flex-wrap items-center gap-3 border-t border-slate-100 pt-4 dark:border-slate-700">
            {error && <p role="alert" className="text-sm text-red-600 dark:text-red-400">{error}</p>}
            {saved && (
              <p role="status" className="flex items-center gap-1.5 text-sm text-emerald-600 dark:text-emerald-400">
                <CheckCircle2 className="h-4 w-4" />线下面试设置已保存
              </p>
            )}
            <button type="submit" className="btn-primary ml-auto flex items-center gap-2 rounded-xl px-5 py-2.5 text-sm disabled:opacity-60">
              {saving ? <Loader2 className="h-4 w-4 animate-spin" /> : <Save className="h-4 w-4" />}
              保存线下面试设置
            </button>
          </div>
        </fieldset>
      </form>
    </section>
  );
}
