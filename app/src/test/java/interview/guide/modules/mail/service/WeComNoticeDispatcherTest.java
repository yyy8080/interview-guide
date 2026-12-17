package interview.guide.modules.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import interview.guide.common.config.RecruitmentProperties;
import interview.guide.common.transaction.TransactionalExecutor;
import interview.guide.modules.job.model.JobPositionEntity;
import interview.guide.modules.job.repository.JobPositionRepository;
import interview.guide.modules.mail.model.WeComNoticeEntity;
import interview.guide.modules.mail.model.WeComNoticeKind;
import interview.guide.modules.mail.model.WeComNotificationSettingsEntity;
import interview.guide.modules.mail.repository.MailSettingsRepository;
import interview.guide.modules.mail.repository.WeComNoticeRepository;
import interview.guide.modules.mail.repository.WeComNotificationSettingsRepository;
import interview.guide.modules.recruitment.model.ApplicationEntity;
import interview.guide.modules.recruitment.repository.ApplicationRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

@DisplayName("企业微信招聘通知投递")
class WeComNoticeDispatcherTest {

  private final WeComNoticeRepository outbox = mock(WeComNoticeRepository.class);
  private final WeComNotificationSettingsRepository repository = mock(WeComNotificationSettingsRepository.class);
  private final WeComNotificationSettingsService settings = mock(WeComNotificationSettingsService.class);
  private final ApplicationRepository applications = mock(ApplicationRepository.class);
  private final JobPositionRepository jobs = mock(JobPositionRepository.class);
  private final MailSettingsRepository mailSettings = mock(MailSettingsRepository.class);
  private final RecruitmentProperties properties = new RecruitmentProperties();
  private final WeComNotificationSettingsEntity config = new WeComNotificationSettingsEntity();
  private final WeComNoticeDispatcher dispatcher = new WeComNoticeDispatcher(new TransactionalExecutor(),
      outbox, repository, settings, applications, jobs, mailSettings, properties);

  @BeforeEach
  void setup() {
    config.setEnabled(true);
    config.setNotifyReply(true);
    when(settings.current()).thenReturn(config);
    when(repository.lockSettings()).thenReturn(config);
  }

  @Test
  @DisplayName("新简历通知包含安全的候选人、岗位和后台链接，发送成功清除错误并移除任务")
  void sendsApplicationAndAcknowledges() {
    var notice = due(new WeComNoticeEntity(WeComNoticeKind.APPLICATION, 10L, null));
    var application = new ApplicationEntity();
    application.setId(10L);
    application.setJobId(20L);
    application.setCandidateName("张三\n@all");
    var job = new JobPositionEntity();
    job.setTitle("开发\r\n岗位");
    when(applications.findById(10L)).thenReturn(Optional.of(application));
    when(jobs.findById(20L)).thenReturn(Optional.of(job));
    properties.setPortalBaseUrl("https://example.org/");
    config.setDeliveryError("旧错误");

    dispatcher.dispatch();

    ArgumentCaptor<String> body = ArgumentCaptor.captor();
    verify(settings).send(same(config), body.capture());
    assertThat(body.getValue()).contains("收到新简历", "张三 ＠all", "开发 岗位",
        "https://example.org/admin/applications/10").doesNotContain("@all");
    assertThat(config.getLastSentAt()).isNotNull();
    assertThat(config.getDeliveryError()).isNull();
    verify(outbox).delete(notice);
  }

  @Test
  @DisplayName("缺乏唯一投递关联的回信不查询个人信息，也不覆盖已切换机器人的状态")
  void sendsOnlyMaskedSenderWithoutOverwritingNewConfig() {
    var notice = due(new WeComNoticeEntity(WeComNoticeKind.MAIL_REPLY, null, "a***@example.org"));
    var replacement = new WeComNotificationSettingsEntity();
    replacement.setRevision(1);
    when(repository.lockSettings()).thenReturn(replacement);

    dispatcher.dispatch();

    ArgumentCaptor<String> body = ArgumentCaptor.captor();
    verify(settings).send(same(config), body.capture());
    assertThat(body.getValue()).contains("邮件回复", "a***＠example.org")
        .doesNotContain("投递编号", "/admin/");
    assertThat(replacement.getLastSentAt()).isNull();
    verifyNoInteractions(applications, jobs, mailSettings);
    verify(outbox).delete(notice);
  }

  @Test
  @DisplayName("发送异常只保存脱敏错误，先后推迟 30 秒和 120 秒，第三次失败终止重试")
  void retriesOnlyTwice() {
    var notice = due(new WeComNoticeEntity(WeComNoticeKind.MAIL_REPLY, null, "a***@example.org"));
    doThrow(new IllegalStateException("private detail")).when(settings).send(any(), anyString());
    for (int delay : new int[]{30, 120}) {
      LocalDateTime before = LocalDateTime.now();
      dispatcher.dispatch();
      assertThat(notice.getNextAttemptAt()).isBetween(before.plusSeconds(delay), LocalDateTime.now().plusSeconds(delay));
      verify(outbox, never()).delete(notice);
    }
    dispatcher.dispatch();

    assertThat(notice.getAttempts()).isEqualTo(3);
    assertThat(config.getDeliveryError()).isNotBlank().doesNotContain("private detail");
    assertThat(config.getLastSentAt()).isNull();
    verify(settings, times(3)).send(any(), anyString());
    verify(outbox).delete(notice);
  }

  @Test
  @DisplayName("投递已被删除时丢弃任务，不发送已失效的候选人通知")
  void dropsDeletedApplication() {
    var notice = due(new WeComNoticeEntity(WeComNoticeKind.APPLICATION, 10L, null));
    when(applications.findById(10L)).thenReturn(Optional.empty());
    dispatcher.dispatch();
    verify(outbox).deleteById(notice.getId());
    verify(settings, never()).send(any(), anyString());
    verifyNoInteractions(jobs, mailSettings);
  }

  @Test
  @DisplayName("待发通知对应的开关关闭后直接丢弃，不读取投递信息")
  void dropsUnsubscribedNotice() {
    config.setNotifyApplication(false);
    var notice = due(new WeComNoticeEntity(WeComNoticeKind.APPLICATION, 10L, null));
    dispatcher.dispatch();
    verify(outbox).delete(notice);
    verify(settings, never()).send(any(), anyString());
    verifyNoInteractions(applications, jobs, mailSettings);
  }

  private WeComNoticeEntity due(WeComNoticeEntity notice) {
    ReflectionTestUtils.setField(notice, "id", 1L);
    when(outbox.findFirstByNextAttemptAtLessThanEqualOrderByNextAttemptAtAscIdAsc(any()))
        .thenReturn(Optional.of(notice));
    when(outbox.findById(1L)).thenReturn(Optional.of(notice));
    return notice;
  }
}
