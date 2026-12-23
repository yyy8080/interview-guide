package interview.guide.modules.recruitment.repository;

import interview.guide.modules.recruitment.model.OfflineInterviewSettingsEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OfflineInterviewSettingsRepository
    extends JpaRepository<OfflineInterviewSettingsEntity, Long> {
}
