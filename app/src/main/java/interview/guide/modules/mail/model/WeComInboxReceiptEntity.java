package interview.guide.modules.mail.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "wecom_inbox_receipts")
@Getter
@NoArgsConstructor
public class WeComInboxReceiptEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(length = 64, nullable = false, unique = true)
  private String mailHash;

  private long windowEnd;

  public WeComInboxReceiptEntity(String mailHash, long windowEnd) {
    this.mailHash = mailHash;
    this.windowEnd = windowEnd;
  }
}
