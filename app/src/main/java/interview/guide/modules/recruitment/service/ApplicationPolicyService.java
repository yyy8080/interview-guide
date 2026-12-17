package interview.guide.modules.recruitment.service;

import interview.guide.common.config.RecruitmentProperties;
import interview.guide.modules.recruitment.model.ApplicationPolicyDTO;
import interview.guide.modules.recruitment.model.RecruitmentSettingsEntity;
import interview.guide.modules.recruitment.model.UpdateApplicationPolicyRequest;
import interview.guide.modules.recruitment.repository.RecruitmentSettingsRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class ApplicationPolicyService {

  private final RecruitmentSettingsRepository settingsRepository;
  private final RecruitmentProperties properties;

  @Transactional(readOnly = true)
  public ApplicationPolicyDTO getPolicy() {
    boolean inviteOnly = settingsRepository.findById(RecruitmentSettingsEntity.SINGLETON_ID)
        .map(RecruitmentSettingsEntity::getInviteOnly)
        .orElseGet(properties::isInviteOnly);
    return new ApplicationPolicyDTO(inviteOnly);
  }

  @Transactional
  public ApplicationPolicyDTO update(UpdateApplicationPolicyRequest request, Long operatorId) {
    RecruitmentSettingsEntity settings = settingsRepository.findById(RecruitmentSettingsEntity.SINGLETON_ID)
        .orElseGet(RecruitmentSettingsEntity::new);
    settings.setApplicationPolicy(request.inviteOnly(), operatorId);
    settingsRepository.save(settings);
    log.info("更新全局投递策略: inviteOnly={}, operatorId={}", request.inviteOnly(), operatorId);
    return new ApplicationPolicyDTO(request.inviteOnly());
  }
}
