export interface OfflineInterviewSettings {
  enabled: boolean;
  /** 公司时区，由服务端提供。 */
  readonly timeZone?: string;
  /** 周一至周日对应 1–7，时间为公司当地 HH:mm。 */
  slots: { dayOfWeek: number; time: string }[];
  durationMinutes: number;
  roundNumber: number;
  location: string;
  interviewer: string | null;
  notes: string | null;
}
