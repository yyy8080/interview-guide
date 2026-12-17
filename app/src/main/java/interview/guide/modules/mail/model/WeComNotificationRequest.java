package interview.guide.modules.mail.model;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record WeComNotificationRequest(
    @NotNull Boolean enabled,
    @Size(max = 512) String webhookUrl,
    @NotNull Boolean notifyApplication,
    @NotNull Boolean notifyInterview,
    @NotNull Boolean notifyReply,
    @Size(max = 128) String imapHost,
    @Email @Size(max = 255) String imapUsername,
    @Size(max = 1024) String imapPassword,
    InboxChannel inboxChannel
) {
  @Override
  public String toString() {
    return "WeComNotificationRequest[enabled=" + enabled + "]";
  }
}
