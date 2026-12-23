package interview.guide.modules.recruitment.service;

import interview.guide.common.config.RecruitmentProperties;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.recruitment.model.OfflineInterviewSettingsDTO;
import interview.guide.modules.recruitment.model.OfflineInterviewSettingsEntity;
import interview.guide.modules.recruitment.model.OfflineInterviewSettingsRequest;
import interview.guide.modules.recruitment.model.OfflineInterviewSettingsRequest.WeeklySlot;
import interview.guide.modules.recruitment.repository.OfflineInterviewSettingsRepository;
import java.util.HashSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class OfflineInterviewSettingsService {

  private static final TypeReference<List<WeeklySlot>> SLOTS = new TypeReference<>() {};

  private final OfflineInterviewSettingsRepository repository;
  private final ObjectMapper objectMapper;
  private final RecruitmentProperties properties;

  @Transactional(readOnly = true)
  public OfflineInterviewSettingsDTO getSettings() {
    return toDTO(load());
  }

  @Transactional
  public OfflineInterviewSettingsDTO update(OfflineInterviewSettingsRequest request, Long operatorId) {
    if (request.enabled() && request.slots().isEmpty()) {
      throw new BusinessException(ErrorCode.BAD_REQUEST, "请至少设置一个每周面试时段");
    }
    if (request.enabled() && (request.location() == null || request.location().isBlank())) {
      throw new BusinessException(ErrorCode.BAD_REQUEST, "启用预填时请填写线下面试地点");
    }
    if (new HashSet<>(request.slots()).size() != request.slots().size()) {
      throw new BusinessException(ErrorCode.BAD_REQUEST, "每周面试时段不能重复");
    }
    OfflineInterviewSettingsEntity settings = load();
    settings.update(request, objectMapper.writeValueAsString(request.slots()), operatorId);
    repository.save(settings);
    return toDTO(settings);
  }

  private OfflineInterviewSettingsEntity load() {
    return repository.findById(OfflineInterviewSettingsEntity.SINGLETON_ID)
        .orElseGet(OfflineInterviewSettingsEntity::new);
  }

  private OfflineInterviewSettingsDTO toDTO(OfflineInterviewSettingsEntity settings) {
    return new OfflineInterviewSettingsDTO(settings.isEnabled(),
        objectMapper.readValue(settings.getSlotsJson(), SLOTS),
        settings.getDurationMinutes(), settings.getRoundNumber(), settings.getLocation(),
        settings.getInterviewer(), settings.getNotes(), properties.getOfflineInterviewZone().getId());
  }
}
