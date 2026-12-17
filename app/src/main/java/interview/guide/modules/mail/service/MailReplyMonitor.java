package interview.guide.modules.mail.service;

import interview.guide.common.transaction.TransactionalExecutor;
import interview.guide.modules.mail.model.WeComNoticeEntity;
import interview.guide.modules.mail.model.WeComNoticeKind;
import interview.guide.modules.mail.model.WeComNotificationSettingsEntity;
import interview.guide.modules.mail.repository.EmailLogRepository;
import interview.guide.modules.mail.repository.WeComNoticeRepository;
import interview.guide.modules.mail.repository.WeComNotificationSettingsRepository;
import interview.guide.modules.mail.service.RecruitmentInboxClient.Batch;
import interview.guide.modules.mail.service.RecruitmentInboxClient.Reply;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 使用 UID 水位而非已读标记。读取邮件头在事务外，水位和通知任务在同一事务内提交。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MailReplyMonitor {

  private final WeComNotificationSettingsService settingsService;
  private final WeComNotificationSettingsRepository settingsRepository;
  private final EmailLogRepository emailLogs;
  private final WeComNoticeRepository outbox;
  private final TransactionalExecutor transactions;
  private final AtomicBoolean checking = new AtomicBoolean();

  @Scheduled(fixedRateString = "${app.recruitment.inbox-poll-interval-ms:60000}", initialDelay = 30000)
  public void poll() {
    if (!checking.compareAndSet(false, true)) {
      return;
    }
    try {
      var settings = settingsService.current();
      if (!settings.accepts(WeComNoticeKind.MAIL_REPLY)) {
        return;
      }
      Batch batch;
      try {
        batch = settingsService.checkReplies(settings);
      } catch (RuntimeException e) {
        log.warn("招聘收件箱连接或读取失败，请检查已保存的 IMAPS 配置");
        transactions.run(() -> apply(settings, null));
        return;
      }
      transactions.run(() -> apply(settings, batch));
    } finally {
      checking.set(false);
    }
  }

  private void apply(WeComNotificationSettingsEntity snapshot, Batch batch) {
    var locked = settingsRepository.lockSettings();
    if (locked == null || locked.getRevision() != snapshot.getRevision()
        || !Objects.equals(locked.getUidValidity(), snapshot.getUidValidity())
        || !Objects.equals(locked.getLastUid(), snapshot.getLastUid())) {
      return; // 已切换配置，或另一实例已推进水位
    }
    locked.setLastCheckedAt(LocalDateTime.now());
    if (batch == null) {
      locked.setInboxError("无法检查回复，请检查 IMAP 服务和授权码后测试收件箱。");
      return;
    }
    locked.setInboxError(null);
    if (!batch.replies().isEmpty()) {
      enqueueMatches(batch.replies());
    }
    locked.setUidValidity(batch.uidValidity());
    locked.setLastUid(batch.lastUid());
  }

  private record ThreadKey(String address, String subject) {}

  private void enqueueMatches(List<Reply> replies) {
    var addresses = replies.stream().map(Reply::sender).collect(Collectors.toSet());
    var subjects = replies.stream().map(Reply::subject).collect(Collectors.toSet());
    var matches = new HashMap<ThreadKey, Set<Long>>();
    for (var target : emailLogs.findReplyTargets(addresses, subjects)) {
      var key = new ThreadKey(target.getRecipient(), target.getSubject());
      matches.computeIfAbsent(key, ignored -> new HashSet<>()).add(target.getApplicationId());
    }
    var notices = new ArrayList<WeComNoticeEntity>();
    for (var reply : replies) {
      Set<Long> ids = matches.get(new ThreadKey(reply.sender(), reply.subject()));
      if (ids != null) {
        // 邀请发出时可能尚未投递；多条同主题记录也不能随意关联到其中一次投递。
        Long applicationId = ids.size() == 1 ? ids.iterator().next() : null;
        notices.add(new WeComNoticeEntity(WeComNoticeKind.MAIL_REPLY, applicationId,
            MailDeliveryService.maskEmail(reply.sender())));
      }
    }
    if (!notices.isEmpty()) {
      outbox.saveAll(notices);
    }
  }
}
