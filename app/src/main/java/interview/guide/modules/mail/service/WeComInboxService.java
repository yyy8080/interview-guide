package interview.guide.modules.mail.service;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.mail.model.InboxChannel;
import interview.guide.modules.mail.model.MailChannel;
import interview.guide.modules.mail.model.WeComInboxReceiptEntity;
import interview.guide.modules.mail.model.WeComNoticeKind;
import interview.guide.modules.mail.model.WeComNotificationSettingsEntity;
import interview.guide.modules.mail.repository.WeComInboxReceiptRepository;
import interview.guide.modules.mail.repository.WeComNoticeRepository;
import interview.guide.modules.mail.repository.WeComNotificationSettingsRepository;
import interview.guide.modules.mail.service.MailSettingsService.ResolvedMailConfig;
import interview.guide.modules.mail.service.MailSettingsService.WeComAccountChangedEvent;
import interview.guide.modules.mail.service.RecruitmentInboxClient.Reply;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** 复用发件应用的配置和 token，仅轮询该应用的收件箱。 */
@Service
@RequiredArgsConstructor
public class WeComInboxService {
  private static final int PAGE_SIZE = 20;
  private static final int OVERLAP_SECONDS = 120;
  private static final int MAX_WINDOW_SECONDS = 86400;

  private final MailSettingsService mailSettings;
  private final WeComMailClient client;
  private final WeComInboxReceiptRepository receipts;
  private final WeComNotificationSettingsRepository settingsRepository;
  private final WeComNoticeRepository outbox;

  record Page(long nextBegin, Long end, String cursor, List<WeComInboxReceiptEntity> processed,
              List<Reply> replies) {}

  boolean available() {
    var config = mailSettings.get();
    return config.channel() == MailChannel.WECOM_API && config.wecomSecretSet()
        && StringUtils.hasText(config.wecomCorpId());
  }

  /** 只查列表验证收件权限，不打开历史邮件，也不推进在线收件进度。 */
  void test() {
    long now = Instant.now().getEpochSecond();
    client.listInbox(resolve(), now - 60, now, null, 1);
  }

  Page read(WeComNotificationSettingsEntity settings, long now) {
    var config = resolve();
    Long begin = settings.getWecomBegin();
    if (begin == null) {
      return new Page(now + 1, null, null, List.of(), List.of());
    }
    // 同一轮翻页的起止时间必须固定。下一窗口重叠两分钟，避免跨秒边界和入箱延迟漏信。
    long end = settings.getWecomEnd() != null ? settings.getWecomEnd()
        : Math.min(now - 1, begin + MAX_WINDOW_SECONDS - 1);
    if (end <= begin) {
      return new Page(begin, null, null, List.of(), List.of());
    }
    var result = client.listInbox(config, begin, end, settings.getWecomCursor(), PAGE_SIZE);
    var ids = new LinkedHashMap<String, String>();
    for (String id : result.mailIds()) {
      ids.put(hash(id), id);
    }
    if (!ids.isEmpty()) {
      ids.keySet().removeAll(receipts.findProcessed(ids.keySet()));
    }
    var processed = new ArrayList<WeComInboxReceiptEntity>();
    var replies = new ArrayList<Reply>();
    for (var entry : ids.entrySet()) {
      var reply = RecruitmentInboxClient.parseWeComHeaders(client.readMailHeaders(config, entry.getValue()));
      if (reply != null) {
        replies.add(reply);
      }
      processed.add(new WeComInboxReceiptEntity(entry.getKey(), end));
    }
    if (result.nextCursor() != null) {
      return new Page(begin, end, result.nextCursor(), processed, replies);
    }
    return new Page(Math.max(begin, end - OVERLAP_SECONDS), null, null, processed, replies);
  }

  /** 由监控服务在同一短事务内更新去重记录、通知发件箱及时间窗。 */
  void advance(WeComNotificationSettingsEntity locked, Page page) {
    if (!page.processed().isEmpty()) {
      receipts.saveAll(page.processed());
    }
    if (page.cursor() == null) {
      receipts.discardBefore(page.nextBegin());
    }
    locked.setWecomBegin(page.nextBegin());
    locked.setWecomEnd(page.end());
    locked.setWecomCursor(page.cursor());
  }

  /** 与发件设置的变更同步提交。使正在读取旧应用的批次失效，避免新应用补发旧邮件。 */
  @EventListener
  public void onAccountChanged(WeComAccountChangedEvent event) {
    var settings = settingsRepository.lockSettings();
    if (settings == null) {
      return;
    }
    settings.setRevision(settings.getRevision() + 1);
    if (settings.getInboxChannel() == InboxChannel.WECOM_API) {
      outbox.discard(Set.of(WeComNoticeKind.MAIL_REPLY));
      receipts.deleteAllInBatch();
      settings.resetWeComWindow(settings.accepts(WeComNoticeKind.MAIL_REPLY)
          ? Instant.now().getEpochSecond() + 1 : null);
      settings.setInboxError(null);
      settings.setLastCheckedAt(null);
    }
  }

  private ResolvedMailConfig resolve() {
    var config = mailSettings.resolve();
    if (config.channel() != MailChannel.WECOM_API) {
      throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "请先在发件通道保存企业微信邮件 API 配置");
    }
    WeComMailClient.validateCredentials(config);
    return config;
  }

  private static String hash(String id) {
    try {
      byte[] bytes = MessageDigest.getInstance("SHA-256").digest(id.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(bytes);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }
}
