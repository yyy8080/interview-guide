package interview.guide.modules.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.mail.model.InboxChannel;
import interview.guide.modules.mail.model.MailChannel;
import interview.guide.modules.mail.model.MailSettingsDTO;
import interview.guide.modules.mail.model.WeComNoticeKind;
import interview.guide.modules.mail.model.WeComNotificationSettingsEntity;
import interview.guide.modules.mail.repository.WeComInboxReceiptRepository;
import interview.guide.modules.mail.repository.WeComNoticeRepository;
import interview.guide.modules.mail.repository.WeComNotificationSettingsRepository;
import interview.guide.modules.mail.service.MailSettingsService.ResolvedMailConfig;
import interview.guide.modules.mail.service.MailSettingsService.WeComAccountChangedEvent;
import interview.guide.modules.mail.service.RecruitmentInboxClient.Reply;
import interview.guide.modules.mail.service.WeComMailClient.InboxPage;
import jakarta.mail.internet.MimeUtility;
import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

@DisplayName("企业微信应用邮箱收件")
class WeComInboxServiceTest {
  private static final String REPLY = "From: Alice <ALICE@example.test>\r\nSubject: 回复：面试邀请\r\n";
  private static final ResolvedMailConfig API = config(MailChannel.WECOM_API, "mock-secret");

  private final MailSettingsService mail = mock(MailSettingsService.class);
  private final WeComMailClient client = mock(WeComMailClient.class);
  private final WeComInboxReceiptRepository receipts = mock(WeComInboxReceiptRepository.class);
  private final WeComNotificationSettingsRepository repository = mock(WeComNotificationSettingsRepository.class);
  private final WeComNoticeRepository outbox = mock(WeComNoticeRepository.class);
  private final WeComInboxService service = new WeComInboxService(mail, client, receipts, repository, outbox);
  private final WeComNotificationSettingsEntity settings = new WeComNotificationSettingsEntity();

  @Test
  @DisplayName("复用已保存的发件应用，只查询最近一分钟的列表验证权限，不读取邮件或更新进度")
  void checksListPermissionOnly() {
    var dto = mock(MailSettingsDTO.class);
    when(mail.get()).thenReturn(dto);
    when(dto.channel()).thenReturn(MailChannel.WECOM_API);
    when(dto.wecomCorpId()).thenReturn(API.wecomCorpId());
    when(dto.wecomSecretSet()).thenReturn(false, true);
    assertThat(service.available()).isFalse();
    assertThat(service.available()).isTrue();
    when(mail.resolve()).thenReturn(API);

    service.test();

    ArgumentCaptor<Long> begin = ArgumentCaptor.captor();
    ArgumentCaptor<Long> end = ArgumentCaptor.captor();
    verify(client).listInbox(eq(API), begin.capture(), end.capture(), isNull(), eq(1));
    assertThat(end.getValue() - begin.getValue()).isEqualTo(60);
    verifyNoMoreInteractions(client);
    verifyNoInteractions(receipts, repository, outbox);
  }

  @Test
  @DisplayName("发件通道为 SMTP 或缺少应用凭据时阻止访问企微收件接口")
  void rejectsInvalidConfigBeforeRequest() {
    when(mail.resolve()).thenReturn(config(MailChannel.SMTP, null), config(MailChannel.WECOM_API, ""));
    assertThatThrownBy(service::test).isInstanceOf(BusinessException.class).hasMessageContaining("发件通道");
    assertThatThrownBy(service::test).isInstanceOf(BusinessException.class).hasMessageContaining("Secret");
    verifyNoInteractions(client);
  }

  @Test
  @DisplayName("首次读取仅建立新邮件起点，不补发历史邮件；长时间停机后每轮最多读取一天")
  void limitsWindow() {
    when(mail.resolve()).thenReturn(API);
    var baseline = service.read(settings, 999);
    assertThat(baseline.nextBegin()).isEqualTo(1000L);
    verifyNoInteractions(client);

    settings.resetWeComWindow(baseline.nextBegin());
    when(client.listInbox(API, 1000, 87399, null, 20)).thenReturn(new InboxPage(List.of(), null));
    var page = service.read(settings, 100000);
    assertThat(page.nextBegin()).isEqualTo(87279L);
  }

  @Test
  @DisplayName("识别中文原文与 MIME 编码的主题；自动回复、普通邮件和已失效邮件不触发通知")
  void recognizesOnlyReplies() throws UnsupportedEncodingException {
    when(mail.resolve()).thenReturn(API);
    settings.resetWeComWindow(1000L);
    var ids = List.of("raw", "mime", "auto", "post", "gone");
    when(client.listInbox(API, 1000, 2000, null, 20)).thenReturn(new InboxPage(ids, null));
    when(client.readMailHeaders(API, "raw")).thenReturn(REPLY);
    when(client.readMailHeaders(API, "mime")).thenReturn("From: bob@example.test\r\nSubject: "
        + MimeUtility.encodeText("Re: 复试通知", "UTF-8", "B") + "\r\n");
    when(client.readMailHeaders(API, "auto")).thenReturn(REPLY + "Auto-Submitted: auto-replied\r\n");
    when(client.readMailHeaders(API, "post")).thenReturn("From: bob@example.test\r\nSubject: 复试通知\r\n");
    when(client.readMailHeaders(API, "gone")).thenReturn("");

    var page = service.read(settings, 2001);

    assertThat(page.replies()).containsExactly(new Reply(0, "alice@example.test", "面试邀请"),
        new Reply(0, "bob@example.test", "复试通知"));
    assertThat(page.processed()).hasSameSizeAs(ids);
    verify(receipts, never()).saveAll(any());
  }

  @Test
  @DisplayName("分页固定时间窗，提交时仅持久化邮件 ID 的 SHA-256 摘要和窗口末秒，重叠窗口不重复读取")
  void preservesWindowAndDeduplicatesByDigest() {
    when(mail.resolve()).thenReturn(API);
    settings.resetWeComWindow(1000L);
    String hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    when(receipts.findProcessed(Set.of(hash))).thenReturn(Set.of()).thenReturn(Set.of(hash));
    when(client.listInbox(API, 1000, 2000, null, 20))
        .thenReturn(new InboxPage(List.of("abc", "abc"), "next"));
    when(client.readMailHeaders(API, "abc")).thenReturn(REPLY);
    var first = service.read(settings, 2001);
    assertThat(first.processed()).singleElement().satisfies(receipt -> {
      assertThat(receipt.getMailHash()).isEqualTo(hash);
      assertThat(receipt.getWindowEnd()).isEqualTo(2000L);
    });
    assertThat(settings.getWecomCursor()).isNull();
    service.advance(settings, first);
    verify(receipts).saveAll(first.processed());
    verify(receipts, never()).discardBefore(anyLong());

    when(client.listInbox(API, 1000, 2000, "next", 20)).thenReturn(new InboxPage(List.of(), null));
    service.advance(settings, service.read(settings, 2061));
    assertThat(settings.getWecomBegin()).isEqualTo(1880L);
    assertThat(settings.getWecomEnd()).isNull();
    assertThat(settings.getWecomCursor()).isNull();
    verify(receipts).discardBefore(1880L);

    when(client.listInbox(API, 1880, 2120, null, 20)).thenReturn(new InboxPage(List.of("abc"), null));
    var overlap = service.read(settings, 2121);
    assertThat(overlap.processed()).isEmpty();
    assertThat(overlap.replies()).isEmpty();
    verify(client).readMailHeaders(API, "abc");
  }

  @Test
  @DisplayName("页内读取失败时不写入部分结果，保留原时间窗与游标以便重试")
  void retriesSamePageAfterFailure() {
    when(mail.resolve()).thenReturn(API);
    settings.setWecomBegin(1000L);
    settings.setWecomEnd(2000L);
    settings.setWecomCursor("next");
    when(client.listInbox(API, 1000, 2000, "next", 20))
        .thenReturn(new InboxPage(List.of("first", "second"), null));
    when(client.readMailHeaders(API, "first")).thenReturn(REPLY);
    when(client.readMailHeaders(API, "second"))
        .thenThrow(new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "应用权限不足"));

    assertThatThrownBy(() -> service.read(settings, 2061)).isInstanceOf(BusinessException.class);

    assertThat(settings.getWecomBegin()).isEqualTo(1000L);
    assertThat(settings.getWecomEnd()).isEqualTo(2000L);
    assertThat(settings.getWecomCursor()).isEqualTo("next");
    verify(receipts, never()).saveAll(any());
    verify(receipts, never()).discardBefore(anyLong());
    verifyNoInteractions(outbox);
  }

  @Test
  @DisplayName("切换企微应用使旧批次失效，仅丢弃旧邮件通知并重建去重窗口")
  void changingApplicationInvalidatesOldBatch() {
    when(repository.lockSettings()).thenReturn(settings);
    settings.setInboxChannel(InboxChannel.WECOM_API);
    settings.setEnabled(true);
    settings.setNotifyReply(true);
    settings.setWecomEnd(2000L);
    settings.setWecomCursor("old");
    settings.setInboxError("旧应用错误");
    settings.setLastCheckedAt(LocalDateTime.now());
    long now = Instant.now().getEpochSecond();

    service.onAccountChanged(new WeComAccountChangedEvent());

    assertThat(settings.getRevision()).isEqualTo(1L);
    assertThat(settings.getWecomBegin()).isGreaterThan(now);
    assertThat(settings.getWecomEnd()).isNull();
    assertThat(settings.getWecomCursor()).isNull();
    assertThat(settings.getLastCheckedAt()).isNull();
    assertThat(settings.getInboxError()).isNull();
    verify(outbox).discard(Set.of(WeComNoticeKind.MAIL_REPLY));
    verify(receipts).deleteAllInBatch();
  }

  @Test
  @DisplayName("独立收件箱不受企微应用变更影响")
  void leavesImapProgressAlone() {
    when(repository.lockSettings()).thenReturn(settings);
    settings.setInboxChannel(InboxChannel.IMAP);
    settings.setLastUid(99L);
    service.onAccountChanged(new WeComAccountChangedEvent());
    assertThat(settings.getLastUid()).isEqualTo(99L);
    verifyNoInteractions(receipts, outbox);
  }

  private static ResolvedMailConfig config(MailChannel channel, String secret) {
    return new ResolvedMailConfig(true, channel, null, null, null, null, null, null, null,
        "mock-corp", secret, null, null, null, null);
  }
}
