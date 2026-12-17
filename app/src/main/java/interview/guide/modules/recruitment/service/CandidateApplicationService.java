package interview.guide.modules.recruitment.service;

import interview.guide.common.config.RecruitmentProperties;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.common.transaction.TransactionalExecutor;
import interview.guide.modules.interviewschedule.model.InterviewScheduleEntity;
import interview.guide.modules.interviewschedule.repository.InterviewScheduleRepository;
import interview.guide.modules.job.model.InterviewMode;
import interview.guide.modules.job.model.JobPositionEntity;
import interview.guide.modules.job.repository.JobPositionRepository;
import interview.guide.modules.recruitment.model.ApplicationEntity;
import interview.guide.modules.recruitment.model.ApplicationStatus;
import interview.guide.modules.recruitment.model.CandidateApplicationDTO;
import interview.guide.modules.recruitment.model.CandidateEntity;
import interview.guide.modules.recruitment.model.CandidateLevels;
import interview.guide.modules.recruitment.model.CandidateOfflineDTO;
import interview.guide.modules.recruitment.model.CandidateScreeningFeedbackDTO;
import interview.guide.modules.recruitment.model.CandidateTracks;
import interview.guide.modules.recruitment.model.OperatorType;
import interview.guide.modules.recruitment.model.RecruitmentInvitationEntity;
import interview.guide.modules.recruitment.repository.ApplicationRepository;
import interview.guide.modules.recruitment.repository.CandidateRepository;
import interview.guide.modules.resume.model.ResumeEntity;
import interview.guide.modules.resume.repository.ResumeRepository;
import interview.guide.modules.resume.service.ResumeUploadService;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

/**
 * 候选人侧投递：投递简历、初筛未通过修改重提、查看进度、确认 / 申请改期线下面试
 */
@Slf4j
@Service
public class CandidateApplicationService {

  public static final String CONFIRM_PENDING = "PENDING";
  public static final String CONFIRM_CONFIRMED = "CONFIRMED";
  public static final String CONFIRM_RESCHEDULE = "RESCHEDULE_REQUESTED";

  private final ApplicationRepository applicationRepository;
  private final CandidateRepository candidateRepository;
  private final JobPositionRepository jobPositionRepository;
  private final InterviewScheduleRepository scheduleRepository;
  private final ResumeUploadService resumeUploadService;
  private final ResumeRepository resumeRepository;
  private final ApplicationStateMachine stateMachine;
  private final ApplicationWorkflowService workflowService;
  private final TransactionalExecutor transactionalExecutor;
  private final ObjectMapper objectMapper;
  private final RecruitmentProperties properties;
  private final RecruitmentInvitationService invitationService;
  private final CandidateAssessmentFeedbackService assessmentFeedbackService;

  @org.springframework.beans.factory.annotation.Autowired
  public CandidateApplicationService(ApplicationRepository applicationRepository,
                                     CandidateRepository candidateRepository,
                                     JobPositionRepository jobPositionRepository,
                                     InterviewScheduleRepository scheduleRepository,
                                     ResumeUploadService resumeUploadService,
                                     ResumeRepository resumeRepository,
                                     ApplicationStateMachine stateMachine,
                                     ApplicationWorkflowService workflowService,
                                     TransactionalExecutor transactionalExecutor,
                                     ObjectMapper objectMapper,
                                     RecruitmentProperties properties,
                                     RecruitmentInvitationService invitationService,
                                     CandidateAssessmentFeedbackService assessmentFeedbackService) {
    this.applicationRepository = applicationRepository;
    this.candidateRepository = candidateRepository;
    this.jobPositionRepository = jobPositionRepository;
    this.scheduleRepository = scheduleRepository;
    this.resumeUploadService = resumeUploadService;
    this.resumeRepository = resumeRepository;
    this.stateMachine = stateMachine;
    this.workflowService = workflowService;
    this.transactionalExecutor = transactionalExecutor;
    this.objectMapper = objectMapper;
    this.properties = properties;
    this.invitationService = invitationService;
    this.assessmentFeedbackService = assessmentFeedbackService;
  }

  CandidateApplicationService(ApplicationRepository applicationRepository,
                              CandidateRepository candidateRepository,
                              JobPositionRepository jobPositionRepository,
                              InterviewScheduleRepository scheduleRepository,
                              ResumeUploadService resumeUploadService,
                              ResumeRepository resumeRepository,
                              ApplicationStateMachine stateMachine,
                              ApplicationWorkflowService workflowService,
                              TransactionalExecutor transactionalExecutor,
                              ObjectMapper objectMapper,
                              RecruitmentProperties properties,
                              RecruitmentInvitationService invitationService) {
    this(applicationRepository, candidateRepository, jobPositionRepository, scheduleRepository,
        resumeUploadService, resumeRepository, stateMachine, workflowService, transactionalExecutor,
        objectMapper, properties, invitationService, null);
  }

  /**
   * 投递岗位：校验 → 上传解析简历（事务外）→ 事务内创建投递单并进入初筛 / 面试邀请
   */
  public CandidateApplicationDTO apply(Long jobId, Long candidateId, String name, String phone, boolean consent,
                                       MultipartFile file) {
    return apply(jobId, candidateId, name, phone, consent, file, null, null);
  }

  public CandidateApplicationDTO apply(Long jobId, Long candidateId, String name, String phone, boolean consent,
                                       MultipartFile file, String candidateLevel) {
    return apply(jobId, candidateId, name, phone, consent, file, candidateLevel, null);
  }

  /**
   * 投递岗位：校验受邀邮箱与输入 → 上传解析简历（事务外）→ 事务内创建投递单并进入初筛 / 面试邀请
   */
  public CandidateApplicationDTO apply(Long jobId, Long candidateId, String name, String phone, boolean consent,
                                       MultipartFile file, String candidateLevel, String candidateTrack) {
    if (!consent) {
      throw new BusinessException(ErrorCode.CONSENT_REQUIRED);
    }
    String normalizedLevel = CandidateLevels.normalizeOrNull(candidateLevel);
    String normalizedTrack = CandidateTracks.normalizeOrNull(candidateTrack);
    String candidateName = trimToNull(name);
    if (candidateName == null || candidateName.length() > 64) {
      throw new BusinessException(ErrorCode.BAD_REQUEST, "请填写姓名（不超过 64 字）");
    }
    String candidatePhone = trimToNull(phone);
    if (candidatePhone != null && !candidatePhone.matches("^[0-9+\\-() ]{5,32}$")) {
      throw new BusinessException(ErrorCode.BAD_REQUEST, "手机号格式不正确");
    }
    JobPositionEntity job = jobPositionRepository.findById(jobId)
        .orElseThrow(() -> new BusinessException(ErrorCode.JOB_NOT_FOUND));
    if (!job.isAcceptingApplications(LocalDateTime.now())) {
      throw new BusinessException(ErrorCode.JOB_NOT_ACCEPTING);
    }
    candidateRepository.findById(candidateId)
        .orElseThrow(() -> new BusinessException(ErrorCode.CANDIDATE_UNAUTHORIZED));
    Optional<RecruitmentInvitationEntity> invitationOpt =
        invitationService.assertCanApplyAndGet(jobId, candidateId, true);
    boolean skipScreening = invitationOpt != null
        && invitationOpt.map(RecruitmentInvitationEntity::isSkipScreening).orElse(false);
    if (applicationRepository.existsByJobIdAndCandidateId(jobId, candidateId)) {
      throw new BusinessException(ErrorCode.APPLICATION_DUPLICATE);
    }

    String resolvedLevel = CandidateLevels.resolve(normalizedLevel, job.getDifficulty());
    ResumeEntity resume = resumeUploadService.uploadForApplication(file);

    ApplicationEntity saved;
    try {
      saved = transactionalExecutor.call(() -> createApplication(job, candidateId, candidateName, candidatePhone,
          resolvedLevel, normalizedTrack, resume.getId(), skipScreening));
    } catch (DataIntegrityViolationException e) {
      discardResume(resume);
      throw new BusinessException(ErrorCode.APPLICATION_DUPLICATE);
    } catch (RuntimeException e) {
      discardResume(resume);
      throw e;
    }
    log.info("候选人投递成功: applicationId={}, jobId={}, candidateId={}, level={}, track={}, status={}",
        saved.getId(), jobId, candidateId, resolvedLevel, normalizedTrack, saved.getStatus());
    return toDTO(saved, job, null);
  }

  /** 投递失败时清理已上传的简历（文件 + 记录） */
  private void discardResume(ResumeEntity resume) {
    resumeUploadService.deleteStoredQuietly(resume.getStorageKey());
    try {
      resumeRepository.deleteById(resume.getId());
    } catch (Exception e) {
      log.warn("清理投递失败的简历记录失败: resumeId={}", resume.getId());
    }
  }

  private ApplicationEntity createApplication(JobPositionEntity job, Long candidateId, String name, String phone,
                                              String candidateLevel, String candidateTrack, Long resumeId,
                                              boolean skipScreening) {
    LocalDateTime now = LocalDateTime.now();
    ApplicationEntity application = new ApplicationEntity();
    application.setJobId(job.getId());
    application.setCandidateId(candidateId);
    application.setResumeId(resumeId);
    application.setCandidateName(name);
    application.setCandidatePhone(phone);
    application.setCandidateLevel(candidateLevel);
    application.setCandidateTrack(candidateTrack);
    application.setStatus(ApplicationStatus.SUBMITTED);
    application.setConsentAt(now);
    application.setSubmittedAt(now);
    ApplicationEntity saved = applicationRepository.saveAndFlush(application);
    String trackLabel = CandidateTracks.label(candidateTrack);
    String initRemark = "候选人投递简历（自选定位：" + CandidateLevels.label(candidateLevel)
        + (trackLabel != null ? "，方向：" + trackLabel : "") + "）";
    stateMachine.initialize(saved, initRemark);

    // 同步候选人资料与定向邀请关联
    candidateRepository.findById(candidateId).ifPresent(candidate -> updateProfile(candidate, name, phone));
    invitationService.linkApplication(job.getId(), candidateId, saved.getId(), name);

    if (job.isScreeningEnabled() && !skipScreening) {
      saved.setTaskUpdatedAt(now);
      stateMachine.transit(saved, ApplicationStatus.SCREENING, OperatorType.SYSTEM, null, "进入 AI 简历初筛");
    } else {
      String remark = skipScreening ? "定向受邀免初筛，直接进入在线面试" : "岗位未开启初筛，直接进入在线面试";
      workflowService.invite(saved, OperatorType.SYSTEM, null, remark);
    }
    return saved;
  }

  private void updateProfile(CandidateEntity candidate, String name, String phone) {
    candidate.setName(name);
    if (phone != null) {
      candidate.setPhone(phone);
    }
    candidateRepository.save(candidate);
  }

  @Transactional(readOnly = true)
  public List<CandidateApplicationDTO> listMine(Long candidateId) {
    List<ApplicationEntity> applications = applicationRepository.findByCandidateIdOrderBySubmittedAtDesc(candidateId);
    if (applications.isEmpty()) {
      return List.of();
    }
    Map<Long, JobPositionEntity> jobs = jobPositionRepository.findAllById(
            applications.stream().map(ApplicationEntity::getJobId).distinct().toList())
        .stream().collect(Collectors.toMap(JobPositionEntity::getId, Function.identity()));
    return applications.stream()
        .map(app -> toDTO(app, jobs.get(app.getJobId()), offlineOf(app)))
        .toList();
  }

  @Transactional(readOnly = true)
  public CandidateApplicationDTO getMine(Long candidateId, Long applicationId) {
    ApplicationEntity application = requireOwned(candidateId, applicationId);
    JobPositionEntity job = jobPositionRepository.findById(application.getJobId()).orElse(null);
    return toDTO(application, job, offlineOf(application));
  }

  /**
   * 简历初筛未通过后修改并重新提交简历（默认限 1 次）：
   * 校验当前处于 SCREEN_REJECTED 且未超过修改次数 → 事务外上传解析新简历 → 行锁事务内替换简历并重新流转至 SCREENING
   */
  public CandidateApplicationDTO resubmitResume(Long candidateId, Long applicationId, MultipartFile file,
                                                String candidateLevel) {
    return resubmitResume(candidateId, applicationId, file, candidateLevel, null);
  }

  /**
   * 简历初筛未通过后修改并重新提交简历（默认限 1 次）：
   * 校验当前处于 SCREEN_REJECTED 且未超过修改次数 → 事务外上传解析新简历 → 行锁事务内替换简历并重新流转至 SCREENING
   */
  public CandidateApplicationDTO resubmitResume(Long candidateId, Long applicationId, MultipartFile file,
                                                String candidateLevel, String candidateTrack) {
    String normalizedLevel = CandidateLevels.normalizeOrNull(candidateLevel);
    String normalizedTrack = CandidateTracks.normalizeOrNull(candidateTrack);
    ApplicationEntity current = requireOwned(candidateId, applicationId);
    if (current.getStatus() != ApplicationStatus.SCREEN_REJECTED) {
      throw new BusinessException(ErrorCode.APPLICATION_STATUS_INVALID, "仅简历初筛未通过的投递支持修改重提简历");
    }
    int maxRevisions = Math.max(0, properties.getMaxResumeRevisions());
    if (current.getResumeRevisionCount() >= maxRevisions) {
      throw new BusinessException(ErrorCode.APPLICATION_STATUS_INVALID,
          "每份投递最多允许修改重传 " + maxRevisions + " 次简历，您的修改机会已用完");
    }
    JobPositionEntity job = jobPositionRepository.findById(current.getJobId())
        .orElseThrow(() -> new BusinessException(ErrorCode.JOB_NOT_FOUND));
    if (!job.isAcceptingApplications(LocalDateTime.now())) {
      throw new BusinessException(ErrorCode.JOB_NOT_ACCEPTING, "该岗位已停止接收投递，无法重新提交简历");
    }
    Optional<RecruitmentInvitationEntity> invitationOpt =
        invitationService.assertCanApplyAndGet(job.getId(), candidateId, false);
    boolean skipScreening = invitationOpt != null
        && invitationOpt.map(RecruitmentInvitationEntity::isSkipScreening).orElse(false);

    ResumeEntity newResume = resumeUploadService.uploadForApplication(file);
    ApplicationEntity updated;
    try {
      updated = transactionalExecutor.call(() -> doResubmit(candidateId, applicationId, job, newResume.getId(),
          normalizedLevel, normalizedTrack, maxRevisions, skipScreening));
    } catch (RuntimeException e) {
      discardResume(newResume);
      throw e;
    }
    log.info("候选人修改并重新提交简历: applicationId={}, candidateId={}, revisionCount={}, track={}, status={}",
        updated.getId(), candidateId, updated.getResumeRevisionCount(), updated.getCandidateTrack(), updated.getStatus());
    return toDTO(updated, job, null);
  }

  private ApplicationEntity doResubmit(Long candidateId, Long applicationId, JobPositionEntity job,
                                       Long newResumeId, String normalizedLevel, String normalizedTrack,
                                       int maxRevisions, boolean skipScreening) {
    ApplicationEntity locked = applicationRepository.findByIdForUpdate(applicationId)
        .filter(app -> app.getCandidateId().equals(candidateId))
        .orElseThrow(() -> new BusinessException(ErrorCode.APPLICATION_NOT_FOUND));
    if (locked.getStatus() != ApplicationStatus.SCREEN_REJECTED) {
      throw new BusinessException(ErrorCode.APPLICATION_STATUS_INVALID, "当前投递状态不支持修改重提简历");
    }
    if (locked.getResumeRevisionCount() >= maxRevisions) {
      throw new BusinessException(ErrorCode.APPLICATION_STATUS_INVALID,
          "每份投递最多允许修改重传 " + maxRevisions + " 次简历，您的修改机会已用完");
    }
    String resolvedLevel = CandidateLevels.resolve(
        normalizedLevel != null ? normalizedLevel : locked.getCandidateLevel(),
        job.getDifficulty());
    String effectiveTrack = normalizedTrack != null
        ? normalizedTrack : CandidateTracks.safeNormalize(locked.getCandidateTrack());
    int nextCount = locked.getResumeRevisionCount() + 1;
    locked.setResumeId(newResumeId);
    locked.setCandidateLevel(resolvedLevel);
    locked.setCandidateTrack(effectiveTrack);
    locked.setResumeRevisionCount(nextCount);
    locked.setScreeningScore(null);
    locked.setScreeningResultJson(null);
    locked.setDecidedAt(null);
    locked.finishTask();

    if (job.isScreeningEnabled() && !skipScreening) {
      locked.setTaskUpdatedAt(LocalDateTime.now());
      String trackLabel = CandidateTracks.label(effectiveTrack);
      stateMachine.transit(locked, ApplicationStatus.SCREENING, OperatorType.CANDIDATE, candidateId,
          "候选人修改并重新提交简历（第 " + nextCount + "/" + maxRevisions
              + " 次修改，定位：" + CandidateLevels.label(resolvedLevel)
              + (trackLabel != null ? "，方向：" + trackLabel : "") + "），重新进入 AI 简历初筛");
    } else {
      workflowService.invite(locked, OperatorType.CANDIDATE, candidateId,
          "候选人重新提交简历（第 " + nextCount + " 次修改），直接进入在线面试");
    }
    return locked;
  }

  /** 候选人确认参加线下面试 */
  @Transactional(rollbackFor = Exception.class)
  public CandidateApplicationDTO confirmOffline(Long candidateId, Long applicationId) {
    ApplicationEntity application = applicationRepository.findByIdForUpdate(applicationId)
        .filter(app -> app.getCandidateId().equals(candidateId))
        .orElseThrow(() -> new BusinessException(ErrorCode.APPLICATION_NOT_FOUND));
    if (application.getStatus() != ApplicationStatus.OFFLINE_SCHEDULED) {
      throw new BusinessException(ErrorCode.APPLICATION_STATUS_INVALID, "当前没有待确认的线下面试");
    }
    InterviewScheduleEntity schedule = scheduleRepository.findByApplicationId(applicationId)
        .orElseThrow(() -> new BusinessException(ErrorCode.APPLICATION_STATUS_INVALID, "线下面试安排不存在"));
    schedule.setCandidateConfirmStatus(CONFIRM_CONFIRMED);
    schedule.setConfirmedAt(LocalDateTime.now());
    scheduleRepository.save(schedule);
    stateMachine.transit(application, ApplicationStatus.OFFLINE_CONFIRMED, OperatorType.CANDIDATE, candidateId,
        "候选人确认参加线下面试");
    JobPositionEntity job = jobPositionRepository.findById(application.getJobId()).orElse(null);
    return toDTO(application, job, toOffline(schedule));
  }

  /** 候选人申请改期：记录原因，等待 HR 重新安排（状态保持不变） */
  @Transactional(rollbackFor = Exception.class)
  public CandidateApplicationDTO requestReschedule(Long candidateId, Long applicationId, String note) {
    ApplicationEntity application = applicationRepository.findByIdForUpdate(applicationId)
        .filter(app -> app.getCandidateId().equals(candidateId))
        .orElseThrow(() -> new BusinessException(ErrorCode.APPLICATION_NOT_FOUND));
    if (application.getStatus() != ApplicationStatus.OFFLINE_SCHEDULED
        && application.getStatus() != ApplicationStatus.OFFLINE_CONFIRMED) {
      throw new BusinessException(ErrorCode.APPLICATION_STATUS_INVALID, "当前没有可改期的线下面试");
    }
    InterviewScheduleEntity schedule = scheduleRepository.findByApplicationId(applicationId)
        .orElseThrow(() -> new BusinessException(ErrorCode.APPLICATION_STATUS_INVALID, "线下面试安排不存在"));
    // 在投递单行锁内判断；HR 重新排期重置确认状态后，候选人可以再次发起改期。
    boolean newRequest = !CONFIRM_RESCHEDULE.equals(schedule.getCandidateConfirmStatus());
    String reason = note.trim();
    schedule.setCandidateConfirmStatus(CONFIRM_RESCHEDULE);
    schedule.setCandidateNote(reason);
    schedule.setConfirmedAt(null);
    scheduleRepository.save(schedule);
    stateMachine.recordReschedule(application, candidateId, reason, newRequest);
    log.info("候选人申请线下面试改期: applicationId={}", applicationId);
    JobPositionEntity job = jobPositionRepository.findById(application.getJobId()).orElse(null);
    return toDTO(application, job, toOffline(schedule));
  }

  ApplicationEntity requireOwned(Long candidateId, Long applicationId) {
    return applicationRepository.findByIdAndCandidateId(applicationId, candidateId)
        .orElseThrow(() -> new BusinessException(ErrorCode.APPLICATION_NOT_FOUND));
  }

  private CandidateOfflineDTO offlineOf(ApplicationEntity application) {
    if (application.getStatus() != ApplicationStatus.OFFLINE_SCHEDULED
        && application.getStatus() != ApplicationStatus.OFFLINE_CONFIRMED) {
      return null;
    }
    return scheduleRepository.findByApplicationId(application.getId()).map(this::toOffline).orElse(null);
  }

  private CandidateOfflineDTO toOffline(InterviewScheduleEntity schedule) {
    return new CandidateOfflineDTO(schedule.getInterviewTime(), schedule.getDurationMinutes(),
        schedule.getLocationAddress(), schedule.getInterviewer(), schedule.getNotes(),
        schedule.getCandidateConfirmStatus(), schedule.getCandidateNote());
  }

  static List<InterviewMode> availableModes(JobPositionEntity job) {
    if (job == null || job.getInterviewMode() == null) {
      return List.of(InterviewMode.TEXT);
    }
    return Arrays.stream(new InterviewMode[] {InterviewMode.TEXT, InterviewMode.VOICE})
        .filter(mode -> job.getInterviewMode().allows(mode))
        .toList();
  }

  private CandidateApplicationDTO toDTO(ApplicationEntity app, JobPositionEntity job, CandidateOfflineDTO offline) {
    CandidateScreeningFeedbackDTO screeningFeedback = null;
    if (app.getStatus() == ApplicationStatus.SCREEN_REJECTED) {
      int maxRevisions = Math.max(0, properties.getMaxResumeRevisions());
      boolean canResubmit = app.getResumeRevisionCount() < maxRevisions
          && job != null && job.isAcceptingApplications(LocalDateTime.now());
      screeningFeedback = CandidateScreeningFeedbackDTO.fromJson(
          app.getScreeningResultJson(), objectMapper, canResubmit, app.getResumeRevisionCount(), maxRevisions);
    }
    interview.guide.modules.recruitment.model.CandidateAssessmentFeedbackDTO assessmentFeedback =
        assessmentFeedbackService != null ? assessmentFeedbackService.buildIfRejected(app, job) : null;
    return new CandidateApplicationDTO(
        app.getId(),
        app.getJobId(),
        job != null ? job.getTitle() : "（岗位已删除）",
        job != null ? job.getDepartment() : null,
        job != null ? job.getLocation() : null,
        app.getStatus().toCandidateStage(),
        CandidateLevels.resolve(
            app.getCandidateLevel(), job != null ? job.getDifficulty() : null),
        CandidateTracks.safeNormalize(app.getCandidateTrack()),
        app.getAiExperience(),
        app.getSpecialties(),
        availableModes(job),
        app.getInterviewMode(),
        job != null ? job.getQuestionCount() : null,
        job != null ? job.getTimeLimitMinutes() : null,
        app.getSubmittedAt(),
        app.getInviteExpiresAt(),
        app.getInterviewStartedAt(),
        app.getInterviewDeadlineAt(),
        app.getInterviewCompletedAt(),
        offline,
        screeningFeedback,
        assessmentFeedback);
  }

  private static String trimToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
