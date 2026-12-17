package interview.guide.modules.mail.service;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.common.transaction.TransactionalExecutor;
import interview.guide.modules.llmprovider.service.ApiKeyEncryptionService;
import interview.guide.modules.mail.model.WeComNoticeKind;
import interview.guide.modules.mail.model.WeComNotificationDTO;
import interview.guide.modules.mail.model.WeComNotificationRequest;
import interview.guide.modules.mail.model.WeComNotificationSettingsEntity;
import interview.guide.modules.mail.repository.WeComNoticeRepository;
import interview.guide.modules.mail.repository.WeComNotificationSettingsRepository;
import interview.guide.modules.mail.service.RecruitmentInboxClient.Batch;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Slf4j
@Service
@RequiredArgsConstructor
public class WeComNotificationSettingsService {

  private final WeComNotificationSettingsRepository repository;
  private final WeComNoticeRepository outbox;
  private final ApiKeyEncryptionService encryption;
  private final RecruitmentInboxClient inbox;
  private final WeComBotClient bot;
  private final TransactionalExecutor transactions;
  private final EntityManager entityManager;

  public WeComNotificationDTO get() {
    return toDTO(current());
  }

  WeComNotificationSettingsEntity current() {
    return repository.findById(WeComNotificationSettingsEntity.SINGLETON_ID)
        .orElseGet(WeComNotificationSettingsEntity::new);
  }

  public WeComNotificationDTO update(WeComNotificationRequest request, Long operatorId) {
    WeComNotificationSettingsEntity before = current();
    // Web 请求可能复用同一个持久化上下文。锁定时必须重新读库，不能覆盖验证期间推进的 UID 或其他管理员的变更。
    if (entityManager.contains(before)) {
      entityManager.detach(before);
    }
    String newKey = StringUtils.hasText(request.webhookUrl())
        ? WeComBotClient.extractKey(request.webhookUrl().trim()) : null;
    boolean changedBot = newKey != null && isNewBot(before, newKey);
    if (request.enabled() && newKey == null && before.getWebhookCiphertext() == null) {
      throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "请先填写企微机器人 Webhook 地址");
    }
    if (request.enabled() && !(request.notifyApplication() || request.notifyInterview() || request.notifyReply())) {
      throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "请至少选择一种通知");
    }

    String host = normalize(request.imapHost());
    String username = normalize(request.imapUsername());
    boolean changedInbox = request.notifyReply() && (!Objects.equals(host, before.getImapHost())
        || !Objects.equals(username, before.getImapUsername()));
    boolean newPassword = request.notifyReply() && StringUtils.hasText(request.imapPassword());
    boolean monitor = request.enabled() && request.notifyReply();
    boolean initialize = monitor && (changedBot || changedInbox || !before.accepts(WeComNoticeKind.MAIL_REPLY)
        || before.getUidValidity() == null || before.getLastUid() == null);
    Batch baseline = null;
    if (request.notifyReply()) {
      if (!RecruitmentInboxClient.supportsHost(host) || username == null) {
        throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "请填写支持的收件服务器和邮箱账号");
      }
      if (!newPassword && (changedInbox || before.getImapPasswordCiphertext() == null)) {
        throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "首次配置或变更收件箱时需填写授权码");
      }
      // 在事务外验证新凭据。启用、换群或切换邮箱才重建水位，改密不得跳过未处理邮件。
      if (initialize || (monitor && newPassword)) {
        baseline = inbox.read(host, username, newPassword ? request.imapPassword() : password(before), null, null);
      }
    }
    Batch checked = baseline;
    return transactions.call(() -> {
      WeComNotificationSettingsEntity settings = repository.lockSettings();
      if (settings == null) {
        settings = new WeComNotificationSettingsEntity();
      }
      if (settings.getRevision() != before.getRevision()) {
        throw new BusinessException(ErrorCode.BAD_REQUEST, "通知设置已更新，请刷新页面后重试");
      }
      settings.setEnabled(request.enabled());
      settings.setNotifyApplication(request.notifyApplication());
      settings.setNotifyInterview(request.notifyInterview());
      settings.setNotifyReply(request.notifyReply());
      if (changedBot) {
        var encrypted = encryption.encrypt(newKey);
        settings.setWebhookCiphertext(encrypted.ciphertext());
        settings.setWebhookNonce(encrypted.nonce());
        settings.setDeliveryError(null);
        settings.setLastSentAt(null);
      }
      if (request.notifyReply()) {
        settings.setImapHost(host);
        settings.setImapUsername(username);
        if (newPassword) {
          var encrypted = encryption.encrypt(request.imapPassword());
          settings.setImapPasswordCiphertext(encrypted.ciphertext());
          settings.setImapPasswordNonce(encrypted.nonce());
        }
      }
      if (!monitor || initialize) {
        settings.setUidValidity(initialize ? checked.uidValidity() : null);
        settings.setLastUid(initialize ? checked.lastUid() : null);
        settings.setLastCheckedAt(initialize ? LocalDateTime.now() : null);
        settings.setInboxError(null);
      }
      // 不把积压消息发给新群；退订后也不补发。
      var discard = EnumSet.noneOf(WeComNoticeKind.class);
      for (var kind : WeComNoticeKind.values()) {
        if (changedBot || !settings.accepts(kind) || (changedInbox && kind == WeComNoticeKind.MAIL_REPLY)) {
          discard.add(kind);
        }
      }
      if (!discard.isEmpty()) {
        outbox.discard(discard);
      }
      settings.setRevision(settings.getRevision() + 1);
      settings.setUpdatedAt(LocalDateTime.now());
      settings.setUpdatedBy(operatorId);
      repository.save(settings);
      log.info("企微招聘通知配置更新: enabled={}, operatorId={}", settings.isEnabled(), operatorId);
      return toDTO(settings);
    });
  }

  public void testWebhook() {
    send(current(), "【招聘通知测试】企业微信群机器人连接成功。");
  }

  private boolean isNewBot(WeComNotificationSettingsEntity before, String key) {
    if (before.getWebhookCiphertext() == null) {
      return true;
    }
    try {
      return !key.equals(encryption.decrypt(before.getWebhookNonce(), before.getWebhookCiphertext()));
    } catch (BusinessException e) {
      log.warn("原企微机器人密钥无法解密，本次将按更换机器人处理");
      return true;
    }
  }

  public void testInbox() {
    var settings = current();
    inbox.read(settings.getImapHost(), settings.getImapUsername(), password(settings), null, null);
  }

  void send(WeComNotificationSettingsEntity settings, String message) {
    if (settings.getWebhookCiphertext() == null) {
      throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "请先保存企微机器人地址");
    }
    bot.send(encryption.decrypt(settings.getWebhookNonce(), settings.getWebhookCiphertext()), message);
  }

  Batch checkReplies(WeComNotificationSettingsEntity settings) {
    return inbox.read(settings.getImapHost(), settings.getImapUsername(), password(settings),
        settings.getUidValidity(), settings.getLastUid());
  }

  private String password(WeComNotificationSettingsEntity settings) {
    if (settings.getImapPasswordCiphertext() == null) {
      throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "请先配置收件箱");
    }
    return encryption.decrypt(settings.getImapPasswordNonce(), settings.getImapPasswordCiphertext());
  }

  private static String normalize(String value) {
    return StringUtils.hasText(value) ? value.trim().toLowerCase(Locale.ROOT) : null;
  }

  private static WeComNotificationDTO toDTO(WeComNotificationSettingsEntity settings) {
    return new WeComNotificationDTO(
        settings.isEnabled(), settings.getWebhookCiphertext() != null,
        settings.isNotifyApplication(), settings.isNotifyInterview(), settings.isNotifyReply(),
        settings.getImapHost(), settings.getImapUsername(), settings.getImapPasswordCiphertext() != null,
        settings.getLastCheckedAt(), settings.getInboxError(), settings.getLastSentAt(), settings.getDeliveryError());
  }
}
