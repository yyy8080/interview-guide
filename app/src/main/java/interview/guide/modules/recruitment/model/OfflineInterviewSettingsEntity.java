package interview.guide.modules.recruitment.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Entity
@Table(name = "offline_interview_settings")
public class OfflineInterviewSettingsEntity {

  public static final Long SINGLETON_ID = 1L;

  @Id
  private Long id = SINGLETON_ID;

  @Column(nullable = false)
  private boolean enabled;

  @Column(name = "slots_json", nullable = false, columnDefinition = "TEXT")
  private String slotsJson = "[]";

  @Column(name = "duration_minutes", nullable = false)
  private int durationMinutes = 60;

  @Column(name = "round_number", nullable = false)
  private int roundNumber = 1;

  @Column(nullable = false, length = 512)
  private String location = "";

  @Column(length = 255)
  private String interviewer;

  @Column(length = 2000)
  private String notes;

  @Column(name = "updated_by")
  private Long updatedBy;

  @Column(name = "updated_at", nullable = false)
  private LocalDateTime updatedAt;

  public void update(OfflineInterviewSettingsRequest request, String slotsJson, Long operatorId) {
    this.enabled = request.enabled();
    this.slotsJson = slotsJson;
    this.durationMinutes = request.durationMinutes();
    this.roundNumber = request.roundNumber();
    this.location = request.location() == null ? "" : request.location().strip();
    this.interviewer = stripToNull(request.interviewer());
    this.notes = stripToNull(request.notes());
    this.updatedBy = operatorId;
    this.updatedAt = LocalDateTime.now();
  }

  private static String stripToNull(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }
}
