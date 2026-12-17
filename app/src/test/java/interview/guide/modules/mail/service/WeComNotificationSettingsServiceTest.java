package interview.guide.modules.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.common.transaction.TransactionalExecutor;
import interview.guide.modules.llmprovider.service.ApiKeyEncryptionService;
import interview.guide.modules.llmprovider.service.ApiKeyEncryptionService.EncryptedValue;
import interview.guide.modules.mail.model.InboxChannel;
import interview.guide.modules.mail.model.WeComNoticeKind;
import interview.guide.modules.mail.model.WeComNotificationRequest;
import interview.guide.modules.mail.model.WeComNotificationSettingsEntity;
import interview.guide.modules.mail.repository.WeComNoticeRepository;
import interview.guide.modules.mail.repository.WeComNotificationSettingsRepository;
import interview.guide.modules.mail.service.RecruitmentInboxClient.Batch;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("招聘企微通知配置与收件水位")
class WeComNotificationSettingsServiceTest {
  private static final String HOST = "imap.exmail.qq.com";
  private static final String USER = "jobs@example.test";
  private static final String URL = "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=mock-robot";
  private static final Long ADMIN = 123L;

  @Mock WeComNotificationSettingsRepository repository;
  @Mock WeComNoticeRepository outbox;
  @Mock ApiKeyEncryptionService encryption;
  @Mock RecruitmentInboxClient inbox;
  @Mock WeComBotClient bot;
  @Mock EntityManager entityManager;
  @Mock WeComInboxService wecomInbox;

  private final WeComNotificationSettingsEntity settings = new WeComNotificationSettingsEntity();
  private WeComNotificationSettingsService service;

  @BeforeEach
  void setUp() {
    service = new WeComNotificationSettingsService(repository, outbox, encryption, inbox, bot,
        new TransactionalExecutor(), entityManager, wecomInbox);
    when(repository.findById(1L)).thenReturn(Optional.of(settings));
  }

  private WeComNotificationRequest request(boolean enabled, String url, String password) {
    return new WeComNotificationRequest(enabled, url, true, true, true, HOST, USER, password, null);
  }

  private void existingConfig() {
    settings.setEnabled(true);
    settings.setWebhookNonce("wn");
    settings.setWebhookCiphertext("wc");
    settings.setNotifyReply(true);
    settings.setInboxChannel(InboxChannel.IMAP);
    settings.setImapHost(HOST);
    settings.setImapUsername(USER);
    settings.setImapPasswordNonce("pn");
    settings.setImapPasswordCiphertext("pc");
    settings.setUidValidity(1L);
    settings.setLastUid(8L);
  }

  @Test
  @DisplayName("未启用时只加密保存，不主动外连，测试只用已保存的密钥")
  void disabledButTestable() {
    when(repository.lockSettings()).thenReturn(settings);
    when(encryption.encrypt("mock-robot")).thenReturn(new EncryptedValue("wn", "wc"));
    when(encryption.encrypt("mock-password")).thenReturn(new EncryptedValue("pn", "pc"));
    var request = request(false, URL, "mock-password");
    var result = service.update(request, ADMIN);
    assertThat(result.webhookSet()).isTrue();
    assertThat(result.imapPasswordSet()).isTrue();
    assertThat(result.toString() + request).doesNotContain("mock-robot", "mock-password");
    assertThat(settings.getWebhookCiphertext()).isEqualTo("wc");
    assertThat(settings.getImapPasswordCiphertext()).isEqualTo("pc");
    assertThat(settings.getUpdatedBy()).isEqualTo(ADMIN);
    verifyNoInteractions(inbox, bot);
    when(encryption.decrypt("wn", "wc")).thenReturn("mock-robot");
    when(encryption.decrypt("pn", "pc")).thenReturn("mock-password");
    service.testWebhook();
    service.testInbox();
    verify(bot).send("mock-robot", "【招聘通知测试】企业微信群机器人连接成功。");
    verify(inbox).read(HOST, USER, "mock-password", null, null);
  }

  @Test
  @DisplayName("首次开启和换群均以新水位起算，旧群积压任务不得转发")
  void newGroupResetsCursor() {
    existingConfig();
    when(repository.lockSettings()).thenReturn(settings);
    when(encryption.decrypt("wn", "wc")).thenReturn("other-robot");
    when(encryption.encrypt("mock-robot")).thenReturn(new EncryptedValue("wn2", "wc2"));
    when(encryption.decrypt("pn", "pc")).thenReturn("mock-password");
    when(inbox.read(HOST, USER, "mock-password", null, null)).thenReturn(new Batch(2, 19, List.of()));
    service.update(request(true, URL, null), ADMIN);
    assertThat(settings.getUidValidity()).isEqualTo(2);
    assertThat(settings.getLastUid()).isEqualTo(19);
    assertThat(settings.getWebhookCiphertext()).isEqualTo("wc2");
    assertThat(settings.getImapPasswordCiphertext()).isEqualTo("pc");
    verify(outbox).discard(EnumSet.allOf(WeComNoticeKind.class));
  }

  @Test
  @DisplayName("重填相同机器人、仅改收件密码时验证新密码，不跳过未处理邮件")
  void passwordChangePreservesCursor() {
    existingConfig();
    when(repository.lockSettings()).thenReturn(settings);
    when(encryption.decrypt("wn", "wc")).thenReturn("mock-robot");
    when(encryption.encrypt("new-password")).thenReturn(new EncryptedValue("pn2", "pc2"));
    when(inbox.read(HOST, USER, "new-password", null, null)).thenReturn(new Batch(1, 19, List.of()));
    service.update(request(true, URL, "new-password"), ADMIN);
    verify(inbox).read(HOST, USER, "new-password", null, null);
    assertThat(settings.getLastUid()).isEqualTo(8);
    assertThat(settings.getImapPasswordCiphertext()).isEqualTo("pc2");
    verifyNoInteractions(outbox, bot);
  }

  @Test
  @DisplayName("验证收件箱期间其他管理员更新设置时拒绝覆盖")
  void concurrentChangeRejected() {
    existingConfig();
    settings.setEnabled(false);
    when(entityManager.contains(settings)).thenReturn(true);
    var updated = new WeComNotificationSettingsEntity();
    updated.setRevision(1L);
    when(repository.lockSettings()).thenReturn(updated);
    when(encryption.decrypt("pn", "pc")).thenReturn("mock-password");
    when(inbox.read(HOST, USER, "mock-password", null, null)).thenReturn(new Batch(2, 19, List.of()));
    assertThatThrownBy(() -> service.update(request(true, null, null), ADMIN))
        .isInstanceOf(BusinessException.class).hasMessageContaining("已更新");
    verify(entityManager).detach(settings);
    verify(repository, never()).save(any());
    verifyNoInteractions(outbox, bot);
  }

  @Test
  @DisplayName("拒绝未配置机器人、空订阅、非白名单收件服务器和更换账号复用授权码")
  void invalidSettingsFailBeforeConnecting() {
    assertThatThrownBy(() -> service.update(request(true, null, null), ADMIN))
        .isInstanceOf(BusinessException.class).hasMessageContaining("Webhook");
    existingConfig();
    assertThatThrownBy(() -> service.update(
        new WeComNotificationRequest(true, null, false, false, false, null, null, null, null), ADMIN))
        .isInstanceOf(BusinessException.class).hasMessageContaining("至少");
    assertThatThrownBy(() -> service.update(
        new WeComNotificationRequest(true, null, false, false, true, "127.0.0.1", USER, "x", null), ADMIN))
        .isInstanceOf(BusinessException.class).hasMessageContaining("服务器");
    assertThatThrownBy(() -> service.update(
        new WeComNotificationRequest(true, null, true, true, true, HOST, "new@example.test", null, null), ADMIN))
        .isInstanceOf(BusinessException.class).hasMessageContaining("授权码");
    verifyNoInteractions(inbox, bot, outbox);
    verify(repository, never()).lockSettings();
  }

  @Test
  @DisplayName("收件箱无法连接时不启用或清理通知")
  void failedCheckDoesNotEnable() {
    existingConfig();
    settings.setEnabled(false);
    when(inbox.read(HOST, USER, "bad-password", null, null))
        .thenThrow(new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "连接失败"));
    assertThatThrownBy(() -> service.update(request(true, null, "bad-password"), ADMIN))
        .isInstanceOf(BusinessException.class).hasMessageContaining("连接失败");
    assertThat(settings.isEnabled()).isFalse();
    verify(repository, never()).lockSettings();
    verifyNoInteractions(outbox, bot);
  }

  @Test
  @DisplayName("已配置企业微信发件时默认复用，禁用状态保存不外连，测试走应用收件接口")
  void prefersSavedApp() {
    when(wecomInbox.available()).thenReturn(true);
    when(repository.lockSettings()).thenReturn(settings);
    assertThat(service.get().inboxChannel()).isEqualTo(InboxChannel.WECOM_API);
    var saved = service.update(new WeComNotificationRequest(false, null, true, true, true,
        null, null, null, InboxChannel.WECOM_API), ADMIN);
    assertThat(saved.wecomInboxAvailable()).isTrue();
    assertThat(saved.inboxChannel()).isEqualTo(InboxChannel.WECOM_API);
    assertThat(saved.imapPasswordSet()).isFalse();
    assertThat(settings.getWecomBegin()).isNull();
    verify(wecomInbox, never()).test();
    service.testInbox();
    verify(wecomInbox).test();
    verifyNoInteractions(inbox, encryption, bot);
  }

  @Test
  @DisplayName("已有 IMAP 配置不自动切换，切至企微时从启用后检查，保存其他选项不重置翻页位置")
  void switchesWithoutReplayingHistory() {
    existingConfig();
    when(wecomInbox.available()).thenReturn(true);
    when(repository.lockSettings()).thenReturn(settings);
    assertThat(service.get().inboxChannel()).isEqualTo(InboxChannel.IMAP);
    var request = new WeComNotificationRequest(true, null, true, true, true,
        null, null, null, InboxChannel.WECOM_API);
    long start = Instant.now().getEpochSecond();
    service.update(request, ADMIN);
    assertThat(settings.getWecomBegin()).isGreaterThan(start);
    assertThat(settings.getLastUid()).isNull();
    assertThat(settings.getUidValidity()).isNull();
    assertThat(settings.getImapPasswordCiphertext()).isEqualTo("pc");
    verify(outbox).discard(EnumSet.of(WeComNoticeKind.MAIL_REPLY));
    settings.setWecomCursor("next");
    service.update(request, ADMIN);
    assertThat(settings.getWecomCursor()).isEqualTo("next");
    verify(wecomInbox, times(1)).test();
    verifyNoInteractions(inbox, encryption, bot);
  }

  @Test
  @DisplayName("企微发件未配置时明确提示，不尝试使用 IMAP 或提交变更")
  void noImplicitFallback() {
    var request = new WeComNotificationRequest(false, null, true, true, true,
        null, null, null, InboxChannel.WECOM_API);
    assertThatThrownBy(() -> service.update(request, ADMIN))
        .isInstanceOf(BusinessException.class).hasMessageContaining("发件通道");
    verify(repository, never()).lockSettings();
    verifyNoInteractions(inbox, encryption, outbox, bot);
  }
}
