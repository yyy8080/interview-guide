package interview.guide.modules.mail.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Entity
@Table(name = "wecom_notification_outbox")
public class WeComNoticeEntity {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Enumerated(EnumType.STRING)
  @Column(length = 32, nullable = false)
  private WeComNoticeKind kind;

  private Long applicationId;
  private String maskedSender;
  private int attempts;
  private LocalDateTime nextAttemptAt;
  private LocalDateTime createdAt;

  public WeComNoticeEntity(WeComNoticeKind kind, Long applicationId, String maskedSender) {
    this.kind = kind;
    this.applicationId = applicationId;
    this.maskedSender = maskedSender;
    this.createdAt = LocalDateTime.now();
    this.nextAttemptAt = createdAt;
  }

  /** 领取后留出超时时间，进程中断可自动恢复。 */
  public void claim() {
    attempts++;
    nextAttemptAt = LocalDateTime.now().plusMinutes(1);
  }

  public void retryLater() {
    nextAttemptAt = LocalDateTime.now().plusSeconds(attempts == 1 ? 30 : 120);
  }
}
