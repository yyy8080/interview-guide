import request from './request';
import type { OfflineInterviewSettings } from '../types/offlineInterviewSettings';

const path = '/api/admin/settings/offline-interview';

export const offlineInterviewSettingsApi = {
  get(): Promise<OfflineInterviewSettings> {
    return request.get(path);
  },

  update({ timeZone: _timeZone, ...payload }: OfflineInterviewSettings): Promise<OfflineInterviewSettings> {
    return request.put(path, payload);
  },
};
