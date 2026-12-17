package interview.guide.modules.mail.repository;

import interview.guide.modules.mail.model.WeComInboxReceiptEntity;
import java.util.Collection;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WeComInboxReceiptRepository extends JpaRepository<WeComInboxReceiptEntity, Long> {

  @Query("SELECT r.mailHash FROM WeComInboxReceiptEntity r WHERE r.mailHash IN :hashes")
  Set<String> findProcessed(@Param("hashes") Collection<String> hashes);

  @Modifying
  @Query("DELETE FROM WeComInboxReceiptEntity r WHERE r.windowEnd < :begin")
  void discardBefore(@Param("begin") long begin);
}
