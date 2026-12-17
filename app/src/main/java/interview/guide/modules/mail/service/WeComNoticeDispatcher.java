package interview.guide.modules.mail.service;

import interview.guide.common.config.RecruitmentProperties;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.transaction.TransactionalExecutor;
import interview.guide.modules.job.model.JobPositionEntity;
import interview.guide.modules.job.repository.JobPositionRepository;
import interview.guide.modules.mail.model.MailSettingsEntity;
import interview.guide.modules.mail.model.WeComNoticeEntity;
import interview.guide.modules.mail.model.WeComNoticeKind;
import interview.guide.modules.mail.model.WeComNotificationSettingsEntity;
import interview.guide.modules.mail.repository.MailSettingsRepository;
import interview.guide.modules.mail.repository.WeComNoticeRepository;
import interview.guide.modules.mail.repository.WeComNotificationSettingsRepository;
import interview.guide.modules.recruitment.repository.ApplicationRepository;
import java.net.URI;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 一次只领一条，限制群机器人发送频率。领取和写回使用短事务，HTTP 请求不持有锁。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WeComNoticeDispatcher {

  private static final int MAX_ATTEMPTS = 3;
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm");
  private final TransactionalExecutor transactions;
  private final WeComNoticeRepository outbox;
  private final WeComNotificationSettingsRepository settingsRepository;
  private final WeComNotificationSettingsService settingsService;
  private final ApplicationRepository applications;
  private final JobPositionRepository jobs;
  private final MailSettingsRepository mailSettings;
  private final RecruitmentProperties properties;
  private final AtomicBoolean sending = new AtomicBoolean();

  private record Dispatch(WeComNotificationSettingsEntity settings, WeComNoticeEntity notice) {}

  @Scheduled(fixedRateString = "${app.recruitment.wecom-notification-interval-ms:5000}", initialDelay = 15000)
  public void dispatch() {
    if (!sending.compareAndSet(false, true)) {
      return;
    }
    try {
      Dispatch task = transactions.call(this::claim);
      if (task == null) {
        return;
      }
      try {
        String message = render(task.notice());
        if (message == null) {
          transactions.run(() -> outbox.deleteById(task.notice().getId()));
          return;
        }
        settingsService.send(task.settings(), message);
      } catch (RuntimeException e) {
        String error = e instanceof BusinessException ? e.getMessage() : "发送异常，请检查企微通知配置";
        log.warn("企微通知发送失败: id={}, attempt={}", task.notice().getId(), task.notice().getAttempts());
        transactions.run(() -> finish(task, error));
        return;
      }
      transactions.run(() -> finish(task, null));
    } finally {
      sending.set(false);
    }
  }

  private Dispatch claim() {
    var notice = outbox.findFirstByNextAttemptAtLessThanEqualOrderByNextAttemptAtAscIdAsc(
        LocalDateTime.now()).orElse(null);
    if (notice == null) {
      return null;
    }
    var settings = settingsService.current();
    if (!settings.accepts(notice.getKind())) {
      outbox.delete(notice);
      return null;
    }
    notice.claim();
    return new Dispatch(settings, notice);
  }

  private void finish(Dispatch task, String error) {
    var current = settingsRepository.lockSettings();
    var notice = outbox.findById(task.notice().getId()).orElse(null);
    if (notice == null || notice.getAttempts() != task.notice().getAttempts()) {
      return;
    }
    if (current != null && current.getRevision() == task.settings().getRevision()) {
      current.setDeliveryError(error);
      if (error == null) {
        current.setLastSentAt(LocalDateTime.now());
      }
    }
    if (error == null || notice.getAttempts() >= MAX_ATTEMPTS) {
      outbox.delete(notice);
    } else {
      notice.retryLater();
    }
  }

  private String render(WeComNoticeEntity notice) {
    var text = new StringBuilder("【招聘通知】").append(notice.getKind().getTitle());
    if (notice.getApplicationId() != null) {
      var application = applications.findById(notice.getApplicationId()).orElse(null);
      if (application == null) {
        return null;
      }
      var title = jobs.findById(application.getJobId()).map(JobPositionEntity::getTitle).orElse("已归档岗位");
      text.append("\n候选人：").append(oneLine(application.getCandidateName()))
          .append("\n岗位：").append(oneLine(title))
          .append("\n投递编号：").append(application.getId());
    }
    if (notice.getKind() == WeComNoticeKind.MAIL_REPLY) {
      text.append("\n发件人：").append(oneLine(notice.getMaskedSender()))
          .append("\n请到招聘收件箱查看原邮件。");
    }
    text.append("\n时间：").append(TIME.format(notice.getCreatedAt()));
    if (notice.getApplicationId() != null) {
      String base = mailSettings.findById(MailSettingsEntity.SINGLETON_ID)
          .map(MailSettingsEntity::getPortalBaseUrl).orElse(properties.getPortalBaseUrl());
      if (isSiteUrl(base)) {
        text.append("\n").append(MailSettingsService.normalizeUrl(base))
            .append("/admin/applications/").append(notice.getApplicationId());
      }
    }
    return text.toString();
  }

  private static boolean isSiteUrl(String value) {
    if (value == null || value.length() > 300) {
      return false;
    }
    try {
      URI uri = URI.create(value);
      return ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
          && uri.getHost() != null && uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null;
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static String oneLine(String value) {
    if (value == null) {
      return "";
    }
    String clean = value.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]+", " ").replace('@', '＠');
    return clean.substring(0, Math.min(80, clean.length()));
  }
}
