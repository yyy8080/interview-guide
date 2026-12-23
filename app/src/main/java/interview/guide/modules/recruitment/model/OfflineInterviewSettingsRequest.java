package interview.guide.modules.recruitment.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record OfflineInterviewSettingsRequest(
    @NotNull Boolean enabled,
    @NotNull @Size(max = 14, message = "每周最多设置 14 个时段")
    List<@NotNull @Valid WeeklySlot> slots,
    @NotNull @Min(10) @Max(480) Integer durationMinutes,
    @NotNull @Min(1) @Max(20) Integer roundNumber,
    @Size(max = 512) String location,
    @Size(max = 255) String interviewer,
    @Size(max = 2000) String notes
) {
  /** ISO 星期：周一为 1，周日为 7。时间按公司时区表示。 */
  public record WeeklySlot(
      @Min(1) @Max(7) int dayOfWeek,
      @NotBlank @Pattern(regexp = "([01][0-9]|2[0-3]):[0-5][0-9]", message = "开始时间格式应为 HH:mm")
      String time
  ) {
  }
}
