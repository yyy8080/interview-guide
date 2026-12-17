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
@Table(name = "recruitment_settings")
public class RecruitmentSettingsEntity {

  public static final Long SINGLETON_ID = 1L;

  @Id
  private Long id = SINGLETON_ID;

  @Column(name = "invite_only")
  private Boolean inviteOnly;

  @Column(name = "updated_by")
  private Long updatedBy;

  @Column(name = "updated_at")
  private LocalDateTime updatedAt;

  public void setApplicationPolicy(boolean inviteOnly, Long operatorId) {
    this.inviteOnly = inviteOnly;
    this.updatedBy = operatorId;
    this.updatedAt = LocalDateTime.now();
  }
}
