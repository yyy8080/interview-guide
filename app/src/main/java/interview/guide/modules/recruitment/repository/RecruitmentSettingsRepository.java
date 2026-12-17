package interview.guide.modules.recruitment.repository;

import interview.guide.modules.recruitment.model.RecruitmentSettingsEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RecruitmentSettingsRepository extends JpaRepository<RecruitmentSettingsEntity, Long> {
}
