package interview.guide.modules.recruitment.listener;

import interview.guide.common.transaction.TransactionalExecutor;
import interview.guide.modules.mail.model.WeComNoticeEntity;
import interview.guide.modules.mail.model.WeComNoticeKind;
import interview.guide.modules.mail.repository.WeComNoticeRepository;
import interview.guide.modules.mail.repository.WeComNotificationSettingsRepository;
import interview.guide.modules.recruitment.model.ApplicationStatus;
import interview.guide.modules.recruitment.service.ApplicationStateMachine.RescheduleRequestedEvent;
import interview.guide.modules.recruitment.service.ApplicationStatusChangedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** 与候选人邮件通知相互独立，只有业务提交成功才为招聘团队排队通知。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RecruitmentWeComListener {

  private final TransactionalExecutor transactions;
  private final WeComNotificationSettingsRepository settingsRepository;
  private final WeComNoticeRepository outbox;

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  public void applicationChanged(ApplicationStatusChangedEvent event) {
    WeComNoticeKind kind = switch (event.to()) {
      case SUBMITTED -> WeComNoticeKind.APPLICATION;
      case SCREENING, INTERVIEW_INVITED -> event.from() == ApplicationStatus.SCREEN_REJECTED
          ? WeComNoticeKind.RESUBMISSION : null;
      case AI_REVIEWING -> WeComNoticeKind.INTERVIEW_FINISHED;
      case OFFLINE_CONFIRMED -> WeComNoticeKind.OFFLINE_CONFIRMED;
      default -> null;
    };
    if (kind != null) {
      enqueue(event.applicationId(), kind);
    }
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  public void rescheduleRequested(RescheduleRequestedEvent event) {
    enqueue(event.applicationId(), WeComNoticeKind.RESCHEDULE_REQUESTED);
  }

  private void enqueue(Long applicationId, WeComNoticeKind kind) {
    try {
      transactions.runRequiresNew(() -> {
        var settings = settingsRepository.lockSettings();
        if (settings != null && settings.accepts(kind)) {
          outbox.save(new WeComNoticeEntity(kind, applicationId, null));
        }
      });
    } catch (RuntimeException e) {
      log.error("企微通知入队失败: applicationId={}, kind={}", applicationId, kind, e);
    }
  }
}
