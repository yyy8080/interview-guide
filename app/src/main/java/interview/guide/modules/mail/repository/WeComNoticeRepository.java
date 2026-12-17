package interview.guide.modules.mail.repository;

import interview.guide.modules.mail.model.WeComNoticeEntity;
import interview.guide.modules.mail.model.WeComNoticeKind;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WeComNoticeRepository extends JpaRepository<WeComNoticeEntity, Long> {

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<WeComNoticeEntity> findFirstByNextAttemptAtLessThanEqualOrderByNextAttemptAtAscIdAsc(
      LocalDateTime now);

  @Modifying
  @Query("DELETE FROM WeComNoticeEntity n WHERE n.kind IN :kinds")
  void discard(@Param("kinds") Collection<WeComNoticeKind> kinds);
}
