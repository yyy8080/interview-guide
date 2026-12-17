import { useEffect, useState } from 'react';
import { candidateAuthApi } from '../../api/candidate';

/** 公开页面只在服务端明确开放时展示开放投递提示；已登录的岗位详情使用个人投递资格。 */
export function usePublicInviteOnly(enabled = true) {
  const [inviteOnly, setInviteOnly] = useState(true);

  useEffect(() => {
    if (!enabled) return;
    let cancelled = false;
    candidateAuthApi.getApplicationPolicy()
      .then(policy => {
        if (!cancelled) setInviteOnly(policy.inviteOnly !== false);
      })
      .catch(() => {
        if (!cancelled) setInviteOnly(true);
      });
    return () => {
      cancelled = true;
    };
  }, [enabled]);

  return inviteOnly;
}
