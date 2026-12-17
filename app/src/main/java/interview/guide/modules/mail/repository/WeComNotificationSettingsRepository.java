package interview.guide.modules.mail.repository;

import interview.guide.modules.mail.model.WeComNotificationSettingsEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface WeComNotificationSettingsRepository
    extends JpaRepository<WeComNotificationSettingsEntity, Long> {

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT s FROM WeComNotificationSettingsEntity s WHERE s.id = 1")
  WeComNotificationSettingsEntity lockSettings();
}
