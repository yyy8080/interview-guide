package interview.guide.modules.mail;

import interview.guide.common.annotation.RateLimit;
import interview.guide.common.result.Result;
import interview.guide.common.security.CurrentAdmin;
import interview.guide.modules.mail.model.WeComNotificationDTO;
import interview.guide.modules.mail.model.WeComNotificationRequest;
import interview.guide.modules.mail.service.WeComNotificationSettingsService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/mail/wecom/notifications")
@RequiredArgsConstructor
public class WeComNotificationController {

  private final WeComNotificationSettingsService settings;

  @GetMapping
  public Result<WeComNotificationDTO> get() {
    return Result.success(settings.get());
  }

  @PutMapping
  public Result<WeComNotificationDTO> update(@Valid @RequestBody WeComNotificationRequest request) {
    return Result.success(settings.update(request, CurrentAdmin.id()));
  }

  @PostMapping("/test")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5, interval = 1, timeUnit = RateLimit.TimeUnit.MINUTES)
  public Result<Void> test() {
    settings.testWebhook();
    return Result.success(null);
  }

  @PostMapping("/test-inbox")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5, interval = 1, timeUnit = RateLimit.TimeUnit.MINUTES)
  public Result<Void> testInbox() {
    settings.testInbox();
    return Result.success(null);
  }
}
