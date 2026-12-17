package interview.guide.modules.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import interview.guide.common.transaction.TransactionalExecutor;
import interview.guide.modules.mail.model.InboxChannel;
import interview.guide.modules.mail.model.WeComNoticeEntity;
import interview.guide.modules.mail.model.WeComNoticeKind;
import interview.guide.modules.mail.model.WeComNotificationSettingsEntity;
import interview.guide.modules.mail.repository.EmailLogRepository;
import interview.guide.modules.mail.repository.EmailLogRepository.ReplyTarget;
import interview.guide.modules.mail.repository.WeComNoticeRepository;
import interview.guide.modules.mail.repository.WeComNotificationSettingsRepository;
import interview.guide.modules.mail.service.RecruitmentInboxClient.Batch;
import interview.guide.modules.mail.service.RecruitmentInboxClient.Reply;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

@DisplayName("招聘回信监控")
class MailReplyMonitorTest {

  private final WeComNotificationSettingsService settings = mock(WeComNotificationSettingsService.class);
  private final WeComNotificationSettingsRepository repository = mock(WeComNotificationSettingsRepository.class);
  private final EmailLogRepository logs = mock(EmailLogRepository.class);
  private final WeComNoticeRepository outbox = mock(WeComNoticeRepository.class);
  private final WeComInboxService wecom = mock(WeComInboxService.class);
  private final MailReplyMonitor monitor = new MailReplyMonitor(
      settings, repository, logs, outbox, new TransactionalExecutor(), wecom);
  private final WeComNotificationSettingsEntity snapshot = enabledSettings();
  private final WeComNotificationSettingsEntity locked = enabledSettings();

  @BeforeEach
  void setup() {
    when(settings.current()).thenReturn(snapshot);
    when(repository.lockSettings()).thenReturn(locked);
  }

  @Test
  @DisplayName("按邮箱与原主题成对匹配，排除交叉组合；多投递或未投递的邀请只通知脱敏发件人")
  void matchesExactThreadsInOneBatch() {
    String alice = "alice@example.com";
    String bob = "bob@example.org";
    var targets = List.of(target(alice, "面试", 10L), target(bob, "复试", 20L),
        target(bob, "复试", 21L), target(alice, "邀请", null));
    when(logs.findReplyTargets(Set.of(alice, bob), Set.of("面试", "复试", "邀请"))).thenReturn(targets);
    when(settings.checkReplies(snapshot)).thenReturn(new Batch(5, 24, List.of(
        new Reply(21, alice, "面试"), new Reply(22, bob, "面试"),
        new Reply(23, bob, "复试"), new Reply(24, alice, "邀请"))));

    monitor.poll();

    ArgumentCaptor<List<WeComNoticeEntity>> notices = ArgumentCaptor.captor();
    verify(outbox).saveAll(notices.capture());
    assertThat(notices.getValue())
        .extracting(WeComNoticeEntity::getKind, WeComNoticeEntity::getApplicationId, WeComNoticeEntity::getMaskedSender)
        .containsExactly(tuple(WeComNoticeKind.MAIL_REPLY, 10L, "a***@example.com"),
            tuple(WeComNoticeKind.MAIL_REPLY, null, "b***@example.org"),
            tuple(WeComNoticeKind.MAIL_REPLY, null, "a***@example.com"));
    assertThat(locked.getLastUid()).isEqualTo(24L);
    assertThat(locked.getLastCheckedAt()).isNotNull();
  }

  @Test
  @DisplayName("配置被更换或其他实例已推进游标时，忽略过期批次")
  void ignoresStaleResults() {
    when(settings.checkReplies(snapshot)).thenReturn(new Batch(5, 22,
        List.of(new Reply(21, "alice@example.com", "面试"))));
    locked.setRevision(1);
    monitor.poll();
    assertThat(locked.getLastUid()).isEqualTo(20L);
    locked.setRevision(0);
    locked.setLastUid(21L);
    monitor.poll();
    assertThat(locked.getLastUid()).isEqualTo(21L);
    assertThat(locked.getLastCheckedAt()).isNull();
    verifyNoInteractions(logs, outbox);
  }

  @Test
  @DisplayName("收件失败保留游标且不泄露异常；下次成功可重设基线并清除错误")
  void retriesWithoutLosingCursor() {
    when(settings.checkReplies(snapshot)).thenThrow(new IllegalStateException("private detail"))
        .thenReturn(new Batch(6, 9, List.of()));
    monitor.poll();
    assertThat(locked.getInboxError()).isNotBlank().doesNotContain("private detail");
    assertThat(locked.getLastUid()).isEqualTo(20L);
    snapshot.setLastCheckedAt(locked.getLastCheckedAt());
    monitor.poll();
    assertThat(locked.getInboxError()).isNull();
    assertThat(locked.getUidValidity()).isEqualTo(6L);
    assertThat(locked.getLastUid()).isEqualTo(9L);
    verifyNoInteractions(logs, outbox);
  }

  @Test
  @DisplayName("企微新回信沿用发件记录配对与脱敏逻辑，成功后才提交时间窗")
  void matchesAppInboxWithoutImap() {
    snapshot.setInboxChannel(InboxChannel.WECOM_API);
    locked.setInboxChannel(InboxChannel.WECOM_API);
    var page = new WeComInboxService.Page(120, null, null, List.of(),
        List.of(new Reply(0, "demo@example.test", "初试")));
    when(wecom.read(eq(snapshot), anyLong())).thenReturn(page);
    var sent = target("demo@example.test", "初试", 20L);
    when(logs.findReplyTargets(Set.of("demo@example.test"), Set.of("初试")))
        .thenReturn(List.of(sent));
    monitor.poll();
    verify(settings, never()).checkReplies(any());
    verify(wecom).advance(locked, page);
    ArgumentCaptor<List<WeComNoticeEntity>> notices = ArgumentCaptor.captor();
    verify(outbox).saveAll(notices.capture());
    assertThat(notices.getValue()).extracting(WeComNoticeEntity::getApplicationId, WeComNoticeEntity::getMaskedSender)
        .containsExactly(tuple(20L, "d***@example.test"));
  }

  @Test
  @DisplayName("企微翻页位置已变化时丢弃旧批次，失败只记录脱敏的企微提示")
  void ignoresStaleAppPage() {
    snapshot.setInboxChannel(InboxChannel.WECOM_API);
    locked.setInboxChannel(InboxChannel.WECOM_API);
    locked.setWecomCursor("other");
    when(wecom.read(eq(snapshot), anyLong()))
        .thenReturn(new WeComInboxService.Page(20, null, null, List.of(), List.of()))
        .thenThrow(new IllegalStateException("private"));
    monitor.poll();
    assertThat(locked.getLastCheckedAt()).isNull();
    snapshot.setWecomCursor("other");
    monitor.poll();
    assertThat(locked.getInboxError()).contains("企业微信邮件 API").doesNotContain("private", "IMAP");
    verify(wecom, never()).advance(any(), any());
    verifyNoInteractions(outbox, logs);
  }

  @Test
  @DisplayName("关闭回信通知时不访问收件箱或写入任务")
  void skipsDisabledInbox() {
    snapshot.setNotifyReply(false);
    monitor.poll();
    verify(settings, never()).checkReplies(any());
    verifyNoInteractions(repository, logs, outbox);
  }

  private static WeComNotificationSettingsEntity enabledSettings() {
    var value = new WeComNotificationSettingsEntity();
    value.setEnabled(true);
    value.setNotifyReply(true);
    value.setUidValidity(5L);
    value.setLastUid(20L);
    return value;
  }

  private static ReplyTarget target(String recipient, String subject, Long applicationId) {
    var target = mock(ReplyTarget.class);
    when(target.getRecipient()).thenReturn(recipient);
    when(target.getSubject()).thenReturn(subject);
    when(target.getApplicationId()).thenReturn(applicationId);
    return target;
  }
}
