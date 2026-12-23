package interview.guide.modules.recruitment.model;

import interview.guide.modules.recruitment.model.OfflineInterviewSettingsRequest.WeeklySlot;
import java.util.List;

public record OfflineInterviewSettingsDTO(
    boolean enabled,
    List<WeeklySlot> slots,
    int durationMinutes,
    int roundNumber,
    String location,
    String interviewer,
    String notes,
    String timeZone
) {
}
