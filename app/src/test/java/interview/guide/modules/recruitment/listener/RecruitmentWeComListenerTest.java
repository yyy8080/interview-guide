package interview.guide.modules.recruitment.listener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import interview.guide.common.transaction.TransactionalExecutor;
import interview.guide.modules.mail.model.WeComNoticeEntity;
import interview.guide.modules.mail.model.WeComNoticeKind;
import interview.guide.modules.mail.model.WeComNotificationSettingsEntity;
import interview.guide.modules.mail.repository.WeComNoticeRepository;
import interview.guide.modules.mail.repository.WeComNotificationSettingsRepository;
import interview.guide.modules.recruitment.model.ApplicationStatus;
import interview.guide.modules.recruitment.service.ApplicationStateMachine.RescheduleRequestedEvent;
import interview.guide.modules.recruitment.service.ApplicationStatusChangedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("招聘事件企微通知")
class RecruitmentWeComListenerTest {

  @Mock
  private WeComNotificationSettingsRepository settingsRepository;

  @Mock
  private WeComNoticeRepository outbox;

  private final WeComNotificationSettingsEntity settings = new WeComNotificationSettingsEntity();
  private RecruitmentWeComListener listener;

  @BeforeEach
  void setUp() {
    listener = new RecruitmentWeComListener(new TransactionalExecutor(), settingsRepository, outbox);
    settings.setEnabled(true);
    when(settingsRepository.lockSettings()).thenReturn(settings);
  }

  @ParameterizedTest
  @CsvSource({
      ", SUBMITTED, APPLICATION",
      "SCREEN_REJECTED, SCREENING, RESUBMISSION",
      "SCREEN_REJECTED, INTERVIEW_INVITED, RESUBMISSION",
      "INTERVIEWING, AI_REVIEWING, INTERVIEW_FINISHED",
      "OFFLINE_SCHEDULED, OFFLINE_CONFIRMED, OFFLINE_CONFIRMED"
  })
  @DisplayName("新投递、修改重提、面试完成和线下确认分别写入对应的通知")
  void enqueuesExpectedKind(ApplicationStatus from, ApplicationStatus to, WeComNoticeKind kind) {
    listener.applicationChanged(new ApplicationStatusChangedEvent(13L, from, to));
    assertSingleNotice(kind);
  }

  @Test
  @DisplayName("首次投递后的初筛和进入面试不重复通知")
  void doesNotTreatScreeningAsResubmission() {
    listener.applicationChanged(new ApplicationStatusChangedEvent(13L, null, ApplicationStatus.SUBMITTED));
    listener.applicationChanged(new ApplicationStatusChangedEvent(
        13L, ApplicationStatus.SUBMITTED, ApplicationStatus.SCREENING));
    listener.applicationChanged(new ApplicationStatusChangedEvent(
        13L, ApplicationStatus.SCREENING, ApplicationStatus.INTERVIEW_INVITED));
    assertSingleNotice(WeComNoticeKind.APPLICATION);
  }

  @Test
  @DisplayName("候选人申请改期使用独立事件通知招聘方")
  void notifiesReschedule() {
    listener.rescheduleRequested(new RescheduleRequestedEvent(13L));
    assertSingleNotice(WeComNoticeKind.RESCHEDULE_REQUESTED);
  }

  @Test
  @DisplayName("关闭总开关或对应分类后不创建通知")
  void respectsSubscriptions() {
    settings.setEnabled(false);
    listener.applicationChanged(new ApplicationStatusChangedEvent(13L, null, ApplicationStatus.SUBMITTED));
    settings.setEnabled(true);
    settings.setNotifyInterview(false);
    listener.rescheduleRequested(new RescheduleRequestedEvent(13L));
    settings.setNotifyApplication(false);
    listener.applicationChanged(new ApplicationStatusChangedEvent(
        13L, ApplicationStatus.SCREEN_REJECTED, ApplicationStatus.SCREENING));
    verifyNoInteractions(outbox);
  }

  private void assertSingleNotice(WeComNoticeKind expectedKind) {
    var captor = ArgumentCaptor.forClass(WeComNoticeEntity.class);
    verify(outbox).save(captor.capture());
    assertThat(captor.getValue().getApplicationId()).isEqualTo(13L);
    assertThat(captor.getValue().getKind()).isEqualTo(expectedKind);
  }
}
