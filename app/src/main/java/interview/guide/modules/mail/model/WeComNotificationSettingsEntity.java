package interview.guide.modules.mail.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "wecom_notification_settings")
public class WeComNotificationSettingsEntity {

  public static final Long SINGLETON_ID = 1L;

  @Id
  private Long id = SINGLETON_ID;

  private boolean enabled;
  private boolean notifyApplication = true;
  private boolean notifyInterview = true;
  private boolean notifyReply;
  private String webhookNonce;
  @Column(columnDefinition = "TEXT")
  private String webhookCiphertext;
  private String imapHost;
  private String imapUsername;
  private String imapPasswordNonce;
  @Column(columnDefinition = "TEXT")
  private String imapPasswordCiphertext;
  private Long uidValidity;
  private Long lastUid;
  @Enumerated(EnumType.STRING)
  @Column(length = 16)
  private InboxChannel inboxChannel;
  private Long wecomBegin;
  private Long wecomEnd;
  @Column(columnDefinition = "TEXT")
  private String wecomCursor;
  private LocalDateTime lastCheckedAt;
  private String inboxError;
  private LocalDateTime lastSentAt;
  private String deliveryError;

  /** 仅管理员保存配置时递增，异步收发不得覆盖已更换的设置。 */
  private long revision;
  private Long updatedBy;
  private LocalDateTime updatedAt;

  public void resetWeComWindow(Long begin) {
    wecomBegin = begin;
    wecomEnd = null;
    wecomCursor = null;
  }

  public boolean accepts(WeComNoticeKind kind) {
    return enabled && switch (kind) {
      case APPLICATION, RESUBMISSION -> notifyApplication;
      case INTERVIEW_FINISHED, OFFLINE_CONFIRMED, RESCHEDULE_REQUESTED -> notifyInterview;
      case MAIL_REPLY -> notifyReply;
    };
  }
}
