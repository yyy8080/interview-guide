import { useEffect, useState } from 'react';
import { candidateAuthApi } from '../../api/candidate';

/** 切回招聘门户时重新核对投递策略；旧请求不能覆盖最新结果。 */
export function watchApplicationPolicy<T>(
  load: () => Promise<T>,
  onSuccess: (value: T) => void,
  onError: (error: unknown) => void,
) {
  let revision = 0;
  const refresh = async () => {
    const request = ++revision;
    try {
      const value = await load();
      if (request === revision) onSuccess(value);
    } catch (error) {
      if (request === revision) onError(error);
    }
  };
  let timer: number | undefined;
  const onResume = () => {
    // 切换标签页可能同时触发 visibilitychange 和 focus。
    window.clearTimeout(timer);
    if (!document.hidden) timer = window.setTimeout(refresh, 100);
  };

  void refresh();
  window.addEventListener('focus', onResume);
  document.addEventListener('visibilitychange', onResume);
  return () => {
    revision++;
    window.clearTimeout(timer);
    window.removeEventListener('focus', onResume);
    document.removeEventListener('visibilitychange', onResume);
  };
}

/** 未加载或读取失败时不宣称已开放，也不把候选人误导为仅限受邀。 */
export function usePublicInviteOnly(enabled = true) {
  const [inviteOnly, setInviteOnly] = useState<boolean | null>(null);

  useEffect(() => {
    if (!enabled) {
      setInviteOnly(null);
      return;
    }
    return watchApplicationPolicy(
      candidateAuthApi.getApplicationPolicy,
      policy => setInviteOnly(typeof policy?.inviteOnly === 'boolean' ? policy.inviteOnly : null),
      () => setInviteOnly(null),
    );
  }, [enabled]);

  return inviteOnly;
}
