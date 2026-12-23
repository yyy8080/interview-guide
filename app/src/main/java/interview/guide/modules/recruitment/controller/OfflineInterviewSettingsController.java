package interview.guide.modules.recruitment.controller;

import interview.guide.common.result.Result;
import interview.guide.common.security.CurrentAdmin;
import interview.guide.modules.recruitment.model.OfflineInterviewSettingsDTO;
import interview.guide.modules.recruitment.model.OfflineInterviewSettingsRequest;
import interview.guide.modules.recruitment.service.OfflineInterviewSettingsService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/settings/offline-interview")
@RequiredArgsConstructor
public class OfflineInterviewSettingsController {

  private final OfflineInterviewSettingsService settingsService;

  @GetMapping
  public Result<OfflineInterviewSettingsDTO> getSettings() {
    return Result.success(settingsService.getSettings());
  }

  @PutMapping
  public Result<OfflineInterviewSettingsDTO> update(
      @Valid @RequestBody OfflineInterviewSettingsRequest request) {
    return Result.success(settingsService.update(request, CurrentAdmin.id()));
  }
}
