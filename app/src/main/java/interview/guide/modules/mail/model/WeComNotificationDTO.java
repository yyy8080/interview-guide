package interview.guide.modules.mail.model;

import java.time.LocalDateTime;

public record WeComNotificationDTO(
    boolean enabled,
    boolean webhookSet,
    boolean notifyApplication,
    boolean notifyInterview,
    boolean notifyReply,
    InboxChannel inboxChannel,
    boolean wecomInboxAvailable,
    String imapHost,
    String imapUsername,
    boolean imapPasswordSet,
    LocalDateTime lastCheckedAt,
    String inboxError,
    LocalDateTime lastSentAt,
    String deliveryError
) {
}
