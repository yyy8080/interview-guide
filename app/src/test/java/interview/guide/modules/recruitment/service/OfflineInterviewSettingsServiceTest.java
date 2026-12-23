package interview.guide.modules.recruitment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import interview.guide.common.config.RecruitmentProperties;
import interview.guide.common.exception.BusinessException;
import interview.guide.modules.recruitment.model.OfflineInterviewSettingsEntity;
import interview.guide.modules.recruitment.model.OfflineInterviewSettingsRequest;
import interview.guide.modules.recruitment.model.OfflineInterviewSettingsRequest.WeeklySlot;
import interview.guide.modules.recruitment.repository.OfflineInterviewSettingsRepository;
import jakarta.validation.Validation;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("公司线下面试默认设置")
class OfflineInterviewSettingsServiceTest {

  private static final WeeklySlot MONDAY = new WeeklySlot(1, "09:00");

  @Mock
  private OfflineInterviewSettingsRepository repository;
  private OfflineInterviewSettingsService service;

  @BeforeEach
  void setUp() {
    service = new OfflineInterviewSettingsService(repository, new ObjectMapper(), new RecruitmentProperties());
  }

  @Test
  @DisplayName("未配置时保留原手填默认值，首次保存后复用同一行，停用不丢失设置")
  void defaultsAndRoundTrip() {
    var defaults = service.getSettings();
    assertThat(defaults.enabled()).isFalse();
    assertThat(defaults.slots()).isEmpty();
    assertThat(defaults.durationMinutes()).isEqualTo(60);
    assertThat(defaults.roundNumber()).isOne();
    var slots = List.of(MONDAY, new WeeklySlot(1, "14:00"), new WeeklySlot(7, "17:00"));
    var saved = service.update(request(true, slots, " 前台 "), 9L);
    var captor = ArgumentCaptor.forClass(OfflineInterviewSettingsEntity.class);
    verify(repository).save(captor.capture());
    var settings = captor.getValue();
    assertThat(settings.getId()).isEqualTo(1L);
    assertThat(settings.getUpdatedBy()).isEqualTo(9L);
    when(repository.findById(1L)).thenReturn(Optional.of(settings));
    assertThat(service.getSettings()).isEqualTo(saved);
    assertThat(saved.enabled()).isTrue();
    assertThat(saved.slots()).isEqualTo(slots);
    assertThat(saved.location()).isEqualTo("前台");
    assertThat(saved.interviewer()).isEqualTo("李工");
    assertThat(saved.notes()).isEqualTo("请提前到达");
    service.update(request(false, slots, "前台"), 10L);
    assertThat(service.getSettings().enabled()).isFalse();
    assertThat(service.getSettings().slots()).isEqualTo(slots);
    assertThat(settings.getUpdatedBy()).isEqualTo(10L);
  }

  @Test
  @DisplayName("启用时缺时段、缺地点或重复设置相同时段均拒绝保存")
  void invalidTemplates() {
    for (var invalid : List.of(request(true, List.of(), "前台"), request(true, List.of(MONDAY), "  "),
        request(true, List.of(MONDAY, MONDAY), "前台"))) {
      assertThatThrownBy(() -> service.update(invalid, 1L)).isInstanceOf(BusinessException.class);
    }
    verifyNoInteractions(repository);
  }

  @Test
  @DisplayName("校验嵌套时段的星期、24 小时时分格式、数量及邀约字段范围")
  void validateSlotsAndFields() {
    try (var factory = Validation.buildDefaultValidatorFactory()) {
      var validator = factory.getValidator();
      assertThat(validator.validate(request(false, List.of(), ""))).isEmpty();
      for (var slot : List.of(new WeeklySlot(0, "00:00"), new WeeklySlot(8, "00:00"),
          new WeeklySlot(1, "9:00"), new WeeklySlot(1, "24:00"), new WeeklySlot(1, "12:60"))) {
        assertThat(validator.validate(request(true, List.of(slot), "前台"))).isNotEmpty();
      }
      assertThat(validator.validate(request(true, Collections.nCopies(15, MONDAY), "前台"))).isNotEmpty();
      var invalid = new OfflineInterviewSettingsRequest(true, List.of(MONDAY), 481, 0,
          "a".repeat(513), "b".repeat(256), "c".repeat(2001));
      assertThat(validator.validate(invalid)).hasSize(5);
    }
  }

  private static OfflineInterviewSettingsRequest request(boolean enabled, List<WeeklySlot> slots,
                                                          String location) {
    return new OfflineInterviewSettingsRequest(enabled, slots, 45, 2, location, " 李工 ", "请提前到达 ");
  }
}
