import { expect, test, type Page, type Route } from '@playwright/test';
import { E2E_ADMIN_TOKEN, seedAdminAuth } from './helpers/auth';

const ok = (route: Route, data: unknown) =>
  route.fulfill({ json: { code: 200, message: 'success', data } });

const policyUrl = '**/api/public/candidate-auth/application-policy';

async function mockEmptyInvitations(page: Page) {
  await page.route('**/api/admin/jobs', route => ok(route, []));
  await page.route('**/api/admin/invitations?*', route =>
    ok(route, { items: [], total: 0, page: 1, size: 20 }));
  await page.route('**/api/admin/invitations/stats*', route =>
    ok(route, { total: 0, participated: 0, pendingInterview: 0, notApplied: 0, screenRejected: 0, expiredOrRevoked: 0 }));
}

test.describe('企业招聘全流程（候选人门户 + HR 后台审核与邮件配置）', () => {
  test.beforeEach(async ({ page }) => {
    await page.route(policyUrl, route => ok(route, { inviteOnly: true }));
  });

  test('候选人浏览岗位、邮箱验证码登录、上传简历、自选形式完成在线面试并确认线下面试', async ({ page }) => {
    let stage: 'SCREENING' | 'INTERVIEW_PENDING' | 'UNDER_REVIEW' | 'OFFLINE_INVITED' | 'OFFLINE_CONFIRMED' =
      'SCREENING';
    let started = false;
    let confirmStatus: 'PENDING' | 'CONFIRMED' | 'RESCHEDULE_REQUESTED' = 'PENDING';
    let capturedCandidateToken: string | undefined;

    await page.route('**/api/public/jobs', route =>
      ok(route, [
        {
          id: 9,
          title: '高级 Java 后端工程师',
          department: '基础架构部',
          location: '上海',
          employmentType: 'FULL_TIME',
          headcount: 2,
          salaryRange: '30K-45K',
          interviewMode: 'BOTH',
          deadline: '2026-12-31T23:59:59',
          publishedAt: '2026-11-01T10:00:00',
        },
      ]),
    );

    let selectedLevel: 'junior' | 'mid' | 'senior' = 'mid';

    await page.route('**/api/public/jobs/9', route =>
      ok(route, {
        id: 9,
        title: '高级 Java 后端工程师',
        department: '基础架构部',
        location: '上海',
        employmentType: 'FULL_TIME',
        headcount: 2,
        salaryRange: '30K-45K',
        jdText: '负责核心交易系统高可用架构设计与性能优化。',
        difficulty: 'mid',
        interviewMode: 'BOTH',
        questionCount: 2,
        timeLimitMinutes: 30,
        deadline: '2026-12-31T23:59:59',
        publishedAt: '2026-11-01T10:00:00',
      }),
    );

    await page.route('**/api/public/candidate-auth/send-code', route => ok(route, null));
    await page.route('**/api/public/candidate-auth/verify', route =>
      ok(route, {
        token: 'cand-jwt-token-001',
        expiresAt: '2099-12-31T23:59:59Z',
        candidate: {
          id: 77,
          email: 'candidate@example.com',
          name: null,
          phone: null,
        },
      }),
    );

    const buildApp = () => ({
      id: 501,
      jobId: 9,
      jobTitle: '高级 Java 后端工程师',
      department: '基础架构部',
      location: '上海',
      candidateLevel: selectedLevel,
      stage,
      availableModes: ['TEXT', 'VOICE'],
      interviewMode: started ? 'TEXT' : null,
      questionCount: 2,
      timeLimitMinutes: 30,
      submittedAt: '2026-11-17T10:00:00',
      inviteExpiresAt: '2026-11-24T10:00:00',
      interviewStartedAt: started ? '2026-11-17T10:05:00' : null,
      interviewDeadlineAt: started ? '2026-11-17T10:35:00' : null,
      interviewCompletedAt: stage === 'UNDER_REVIEW' ? '2026-11-17T10:15:00' : null,
      offlineInterview:
        stage === 'OFFLINE_INVITED' || stage === 'OFFLINE_CONFIRMED'
          ? {
              interviewTime: '2026-11-25T14:30:00',
              durationMinutes: 60,
              location: '上海市浦东新区张江科技大厦 12F',
              interviewer: '陈总监',
              notes: '请携带纸质简历',
              confirmStatus,
              candidateNote: null,
            }
          : null,
    });

    await page.route('**/api/candidate/jobs/9/invitation', route =>
      ok(route, {
        inviteOnly: true,
        canApply: true,
        invited: true,
        expired: false,
        revoked: false,
        skipScreening: false,
        expiresAt: '2026-12-31T23:59:59',
        message: '已获本岗位面试邀请',
      }),
    );

    await page.route('**/api/candidate/jobs/9/apply', route => {
      capturedCandidateToken = route.request().headers()['x-candidate-token'];
      const postBody = route.request().postData() ?? '';
      expect(postBody).toContain('name="candidateLevel"');
      expect(postBody).toContain('senior');
      selectedLevel = 'senior';
      stage = 'SCREENING';
      return ok(route, buildApp());
    });

    await page.route('**/api/candidate/applications', route => {
      capturedCandidateToken = route.request().headers()['x-candidate-token'];
      return ok(route, [buildApp()]);
    });

    await page.route('**/api/candidate/applications/501', route => ok(route, buildApp()));

    await page.route('**/api/candidate/applications/501/interview', route =>
      ok(route, {
        applicationId: 501,
        jobTitle: '高级 Java 后端工程师',
        candidateLevel: selectedLevel,
        mode: started ? 'TEXT' : null,
        stage: started ? 'INTERVIEWING' : 'INTERVIEW_PENDING',
        startedAt: started ? '2026-11-17T10:05:00' : null,
        deadlineAt: started ? '2026-11-17T10:35:00' : null,
        remainingSeconds: started ? 1800 : null,
        totalQuestions: started ? 2 : 0,
        currentQuestionIndex: 0,
        currentQuestion: started
          ? { questionIndex: 0, question: '请说明分布式锁续期原理', category: 'Redis', followUp: false }
          : null,
        finished: false,
        voiceSessionId: null,
        voiceWsPath: null,
        plannedDurationMinutes: null,
      }),
    );

    await page.route('**/api/candidate/applications/501/interview/start', async route => {
      const body = route.request().postDataJSON() as { mode: string; candidateLevel?: string };
      expect(body.mode).toBe('TEXT');
      expect(body.candidateLevel).toBe('senior');
      started = true;
      await ok(route, {
        applicationId: 501,
        jobTitle: '高级 Java 后端工程师',
        candidateLevel: 'senior',
        mode: 'TEXT',
        stage: 'INTERVIEWING',
        startedAt: '2026-11-17T10:05:00',
        deadlineAt: '2026-11-17T10:35:00',
        remainingSeconds: 1800,
        totalQuestions: 2,
        currentQuestionIndex: 0,
        currentQuestion: {
          questionIndex: 0,
          question: '请说明分布式锁续期原理',
          category: 'Redis',
          followUp: false,
        },
        finished: false,
        voiceSessionId: null,
        voiceWsPath: null,
        plannedDurationMinutes: null,
      });
    });

    await page.route('**/api/candidate/applications/501/interview/answer', async route => {
      const body = route.request().postDataJSON() as { questionIndex: number; answer: string };
      if (body.questionIndex === 0) {
        await ok(route, {
          finished: false,
          nextQuestion: {
            questionIndex: 1,
            question: '如何解决高并发缓存击穿？',
            category: '缓存设计',
            followUp: false,
          },
          currentQuestionIndex: 1,
          totalQuestions: 2,
        });
        return;
      }
      stage = 'UNDER_REVIEW';
      await ok(route, {
        finished: true,
        nextQuestion: null,
        currentQuestionIndex: 2,
        totalQuestions: 2,
      });
    });

    await page.route('**/api/candidate/applications/501/proctor-events', route => ok(route, null));

    await page.route('**/api/candidate/applications/501/offline/confirm', route => {
      stage = 'OFFLINE_CONFIRMED';
      confirmStatus = 'CONFIRMED';
      return ok(route, buildApp());
    });

    // 1. 浏览热招岗位
    await page.goto('/careers');
    await expect(page.getByRole('heading', { name: '开放职位' })).toBeVisible();
    await page.getByText('高级 Java 后端工程师').click();

    // 2. 未登录提示受邀邮箱验证 → 完成 OTP 登录并跳回岗位页
    await page.getByRole('link', { name: '验证受邀邮箱并投递' }).click();
    await expect(page.getByRole('heading', { name: '候选人受邀邮箱验证' })).toBeVisible();
    await expect(page.getByTestId('invite-only-login-tip')).toContainText('仅受邀邮箱可投递新岗位');
    await page.getByPlaceholder('name@example.com').fill('candidate@example.com');
    await page.getByRole('button', { name: '获取验证码' }).click();
    await expect(page.getByText('验证码已发送至您的邮箱')).toBeVisible();
    await page.getByPlaceholder('请输入验证码').fill('886622');
    await page.getByRole('button', { name: '验证并继续' }).click();

    // 3. 填写信息、自主选择「高级」应聘定位、查看提交前诚信警示并完成二次确认提交
    await expect(page.getByText('当前验证邮箱：candidate@example.com')).toBeVisible();
    await expect(page.getByText('已获本岗位面试邀请')).toBeVisible();
    await expect(page.getByText('建议定位：中级')).toBeVisible();
    await expect(page.getByTestId('resume-submit-warning')).toContainText('请勿乱提交简历，提交简历仅有两次机会');
    await expect(page.getByTestId('resume-submit-warning')).toContainText('简历不允许造假，否则会直接不通过');
    await page.getByPlaceholder('请输入真实姓名').fill('王小明');
    await page.getByPlaceholder('便于 HR 联系线下面试').fill('13912345678');
    await page.getByTestId('apply-level-senior').click();
    await page.locator('input[type="file"]').setInputFiles({
      name: 'wangxiaoming-cv.pdf',
      mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.4 mock resume'),
    });
    await page.locator('input[type="checkbox"]').check();
    await page.getByRole('button', { name: '提交简历' }).click();
    await page.getByTestId('confirm-apply-dialog-btn').click();

    // 4. 跳转我的投递（默认开启初筛 → 简历筛选中），确认携带 X-Candidate-Token 与自选定位徽章
    await expect(page.getByRole('heading', { name: '我的投递' })).toBeVisible();
    await expect(page.getByText('简历筛选中')).toBeVisible();
    await expect(page.getByTestId('my-app-level-501')).toContainText('定位：高级');
    expect(capturedCandidateToken).toBe('cand-jwt-token-001');

    // 5. 模拟 AI 初筛通过后刷新 → 进入在线面试并查看答题前严禁搜题提示与二次确认
    stage = 'INTERVIEW_PENDING';
    await page.getByRole('button', { name: '刷新进度' }).click();
    await page.getByRole('link', { name: '开始在线面试' }).click();
    await expect(page.getByTestId('interview-level-senior')).toHaveAttribute('aria-pressed', 'true');
    await expect(page.getByText('文字问答面试')).toBeVisible();
    await expect(page.getByText('实时语音面试')).toBeVisible();
    await expect(page.getByTestId('interview-anti-cheat-warning')).toContainText('答题时禁止搜题');
    await expect(page.getByTestId('interview-anti-cheat-warning')).toContainText('后台会有提交审查');
    await page.getByTestId('start-interview-btn').click();
    await page.getByTestId('confirm-start-interview-btn').click();

    // 6. 回答两道脱敏题目完成在线面试
    await expect(page.getByTestId('interview-active-level')).toContainText('定位：高级');
    await expect(page.getByText('请说明分布式锁续期原理')).toBeVisible();
    await page.getByPlaceholder(/请输入您的回答/).fill('通过 WatchDog 定时刷新锁过期时间。');
    await page.getByRole('button', { name: '提交本题，进入下一题' }).click();

    await expect(page.getByText('如何解决高并发缓存击穿？')).toBeVisible();
    await page.getByPlaceholder(/请输入您的回答/).fill('使用互斥锁重建与逻辑过期兜底。');
    await page.getByRole('button', { name: '提交并完成面试' }).click();

    await expect(page.getByRole('heading', { name: '在线面试已完成' })).toBeVisible();
    await page.getByRole('link', { name: '返回我的投递' }).click();

    // 7. 模拟 HR 发送线下面试邀约后，候选人一键确认按时参加
    stage = 'OFFLINE_INVITED';
    await page.getByRole('button', { name: '刷新进度' }).click();
    await expect(page.getByText('上海市浦东新区张江科技大厦 12F')).toBeVisible();
    await page.getByRole('button', { name: '确认按时参加' }).click();
    await expect(page.getByText('已确认按时参加线下面试')).toBeVisible();
  });

  test('HR 后台审核工作台执行人工通过、安排线下面试并配置 SMTP 邮件服务', async ({ page }) => {
    await seedAdminAuth(page, 'ADMIN');

    let currentStatus: 'AI_PASSED' | 'HR_APPROVED' | 'OFFLINE_SCHEDULED' = 'AI_PASSED';
    let offlineInfo: Record<string, unknown> | null = null;
    let savedSmtpHost: string | null = null;

    const buildDetail = () => ({
      id: 101,
      status: currentStatus,
      candidateId: 77,
      candidateName: '王小明',
      candidateEmail: 'candidate@example.com',
      candidatePhone: '13912345678',
      jobId: 9,
      jobTitle: '高级 Java 后端工程师',
      aiPassThreshold: 70,
      screeningThreshold: 60,
      resumeId: 300,
      resumeFilename: 'wangxiaoming-cv.pdf',
      resumeText: '8 年 Java 分布式交易研发经验',
      screeningScore: 88,
      screeningResult: {
        score: 88,
        summary: '高度匹配岗位高并发交易经验要求',
        strengths: ['熟悉 Redis 与分布式事务'],
        risks: [],
        matchedRequirements: ['高并发架构经验'],
        missingRequirements: [],
      },
      interviewMode: 'TEXT',
      interviewSessionId: 'sess-101',
      voiceSessionId: null,
      interviewStartedAt: '2026-11-17T10:05:00',
      interviewCompletedAt: '2026-11-17T10:25:00',
      aiScore: 86,
      aiDecision: 'PASS',
      aiReview: {
        finalDecision: 'PASS',
        interviewScore: 86,
        passThreshold: 70,
        llm: {
          decision: 'PASS',
          confidence: 0.92,
          summary: '技术功底扎实，建议进入线下面试深挖系统容灾方案',
          reasons: ['回答逻辑严密'],
          risks: [],
          suggestedQuestions: ['请介绍一次真实的线上故障复盘'],
        },
        fallback: false,
        note: null,
        proctorCounts: { PASTE: 1 },
      },
      taskError: null,
      hrReviewerId: currentStatus !== 'AI_PASSED' ? 1 : null,
      hrReviewerName: currentStatus !== 'AI_PASSED' ? '系统管理员' : null,
      hrComment: currentStatus !== 'AI_PASSED' ? '同意安排线下面试' : null,
      hrReviewedAt: currentStatus !== 'AI_PASSED' ? '2026-11-17T11:00:00' : null,
      proctorCounts: { PASTE: 1 },
      proctorEvents: [
        {
          id: 1,
          type: 'PASTE',
          detail: '文字面试作答',
          questionIndex: 0,
          chars: 46,
          pastedText: '通过 Redisson WatchDog 后台定时任务每 10 秒执行 Lua 脚本自动续期锁',
          occurredAt: '2026-11-17T10:08:00',
        },
      ],
      proctorRisk: {
        score: 30,
        level: 'MEDIUM',
        findings: ['第 1 题粘贴 260 字（占 93%），作答期间离开 40 秒'],
        flaggedQuestions: [0],
      },
      answerTelemetry: [
        {
          questionIndex: 0,
          durationMs: 95000,
          firstInputMs: 42000,
          typedChars: 20,
          pastedChars: 260,
          maxBurstChars: 0,
          awayMs: 40000,
          answerChars: 280,
          pasteRatio: 0.93,
          flagged: true,
        },
      ],
      logs: [
        {
          id: 1,
          fromStatus: 'AI_REVIEWING',
          toStatus: 'AI_PASSED',
          operatorType: 'AI',
          operatorId: null,
          operatorName: 'AI',
          remark: 'AI 综合审核通过',
          createdAt: '2026-11-17T10:26:00',
        },
      ],
      offlineInterview: offlineInfo,
      emails: [],
      submittedAt: '2026-11-17T10:00:00',
      inviteExpiresAt: '2026-11-24T10:00:00',
      updatedAt: '2026-11-17T10:26:00',
    });

    await page.route('**/api/admin/jobs', route => ok(route, []));
    await page.route('**/api/admin/applications?*', route =>
      ok(route, {
        items: [
          {
            id: 101,
            jobId: 9,
            jobTitle: '高级 Java 后端工程师',
            candidateName: '王小明',
            candidateEmail: 'candidate@example.com',
            candidatePhone: '13912345678',
            status: currentStatus,
            interviewMode: 'TEXT',
            screeningScore: 88,
            aiScore: 86,
            aiDecision: 'PASS',
            proctorRiskScore: 30,
            proctorRiskLevel: 'MEDIUM',
            submittedAt: '2026-11-17T10:00:00',
            updatedAt: '2026-11-17T10:26:00',
          },
        ],
        total: 1,
        page: 1,
        size: 20,
      }),
    );

    await page.route('**/api/admin/applications/101', route => ok(route, buildDetail()));
    await page.route('**/api/admin/applications/101/approve', route => {
      currentStatus = 'HR_APPROVED';
      return ok(route, buildDetail());
    });
    await page.route('**/api/admin/settings/offline-interview', route => ok(route, {
      enabled: false, slots: [], durationMinutes: 60, roundNumber: 1, location: '', interviewer: null, notes: null,
      timeZone: 'Asia/Shanghai',
    }));
    await page.route('**/api/admin/applications/101/offline-interview', async route => {
      const payload = route.request().postDataJSON() as {
        interviewTime: string;
        durationMinutes: number;
        location: string;
        interviewer: string | null;
      };
      currentStatus = 'OFFLINE_SCHEDULED';
      offlineInfo = {
        scheduleId: 33,
        interviewTime: payload.interviewTime,
        durationMinutes: payload.durationMinutes,
        location: payload.location,
        interviewType: 'ONSITE',
        interviewer: payload.interviewer,
        roundNumber: 1,
        notes: null,
        confirmStatus: 'PENDING',
        candidateNote: null,
        confirmedAt: null,
      };
      await ok(route, buildDetail());
    });

    let savedWecomCorpId: string | null = null;

    await page.route('**/api/admin/mail/settings', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as {
          channel: 'SMTP' | 'WECOM_API';
          host: string | null;
          wecomCorpId: string | null;
        };
        if (body.channel === 'WECOM_API') {
          savedWecomCorpId = body.wecomCorpId;
        } else {
          savedSmtpHost = body.host;
        }
        await ok(route, {
          enabled: true,
          channel: body.channel,
          host: body.host,
          port: 465,
          username: 'hr@company.com',
          passwordSet: true,
          security: 'SSL',
          fromAddress: body.channel === 'WECOM_API' ? null : 'hr@company.com',
          fromName: '星辰招聘团队',
          wecomCorpId: body.wecomCorpId,
          wecomSecretSet: body.channel === 'WECOM_API',
          wecomApiBaseUrl: null,
          companyName: '星辰科技',
          portalBaseUrl: 'http://localhost:5173',
          contactInfo: 'hr@company.com',
          updatedAt: '2026-11-17T11:10:00',
        });
        return;
      }
      await ok(route, {
        enabled: false,
        channel: 'SMTP',
        host: null,
        port: 465,
        username: null,
        passwordSet: false,
        security: 'SSL',
        fromAddress: null,
        fromName: null,
        wecomCorpId: null,
        wecomSecretSet: false,
        wecomApiBaseUrl: null,
        companyName: '星辰科技',
        portalBaseUrl: 'http://localhost:5173',
        contactInfo: null,
        updatedAt: null,
      });
    });

    await page.route('**/api/admin/mail/wecom/account', route =>
      ok(route, {
        email: 'recruit-app@star.wecom.work',
        aliasList: ['hr@star.com'],
      }),
    );

    await page.route('**/api/admin/mail/templates', route =>
      ok(route, [
        {
          code: 'OFFLINE_INVITE',
          name: '线下面试邀请',
          subject: '【{companyName}】线下面试邀请 - {jobTitle}',
          body: '{candidateName}，诚邀您参加线下面试',
          enabled: true,
          customized: false,
          variables: ['companyName', 'candidateName', 'jobTitle'],
          updatedAt: null,
        },
      ]),
    );

    // 1. 进入投递管理列表并跳转审核工作台
    await page.goto('/admin/applications');
    await expect(page.getByRole('heading', { name: '投递管理' })).toBeVisible();
    await expect(page.getByTestId('risk-cell-101')).toHaveText('中风险 · 30');
    await page.getByRole('link', { name: '去审核' }).click();

    // 2. 审核工作台查看 AI 评估结论与实际粘贴文本明细（不再仅展示粘贴次数）并点击人工通过
    await expect(page.getByText('技术功底扎实，建议进入线下面试深挖系统容灾方案')).toBeVisible();
    await expect(page.getByText('粘贴内容：1 次')).toHaveCount(0);
    await expect(page.getByTestId('proctor-pasted-texts')).toContainText(
      '通过 Redisson WatchDog 后台定时任务每 10 秒执行 Lua 脚本自动续期锁',
    );
    await expect(page.getByTestId('proctor-risk-badge')).toHaveText('作答行为：中风险（30 分）');
    await expect(page.getByTestId('proctor-findings')).toContainText('第 1 题粘贴 260 字');
    await page.getByPlaceholder(/填写审核意见/).fill('同意安排线下面试');
    await page.getByRole('button', { name: '审核通过（进入线下邀约）' }).click();
    await expect(page.getByText('已审核通过，请继续安排线下面试')).toBeVisible();

    // 3. 未配置预填时仍可手动填写线下面试时间与地点并发送日历邀约邮件
    await expect(page.getByLabel('选择固定时段')).toHaveCount(0);
    await expect(page.locator('input[type="datetime-local"]')).toHaveValue('');
    await page.locator('input[type="datetime-local"]').fill('2026-12-01T14:30');
    await page.getByPlaceholder(/北京市朝阳区/).fill('上海市浦东新区张江科技大厦 12F');
    await page.getByPlaceholder('如：张工').fill('陈总监');
    await page.getByRole('button', { name: '保存并发送线下面试邀请' }).click();
    await expect(page.getByText('线下面试邀约已保存，邀请邮件与日历附件已加入发送队列')).toBeVisible();

    // 4. 访问后台邮件设置页配置 SMTP 并可切换至企业微信邮件 API
    await page.goto('/admin/mail');
    await expect(page.getByRole('heading', { name: '邮件设置' })).toBeVisible();
    await page.locator('input[type="checkbox"]').first().check();
    await page.getByPlaceholder('如：smtp.exmail.qq.com').fill('smtp.exmail.qq.com');
    await page.getByPlaceholder('如：hr@company.com').first().fill('hr@company.com');
    await page.getByPlaceholder('请输入 SMTP 密码或授权码').fill('smtp-secret-token');
    await page.locator('input[type="email"]').first().fill('hr@company.com');
    await page.getByRole('button', { name: '保存 SMTP 配置' }).click();
    await expect(page.getByText('SMTP 邮件设置已保存')).toBeVisible();
    expect(savedSmtpHost).toBe('smtp.exmail.qq.com');

    // 5. 切换为企业微信邮件 API 通道，保存 CorpID + Secret 并校验应用发信邮箱查询
    await page.getByRole('button', { name: /企业微信邮件 API/ }).click();
    await expect(page.getByText('企业微信邮件 API 接入指引')).toBeVisible();
    await page.getByPlaceholder('如：ww1234567890abcdef').fill('ww9876543210');
    await page.getByPlaceholder('请输入具备邮件权限的应用 Secret').fill('wecom-mail-secret');
    await page.getByRole('button', { name: '保存企业微信配置' }).click();
    await expect(page.getByText('企业微信邮件 API 配置已保存')).toBeVisible();
    expect(savedWecomCorpId).toBe('ww9876543210');

    await page.getByRole('button', { name: '查询应用发信邮箱' }).click();
    await expect(page.getByText('当前应用主发信邮箱：recruit-app@star.wecom.work（别名：hr@star.com）')).toBeVisible();
  });

  test('岗位启用在线笔试时，候选人先完成单选/多选/填空笔试再进入 AI 面试，HR 后台查看逐题判分与加权分', async ({ page }) => {
    await page.addInitScript(() => {
      localStorage.setItem('ig_candidate_token', 'cand-jwt-written-002');
      localStorage.setItem(
        'ig_candidate_profile',
        JSON.stringify({ id: 88, email: 'written@example.com', name: '李华', phone: null }),
      );
    });

    let writtenStatus: 'IN_PROGRESS' | 'GRADED' | null = null;
    let submittedAnswers: Record<string, string[]> | null = null;

    let writtenLevel: 'junior' | 'mid' | 'senior' = 'mid';

    await page.route('**/api/candidate/applications/602', route =>
      ok(route, {
        id: 602,
        jobId: 12,
        jobTitle: '后端研发工程师',
        department: '技术部',
        location: '杭州',
        candidateLevel: writtenLevel,
        stage: 'INTERVIEW_PENDING',
        availableModes: ['TEXT', 'VOICE'],
        interviewMode: null,
        questionCount: 5,
        timeLimitMinutes: 30,
        submittedAt: '2026-11-18T09:00:00',
        inviteExpiresAt: '2026-11-25T09:00:00',
        interviewStartedAt: null,
        interviewDeadlineAt: null,
        interviewCompletedAt: null,
        offlineInterview: null,
      }),
    );

    await page.route('**/api/candidate/applications/602/interview', route =>
      ok(route, {
        applicationId: 602,
        jobTitle: '后端研发工程师',
        candidateLevel: writtenLevel,
        mode: null,
        stage: 'INTERVIEW_PENDING',
        startedAt: null,
        deadlineAt: null,
        remainingSeconds: null,
        totalQuestions: 0,
        currentQuestionIndex: 0,
        currentQuestion: null,
        finished: false,
        voiceSessionId: null,
        voiceWsPath: null,
        plannedDurationMinutes: null,
        proctorAwayReminder: true,
        watermarkText: '李华 · #602',
        writtenTestEnabled: true,
        writtenTestStatus: writtenStatus,
        writtenQuestionCount: 3,
        writtenTimeLimitMinutes: 15,
      }),
    );

    await page.route('**/api/candidate/applications/602/written-test/start', route => {
      const body = route.request().postDataJSON() as { candidateLevel?: string };
      expect(body.candidateLevel).toBe('junior');
      writtenLevel = 'junior';
      writtenStatus = 'IN_PROGRESS';
      return ok(route, {
        applicationId: 602,
        candidateLevel: 'junior',
        status: 'IN_PROGRESS',
        totalQuestions: 3,
        questions: [
          {
            index: 0,
            type: 'SINGLE_CHOICE',
            question: 'MySQL InnoDB 默认事务隔离级别是什么？',
            options: ['READ COMMITTED', 'REPEATABLE READ', 'SERIALIZABLE'],
            category: 'MySQL',
          },
          {
            index: 1,
            type: 'MULTIPLE_CHOICE',
            question: '以下属于 Java 并发包常用同步工具类的有哪些？',
            options: ['CountDownLatch', 'ArrayList', 'CyclicBarrier', 'HashMap'],
            category: 'JUC',
          },
          {
            index: 2,
            type: 'FILL_BLANK',
            question: 'Redis 默认监听的 TCP 端口号是____',
            options: [],
            category: 'Redis',
          },
        ],
        answers: {},
        startedAt: '2026-11-18T09:05:00',
        deadlineAt: '2026-11-18T09:20:00',
        remainingSeconds: 1,
        watermarkText: '李华 · #602',
        proctorAwayReminder: true,
      });
    });

    await page.route('**/api/candidate/applications/602/written-test/answers', route => ok(route, null));

    let submitCount = 0;
    await page.route('**/api/candidate/applications/602/written-test/submit', async route => {
      submitCount += 1;
      const body = route.request().postDataJSON() as { answers: Record<string, string[]> };
      submittedAnswers = body.answers;
      writtenStatus = 'GRADED';
      await ok(route, {
        applicationId: 602,
        candidateLevel: writtenLevel,
        status: 'GRADED',
        totalQuestions: 3,
        questions: [],
        answers: {},
        startedAt: '2026-11-18T09:05:00',
        deadlineAt: '2026-11-18T09:20:00',
        remainingSeconds: null,
        watermarkText: '李华 · #602',
        proctorAwayReminder: true,
      });
    });

    await page.route('**/api/candidate/applications/602/proctor-events', route => ok(route, null));

    // 1. 候选人进入面试链接，首先看到独立「在线笔试」环节、定位选择与严禁搜题提示
    await page.goto('/careers/applications/602/interview');
    await expect(page.getByTestId('written-intro-card')).toBeVisible();
    await expect(page.getByText('环节 1 / 2 · 在线笔试')).toBeVisible();
    await expect(page.getByTestId('written-anti-cheat-warning')).toContainText('答题时禁止搜题');
    await expect(page.getByTestId('written-anti-cheat-warning')).toContainText('后台会有提交审查');
    await page.getByTestId('written-level-junior').click();

    // 2. 开始笔试（二次确认知晓禁搜题与提交审查），依次作答单选、多选与填空题
    await page.getByTestId('start-written-btn').click();
    await page.getByTestId('confirm-start-written-btn').click();
    await expect(page.getByTestId('written-active-panel')).toBeVisible();
    await expect(page.getByTestId('written-active-level')).toContainText('定位：初级');
    await page.getByTestId('written-opt-0-B').click();
    await page.getByTestId('written-opt-1-A').click();
    await page.getByTestId('written-opt-1-C').click();
    await page.getByTestId('written-fill-2').fill('TCP 6379');

    // 按回车键或倒计时归零均绝不自动提交，必须手动点击提交按钮并二次确认
    await page.getByTestId('written-fill-2').press('Enter');
    await expect(page.getByTestId('written-timer')).toContainText('00:00 · 请点击提交');
    expect(submitCount).toBe(0);
    await expect(page.getByTestId('written-active-panel')).toBeVisible();

    // 点击「提交笔试」弹出防误触确认提示，点击「返回检查」不会提交
    await page.getByTestId('submit-written-btn').click();
    await expect(page.getByRole('heading', { name: '确认提交笔试？' })).toBeVisible();
    await expect(page.getByText('当前已完成全部 3 道题目作答')).toBeVisible();
    expect(submitCount).toBe(0);
    await page.getByTestId('cancel-submit-written-btn').click();
    await expect(page.getByRole('heading', { name: '确认提交笔试？' })).toHaveCount(0);
    expect(submitCount).toBe(0);

    // 再次点击提交笔试按钮并在弹窗中点击「确认提交」才真正交卷
    await page.getByTestId('submit-written-bottom-btn').click();
    await page.getByTestId('confirm-submit-written-btn').click();
    expect(submitCount).toBe(1);

    expect(submittedAnswers).toEqual({
      '0': ['B'],
      '1': ['A', 'C'],
      '2': ['TCP 6379'],
    });

    // 3. 交卷后自动进入第 2 环节：定位继承为「初级」，可选择形式开始 AI 面试
    await expect(page.getByTestId('written-finished-banner')).toBeVisible();
    await expect(page.getByTestId('interview-level-junior')).toHaveAttribute('aria-pressed', 'true');
    await expect(page.getByText('文字问答面试')).toBeVisible();
    await expect(page.getByText('实时语音面试')).toBeVisible();

    // 4. HR 后台查看候选人自选定位、笔试逐题判分（含 AI 语义判分标记）与综合加权分
    await seedAdminAuth(page, 'ADMIN');
    await page.route('**/api/admin/applications/602', route =>
      ok(route, {
        id: 602,
        status: 'AI_PASSED',
        candidateId: 88,
        candidateName: '李华',
        candidateEmail: 'written@example.com',
        candidatePhone: null,
        candidateLevel: 'junior',
        jobId: 12,
        jobTitle: '后端研发工程师',
        jobDifficulty: 'mid',
        aiPassThreshold: 70,
        screeningThreshold: 60,
        resumeId: 301,
        resumeFilename: 'lihua.pdf',
        resumeText: 'Java 研发经验',
        screeningScore: 85,
        screeningResult: null,
        writtenTest: {
          status: 'GRADED',
          score: 100,
          correctCount: 3,
          totalCount: 3,
          weight: 30,
          startedAt: '2026-11-18T09:05:00',
          deadlineAt: '2026-11-18T09:20:00',
          submittedAt: '2026-11-18T09:10:00',
          gradedAt: '2026-11-18T09:10:02',
          items: [
            {
              index: 0,
              type: 'SINGLE_CHOICE',
              question: 'MySQL InnoDB 默认事务隔离级别是什么？',
              options: ['READ COMMITTED', 'REPEATABLE READ', 'SERIALIZABLE'],
              correctAnswers: ['B'],
              explanation: '默认可重复读',
              category: 'MySQL',
              candidateAnswer: ['B'],
              correct: true,
              judgedBy: 'RULE',
              reason: null,
            },
            {
              index: 2,
              type: 'FILL_BLANK',
              question: 'Redis 默认监听的 TCP 端口号是____',
              options: [],
              correctAnswers: ['6379'],
              explanation: null,
              category: 'Redis',
              candidateAnswer: ['TCP 6379'],
              correct: true,
              judgedBy: 'AI',
              reason: '指明默认端口 6379，语义一致',
            },
          ],
        },
        interviewMode: 'TEXT',
        interviewSessionId: 'sess-602',
        voiceSessionId: null,
        interviewStartedAt: '2026-11-18T09:12:00',
        interviewCompletedAt: '2026-11-18T09:30:00',
        aiScore: 86,
        aiDecision: 'PASS',
        aiReview: {
          finalDecision: 'PASS',
          interviewScore: 80,
          passThreshold: 70,
          llm: null,
          fallback: false,
          note: null,
          proctorCounts: {},
          written: {
            writtenScore: 100,
            weight: 30,
            interviewScore: 80,
            finalScore: 86,
            correctCount: 3,
            totalCount: 3,
          },
        },
        taskError: null,
        hrReviewerId: null,
        hrReviewerName: null,
        hrComment: null,
        hrReviewedAt: null,
        proctorCounts: {},
        proctorEvents: [],
        logs: [],
        offlineInterview: null,
        emails: [],
        submittedAt: '2026-11-18T09:00:00',
        inviteExpiresAt: '2026-11-25T09:00:00',
        updatedAt: '2026-11-18T09:31:00',
      }),
    );

    await page.goto('/admin/applications/602');
    await expect(page.getByTestId('candidate-level-badge')).toContainText('自选定位：初级（岗位建议：中级）');
    await expect(page.getByTestId('written-weighted-summary')).toContainText('综合分 86 分 = 笔试 100 分 × 30% + 面试 80 分 × 70%');
    await expect(page.getByTestId('written-detail-card')).toContainText('100 分（答对 3 / 3 题）');
    await expect(page.getByTestId('written-detail-card')).toContainText('AI 语义判分');
  });

  test('默认初筛分数线为 60 分，首次初筛未通过可修改重提 1 次简历，后续语音面试提示核验简历真实性', async ({ page }) => {
    // 1. HR 后台新建岗位默认初筛分数线为 60 分
    await seedAdminAuth(page, 'ADMIN');
    await page.route('**/api/interview/skills', route => ok(route, []));
    await page.route('**/api/knowledgebase/list', route => ok(route, []));
    await page.route('**/api/llm-provider/list', route => ok(route, []));

    await page.goto('/admin/jobs/new');
    await expect(page.getByTestId('job-screening-threshold')).toHaveValue('60');
    await expect(page.getByText(/默认 60 分（首次初筛未通过时求职者可查看具体原因并有 1 次修改重提简历的机会/)).toBeVisible();

    // 2. 求职者门户：首次初筛未通过（701）可查看原因并重新上传 1 次修改后的简历；已用完 1 次机会（703）不可再重提；面试淘汰（702）不暴露内部细节
    await page.addInitScript(() => {
      window.localStorage.setItem('ig_candidate_token', 'cand-jwt-token-screen-reject');
      window.localStorage.setItem('ig_candidate_token_expires_at', '2099-12-31T23:59:59.000Z');
      window.localStorage.setItem(
        'ig_candidate_profile',
        JSON.stringify({
          id: 95,
          email: 'seeker@example.com',
          name: '周同学',
          phone: null,
        }),
      );
    });

    await page.route('**/api/candidate/applications', route =>
      ok(route, [
        {
          id: 701,
          jobId: 15,
          jobTitle: 'Java 后端研发工程师',
          department: '平台研发部',
          location: '杭州',
          candidateLevel: 'mid',
          stage: 'REJECTED',
          availableModes: ['TEXT', 'VOICE'],
          interviewMode: null,
          questionCount: 6,
          timeLimitMinutes: 30,
          submittedAt: '2026-11-18T11:00:00',
          inviteExpiresAt: null,
          interviewStartedAt: null,
          interviewDeadlineAt: null,
          interviewCompletedAt: null,
          offlineInterview: null,
          screeningFeedback: {
            summary: '简历对核心订单模块本人职责与 SQL 调优经历描述过简，未达 60 分初筛线。',
            missingRequirements: ['Spring Boot 服务端开发细节', 'MySQL 索引与慢查询排查经历'],
            canResubmit: true,
            revisionCount: 0,
            maxRevisions: 1,
          },
        },
        {
          id: 703,
          jobId: 17,
          jobTitle: 'Go 架构师',
          department: '基础架构部',
          location: '上海',
          candidateLevel: 'senior',
          stage: 'REJECTED',
          availableModes: ['VOICE'],
          interviewMode: null,
          questionCount: 8,
          timeLimitMinutes: 45,
          submittedAt: '2026-11-18T10:30:00',
          inviteExpiresAt: null,
          interviewStartedAt: null,
          interviewDeadlineAt: null,
          interviewCompletedAt: null,
          offlineInterview: null,
          screeningFeedback: {
            summary: '补充简历后仍缺乏大规模微服务治理实践经验。',
            missingRequirements: ['万级 QPS 服务治理经验'],
            canResubmit: false,
            revisionCount: 1,
            maxRevisions: 1,
          },
        },
        {
          id: 702,
          jobId: 16,
          jobTitle: '前端开发工程师',
          department: '体验技术部',
          location: '杭州',
          candidateLevel: 'mid',
          stage: 'REJECTED',
          availableModes: ['TEXT'],
          interviewMode: 'TEXT',
          questionCount: 6,
          timeLimitMinutes: 30,
          submittedAt: '2026-11-18T10:00:00',
          inviteExpiresAt: null,
          interviewStartedAt: '2026-11-18T10:05:00',
          interviewDeadlineAt: '2026-11-18T10:35:00',
          interviewCompletedAt: '2026-11-18T10:25:00',
          offlineInterview: null,
          screeningFeedback: null,
        },
      ]),
    );

    await page.route('**/api/candidate/applications/701/resubmit-resume', async route => {
      const rawBody = route.request().postDataBuffer()?.toString('utf8') ?? '';
      expect(rawBody).toContain('candidateLevel');
      expect(rawBody).toContain('junior');
      await ok(route, {
        id: 701,
        jobId: 15,
        jobTitle: 'Java 后端研发工程师',
        department: '平台研发部',
        location: '杭州',
        candidateLevel: 'junior',
        stage: 'SCREENING',
        availableModes: ['TEXT', 'VOICE'],
        interviewMode: null,
        questionCount: 6,
        timeLimitMinutes: 30,
        submittedAt: '2026-11-18T11:00:00',
        inviteExpiresAt: null,
        interviewStartedAt: null,
        interviewDeadlineAt: null,
        interviewCompletedAt: null,
        offlineInterview: null,
        screeningFeedback: null,
      });
    });

    await page.goto('/careers/me');
    const feedbackCard = page.getByTestId('screening-feedback-701');
    await expect(feedbackCard).toContainText('简历初筛未通过原因');
    await expect(feedbackCard).toContainText('简历对核心订单模块本人职责与 SQL 调优经历描述过简，未达 60 分初筛线。');
    await expect(feedbackCard).toContainText('Spring Boot 服务端开发细节');
    await expect(feedbackCard).toContainText('后续语音面试将围绕您简历中的内容逐项提问以核验简历真实性');

    // 已用完 1 次修改机会的投递（703）不显示重提按钮，提示机会已用完
    const exhaustedCard = page.getByTestId('screening-feedback-703');
    await expect(exhaustedCard).toContainText('已使用完 1 次简历修改重提机会');
    await expect(page.getByTestId('open-resubmit-703')).toHaveCount(0);

    // 面试淘汰记录（702）不展示初筛原因卡片
    await expect(page.getByTestId('screening-feedback-702')).toHaveCount(0);
    await expect(page.getByText('感谢您的关注与投入，经综合评估本次未能进入下一环节，祝您求职顺利。')).toBeVisible();

    // 点击修改重提简历：展示仅两次机会与严禁造假提醒，二次确认后流转回「简历筛选中」
    await page.getByTestId('open-resubmit-701').click();
    await expect(page.getByTestId('resubmit-resume-warning')).toContainText('请勿乱提交简历：提交简历仅有两次机会');
    await expect(page.getByTestId('resubmit-resume-warning')).toContainText('简历不允许造假，否则会直接不通过');
    await page.getByTestId('resubmit-level-701-junior').click();
    await page.getByTestId('resubmit-file-701').setInputFiles({
      name: 'zhou-revised-cv.pdf',
      mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.4 revised java spring boot resume'),
    });
    await page.getByTestId('confirm-resubmit-701').click();
    await page.getByTestId('confirm-resubmit-dialog-btn').click();

    await expect(page.getByText('已重新提交简历，系统正在重新进行 AI 简历初筛')).toBeVisible();
    await expect(page.getByTestId('my-app-level-701')).toContainText('定位：初级');
    await expect(page.getByText('简历筛选中', { exact: true })).toBeVisible();
    await expect(page.getByTestId('screening-feedback-701')).toHaveCount(0);
  });

  test('HR 开放简历投递后未受邀邮箱可验证并进入投递表单，关闭后恢复邀请限制', async ({ page }) => {
    await seedAdminAuth(page, 'HR');
    await mockEmptyInvitations(page);
    let inviteOnly = true;
    await page.route(policyUrl, route => {
      expect(route.request().headers().authorization).toBeUndefined();
      return ok(route, { inviteOnly });
    });
    await page.route('**/api/admin/invitations/application-policy', route => {
      const req = route.request();
      expect(req.method()).toBe('PUT');
      expect(req.headers().authorization).toBe(`Bearer ${E2E_ADMIN_TOKEN}`);
      expect(req.postDataJSON()).toEqual({ inviteOnly: !inviteOnly });
      inviteOnly = !inviteOnly;
      return ok(route, { inviteOnly });
    });

    const job = {
      id: 88, title: '数据研发工程师', employmentType: 'FULL_TIME', interviewMode: 'TEXT',
      jdText: '数据平台研发', difficulty: 'mid', questionCount: 5,
    };
    await page.route('**/api/public/jobs', route => ok(route, [job]));
    await page.route('**/api/public/jobs/88', route => ok(route, job));
    await page.route('**/api/public/candidate-auth/send-code', route => ok(route, null));
    await page.route('**/api/public/candidate-auth/verify', route =>
      ok(route, {
        token: 'open-candidate', expiresAt: '2099-12-31T23:59:59Z',
        candidate: { id: 88, email: 'open@example.com', name: null, phone: null },
      }));
    await page.route('**/api/candidate/jobs/88/invitation', route =>
      ok(route, {
        inviteOnly, canApply: !inviteOnly, invited: false, expired: false,
        revoked: false, skipScreening: false, expiresAt: null, message: null,
      }));

    await page.goto('/admin/invitations');
    const toggle = page.getByRole('switch', { name: '开放简历投递' });
    await expect(toggle).toHaveAttribute('aria-checked', 'false');
    await toggle.click();
    await expect(toggle).toHaveAttribute('aria-checked', 'true');

    await page.goto('/careers');
    await expect(page.getByText(/无需邀请/)).toBeVisible();
    await page.getByText(job.title).click();
    await page.getByRole('link', { name: '验证邮箱并投递' }).click();
    await expect(page.getByRole('heading', { name: '候选人邮箱验证' })).toBeVisible();
    await expect(page.getByTestId('invite-only-login-tip')).toHaveCount(0);
    await page.getByPlaceholder('name@example.com').fill('open@example.com');
    await page.getByRole('button', { name: '获取验证码' }).click();
    await expect(page.getByText('验证码已发送至您的邮箱')).toBeVisible();
    await page.getByPlaceholder('请输入验证码').fill('886622');
    await page.getByRole('button', { name: '验证并继续' }).click();
    await expect(page.getByText('当前验证邮箱：open@example.com')).toBeVisible();
    await expect(page.getByText('已获本岗位面试邀请')).toHaveCount(0);
    await expect(page.getByRole('button', { name: '提交简历' })).toBeVisible();

    await page.goto('/admin/invitations');
    await expect(toggle).toHaveAttribute('aria-checked', 'true');
    await toggle.click();
    await expect(toggle).toHaveAttribute('aria-checked', 'false');
    await page.goto('/careers/88');
    await expect(page.getByTestId('not-invited-banner')).toBeVisible();
    await expect(page.getByRole('button', { name: '提交简历' })).toHaveCount(0);
  });

  test('只读面试官不能切换开放简历投递', async ({ page }) => {
    await seedAdminAuth(page, 'INTERVIEWER');
    await mockEmptyInvitations(page);
    await page.route(policyUrl, route => ok(route, { inviteOnly: false }));
    await page.goto('/admin/invitations');
    const toggle = page.getByRole('switch', { name: '开放简历投递' });
    await expect(toggle).toHaveAttribute('aria-checked', 'true');
    await expect(toggle).toBeDisabled();
  });

  test('管理员开启开放简历投递失败时保留原设置并可重试', async ({ page }) => {
    await seedAdminAuth(page);
    await mockEmptyInvitations(page);
    await page.route('**/api/admin/invitations/application-policy', route =>
      route.fulfill({ json: { code: 500, message: '保存失败，请稍后重试' } }));
    await page.goto('/admin/invitations');
    const toggle = page.getByRole('switch', { name: '开放简历投递' });
    await toggle.click();
    await expect(page.getByRole('alert')).toContainText('保存失败，请稍后重试');
    await expect(toggle).toHaveAttribute('aria-checked', 'false');
    await expect(toggle).toBeEnabled();
  });

  test('HR 后台填写邮箱直接发送面试邀请并实时追踪参面状态，非受邀邮箱禁止登录与投递面试', async ({ page }) => {
    await seedAdminAuth(page, 'HR');

    let invitedList: Array<Record<string, unknown>> = [];
    let candidateParticipated = false;
    let secondRevoked = false;
    let capturedInvitePayload: Record<string, unknown> | null = null;

    await page.route('**/api/admin/jobs', route =>
      ok(route, [
        {
          id: 21,
          title: 'AI 应用研发工程师',
          department: '大模型工程部',
          location: '北京',
          employmentType: 'FULL_TIME',
          headcount: 3,
          salaryRange: '35K-55K',
          jdText: '负责智能招聘与多模态面试系统研发',
          status: 'OPEN',
          interviewMode: 'BOTH',
          questionCount: 6,
          aiPassThreshold: 70,
          screeningEnabled: true,
          screeningThreshold: 60,
          updatedAt: '2026-11-18T10:00:00',
        },
      ]),
    );

    const buildRows = () => {
      if (invitedList.length === 0) return [];
      return [
        {
          id: 901,
          jobId: 21,
          jobTitle: 'AI 应用研发工程师',
          email: 'invited@example.com',
          candidateName: candidateParticipated ? '林知远' : null,
          status: 'ACTIVE',
          skipScreening: true,
          note: '请在周五前完成在线面试',
          invitedByName: 'HR 专员',
          invitedAt: '2026-11-18T12:00:00',
          expiresAt: '2026-11-25T12:00:00',
          revokedAt: null,
          sendCount: 1,
          emailStatus: 'SENT',
          emailSentAt: '2026-11-18T12:00:02',
          emailError: null,
          participated: candidateParticipated,
          participationStatus: candidateParticipated ? 'COMPLETED' : 'NOT_APPLIED',
          participationDetail: candidateParticipated
            ? '已完成在线文字面试，AI 综合评分 89 分'
            : '邀请邮件已发送，候选人尚未投递简历',
          applicationId: candidateParticipated ? 811 : null,
          applicationStatus: candidateParticipated ? 'AI_PASSED' : null,
          interviewMode: candidateParticipated ? 'TEXT' : null,
          screeningScore: null,
          writtenScore: null,
          aiScore: candidateParticipated ? 89 : null,
          submittedAt: candidateParticipated ? '2026-11-18T13:00:00' : null,
          interviewStartedAt: candidateParticipated ? '2026-11-18T13:02:00' : null,
          interviewCompletedAt: candidateParticipated ? '2026-11-18T13:20:00' : null,
        },
        {
          id: 902,
          jobId: 21,
          jobTitle: 'AI 应用研发工程师',
          email: 'backup@example.com',
          candidateName: null,
          status: secondRevoked ? 'REVOKED' : 'ACTIVE',
          skipScreening: true,
          note: '请在周五前完成在线面试',
          invitedByName: 'HR 专员',
          invitedAt: '2026-11-18T12:00:00',
          expiresAt: '2026-11-25T12:00:00',
          revokedAt: secondRevoked ? '2026-11-18T14:00:00' : null,
          sendCount: 1,
          emailStatus: 'SENT',
          emailSentAt: '2026-11-18T12:00:03',
          emailError: null,
          participated: false,
          participationStatus: secondRevoked ? 'REVOKED' : 'NOT_APPLIED',
          participationDetail: secondRevoked ? 'HR 已撤销该面试邀请' : '邀请邮件已发送，候选人尚未投递简历',
          applicationId: null,
          applicationStatus: null,
          interviewMode: null,
          screeningScore: null,
          writtenScore: null,
          aiScore: null,
          submittedAt: null,
          interviewStartedAt: null,
          interviewCompletedAt: null,
        },
      ];
    };

    await page.route('**/api/admin/invitations/stats*', route => {
      const rows = buildRows();
      return ok(route, {
        total: rows.length,
        participated: rows.filter(r => r.participated).length,
        pendingInterview: 0,
        notApplied: rows.filter(r => r.participationStatus === 'NOT_APPLIED').length,
        screenRejected: 0,
        expiredOrRevoked: rows.filter(r => r.participationStatus === 'REVOKED').length,
      });
    });

    await page.route('**/api/admin/invitations?*', route => {
      const url = new URL(route.request().url());
      const filter = url.searchParams.get('participation');
      let rows = buildRows();
      if (filter === 'PARTICIPATED') {
        rows = rows.filter(r => r.participated);
      }
      return ok(route, {
        items: rows,
        total: rows.length,
        page: 1,
        size: 20,
      });
    });

    await page.route('**/api/admin/invitations', async route => {
      if (route.request().method() !== 'POST') {
        return route.fallback();
      }
      capturedInvitePayload = route.request().postDataJSON() as Record<string, unknown>;
      invitedList = [{ email: 'invited@example.com' }, { email: 'backup@example.com' }];
      const rows = buildRows();
      await ok(route, {
        createdCount: 2,
        resentCount: 0,
        mailEnabled: true,
        invitations: rows,
        failed: [],
      });
    });

    await page.route('**/api/admin/invitations/902/revoke', async route => {
      secondRevoked = true;
      const rows = buildRows();
      await ok(route, rows[1]);
    });

    // 1. HR 打开后台面试邀请管理页，直接填写多个邮箱发送面试邀请邮件
    await page.goto('/admin/invitations');
    await expect(page.getByRole('heading', { name: '面试邀请管理' })).toBeVisible();
    await page.getByTestId('open-send-invite-btn').click();
    await expect(page.getByTestId('send-invite-modal')).toBeVisible();
    await page.getByTestId('invite-emails-input').fill('invited@example.com\nbackup@example.com');
    await expect(page.getByText('已识别 2 个邮箱')).toBeVisible();
    await page.getByTestId('invite-skip-screening').check();
    await page.getByTestId('invite-note').fill('请在周五前完成在线面试');
    await page.getByTestId('confirm-send-invite-btn').click();

    expect(capturedInvitePayload).toMatchObject({
      jobId: 21,
      skipScreening: true,
      note: '请在周五前完成在线面试',
    });
    await expect(page.getByText('新增邀请 2 人')).toBeVisible();
    await expect(page.getByTestId('stat-participated')).toHaveText('0');
    await expect(page.getByTestId('stat-not-applied')).toHaveText('2');
    await expect(page.getByTestId('invite-participation-901')).toContainText('未参加面试');
    await expect(page.getByTestId('invite-participation-901')).toContainText('未参加 · 尚未投递简历');

    // 2. 模拟受邀候选人完成面试后，HR 筛选「已参加面试」可实时看到参面状态与综合得分，并支持撤销其他邀请
    candidateParticipated = true;
    await page.getByTestId('invite-filter-PARTICIPATED').click();
    await expect(page.getByTestId('stat-participated')).toHaveText('1');
    await expect(page.getByTestId('invite-participation-901')).toContainText('已参加面试');
    await expect(page.getByTestId('invite-participation-901')).toContainText('已参加 · 已完成面试');
    await expect(page.getByTestId('invite-participation-901')).toContainText('综合 89 分');
    await expect(page.getByTestId('invite-view-app-901')).toBeVisible();

    await page.getByTestId('invite-filter-ALL').click();
    await page.getByTestId('invite-revoke-902').click();
    await page.getByTestId('confirm-revoke-invite-btn').click();
    await expect(page.getByTestId('invite-participation-902')).toContainText('已撤销邀请');

    // 3. 非受邀邮箱尝试在候选人登录页获取验证码 → 直接被拦截并提示不允许投递简历与参加面试
    await page.route('**/api/public/candidate-auth/send-code', route =>
      route.fulfill({
        json: {
          code: 14017,
          message: '当前邮箱未收到面试邀请，非受邀邮箱不允许投递简历与参加面试',
          data: null,
        },
      }),
    );

    await page.goto('/careers/login');
    await page.getByPlaceholder('name@example.com').fill('stranger@example.com');
    await page.getByRole('button', { name: '获取验证码' }).click();
    await expect(page.getByTestId('candidate-login-error')).toContainText(
      '当前邮箱未收到面试邀请，非受邀邮箱不允许投递简历与参加面试',
    );

    // 4. 仅获其他岗位邀请的候选人访问未受邀岗位详情页 → 显示非受邀拦截横幅且隐藏上传投递表单
    await page.evaluate(() => {
      window.localStorage.setItem('ig_candidate_token', 'cand-jwt-other-job');
      window.localStorage.setItem('ig_candidate_token_expires_at', '2099-12-31T23:59:59.000Z');
      window.localStorage.setItem(
        'ig_candidate_profile',
        JSON.stringify({ id: 109, email: 'only-job-a@example.com', name: '赵同学', phone: null }),
      );
    });
    await page.route('**/api/public/jobs/99', route =>
      ok(route, {
        id: 99,
        title: '核心存储引擎研发工程师',
        department: '基础软件部',
        location: '深圳',
        employmentType: 'FULL_TIME',
        headcount: 1,
        salaryRange: '45K-70K',
        jdText: '负责分布式存储引擎研发。',
        difficulty: 'senior',
        interviewMode: 'VOICE',
        questionCount: 6,
        timeLimitMinutes: 40,
        deadline: null,
        publishedAt: '2026-11-18T08:00:00',
      }),
    );
    await page.route('**/api/candidate/jobs/99/invitation', route =>
      ok(route, {
        inviteOnly: true,
        canApply: false,
        invited: false,
        expired: false,
        revoked: false,
        skipScreening: false,
        expiresAt: null,
        message: '当前邮箱未收到该岗位的面试邀请，非受邀邮箱不允许投递简历与参加面试',
      }),
    );

    await page.goto('/careers/99');
    await expect(page.getByTestId('not-invited-banner')).toContainText('非受邀邮箱不允许投递简历与参加面试');
    await expect(page.getByRole('button', { name: '提交简历' })).toHaveCount(0);
  });

  test('候选人答题前选填 AI 经验与个人特长、粘贴文本实时采集并在 HR 后台展示原文、未通过时展示原因与错题解析', async ({
    page,
  }) => {
    await page.addInitScript(() => {
      window.localStorage.setItem('ig_candidate_token', 'cand-jwt-full-feedback-950');
      window.localStorage.setItem('ig_candidate_token_expires_at', '2099-12-31T23:59:59.000Z');
      window.localStorage.setItem(
        'ig_candidate_profile',
        JSON.stringify({ id: 120, email: 'chen@example.com', name: '陈思远', phone: '13800001111' }),
      );
    });

    let appStage: 'INTERVIEW_PENDING' | 'INTERVIEWING' | 'REJECTED' = 'INTERVIEW_PENDING';
    let writtenStatus: 'IN_PROGRESS' | 'GRADED' | null = null;
    let interviewStarted = false;
    let savedAiExp: 'NONE' | 'TOOL_USER' | 'PROJECT_PRACTICE' | null = null;
    let savedSpecialties: string | null = null;
    const capturedWrittenStartBodies: Array<Record<string, unknown>> = [];
    const capturedInterviewStartBodies: Array<Record<string, unknown>> = [];
    const capturedPasteEvents: Array<Record<string, unknown>> = [];

    const assessmentFeedback = {
      rejectStageLabel: '笔试 / 面试评估未通过',
      summary: '候选人对分布式锁原子释放与 MySQL 隔离级别理解存在明显偏差，未达到岗位通过标准。',
      scoreSummary: '综合得分 48 分（在线笔试 50 分，答对 1/2 题；在线面试 47 分；岗位通过线 70 分）',
      reasons: [
        '笔试填空题对 Redis 原子释放脚本回答错误',
        '面试简答题未说明 Redisson 看门狗定时续期机制',
      ],
      failedWrittenQuestions: [
        {
          index: 1,
          type: 'FILL_BLANK',
          question: '释放 Redis 分布式锁需使用____脚本保证比较与删除原子性',
          options: [],
          category: 'Redis',
          candidateAnswer: ['Shell 脚本'],
          correctAnswers: ['Lua'],
          explanation: 'Redis 服务端单线程原子执行 Lua 脚本，避免判断锁归属后过期误删他人锁。',
          judgeReason: 'Shell 脚本无法在 Redis 服务端原子执行',
        },
      ],
      failedInterviewQuestions: [
        {
          questionIndex: 0,
          category: '分布式协调',
          question: '请详细说明 Redisson 看门狗自动续期原理及客户端宕机后的处理机制？',
          userAnswer: '设置一个很长的过期时间即可',
          score: 47,
          passThreshold: 70,
          feedback: '未回答默认 30s 锁超时、每 10s 后台定时执行 Lua 续期以及宕机后依赖 TTL 自动释放的核心逻辑。',
          referenceAnswer:
            '未显式指定 leaseTime 时默认加锁 30 秒，并启动 WatchDog 每 10 秒通过 Lua 脚本检查若仍持有锁则重置为 30 秒；若客户端宕机停止续期，锁在 TTL 到期后自动释放。',
          keyPoints: ['默认 30s 超时', '每 leaseTime/3 定时 Lua 续期', '宕机自动过期释放'],
        },
      ],
    };

    const buildCandidateApp = () => ({
      id: 950,
      jobId: 30,
      jobTitle: '高级 AI 平台研发工程师',
      department: '智能工程部',
      location: '上海',
      candidateLevel: 'senior',
      aiExperience: savedAiExp,
      specialties: savedSpecialties,
      stage: appStage,
      availableModes: ['TEXT'],
      interviewMode: interviewStarted ? 'TEXT' : null,
      questionCount: 1,
      timeLimitMinutes: 30,
      submittedAt: '2026-11-18T14:00:00',
      inviteExpiresAt: '2026-11-25T14:00:00',
      interviewStartedAt: interviewStarted ? '2026-11-18T14:10:00' : null,
      interviewDeadlineAt: interviewStarted ? '2026-11-18T14:40:00' : null,
      interviewCompletedAt: appStage === 'REJECTED' ? '2026-11-18T14:20:00' : null,
      offlineInterview: null,
      screeningFeedback: null,
      assessmentFeedback: appStage === 'REJECTED' ? assessmentFeedback : null,
    });

    await page.route('**/api/candidate/applications', route => ok(route, [buildCandidateApp()]));
    await page.route('**/api/candidate/applications/950', route => ok(route, buildCandidateApp()));

    await page.route('**/api/candidate/applications/950/interview', route =>
      ok(route, {
        applicationId: 950,
        jobTitle: '高级 AI 平台研发工程师',
        candidateLevel: 'senior',
        aiExperience: savedAiExp,
        specialties: savedSpecialties,
        mode: interviewStarted ? 'TEXT' : null,
        stage: appStage,
        startedAt: interviewStarted ? '2026-11-18T14:10:00' : null,
        deadlineAt: interviewStarted ? '2026-11-18T14:40:00' : null,
        remainingSeconds: interviewStarted ? 1800 : null,
        totalQuestions: interviewStarted ? 1 : 0,
        currentQuestionIndex: 0,
        currentQuestion:
          interviewStarted && appStage === 'INTERVIEWING'
            ? {
                questionIndex: 0,
                question: '请详细说明 Redisson 看门狗自动续期原理及客户端宕机后的处理机制？',
                category: '分布式协调',
                followUp: false,
              }
            : null,
        finished: appStage === 'REJECTED',
        voiceSessionId: null,
        voiceWsPath: null,
        plannedDurationMinutes: null,
        writtenTestEnabled: true,
        writtenTestStatus: writtenStatus,
        writtenQuestionCount: 2,
        writtenTimeLimitMinutes: 15,
      }),
    );

    await page.route('**/api/candidate/applications/950/written-test/start', async route => {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      capturedWrittenStartBodies.push(body);
      savedAiExp = (body.aiExperience as typeof savedAiExp) ?? null;
      savedSpecialties = (body.specialties as string) ?? null;
      writtenStatus = 'IN_PROGRESS';
      await ok(route, {
        applicationId: 950,
        candidateLevel: 'senior',
        aiExperience: savedAiExp,
        specialties: savedSpecialties,
        status: 'IN_PROGRESS',
        totalQuestions: 2,
        questions: [
          {
            index: 0,
            type: 'SINGLE_CHOICE',
            question: 'MySQL InnoDB 默认事务隔离级别是什么？',
            options: ['READ COMMITTED', 'REPEATABLE READ', 'SERIALIZABLE'],
            category: 'MySQL',
          },
          {
            index: 1,
            type: 'FILL_BLANK',
            question: '释放 Redis 分布式锁需使用____脚本保证比较与删除原子性',
            options: [],
            category: 'Redis',
          },
        ],
        answers: {},
        startedAt: '2026-11-18T14:02:00',
        deadlineAt: '2026-11-18T14:17:00',
        remainingSeconds: 900,
        watermarkText: '陈思远 · #950',
        proctorAwayReminder: true,
      });
    });

    await page.route('**/api/candidate/applications/950/written-test/answers', route => ok(route, null));
    await page.route('**/api/candidate/applications/950/written-test/submit', async route => {
      writtenStatus = 'GRADED';
      await ok(route, {
        applicationId: 950,
        candidateLevel: 'senior',
        aiExperience: savedAiExp,
        specialties: savedSpecialties,
        status: 'GRADED',
        totalQuestions: 2,
        questions: [],
        answers: {},
        startedAt: '2026-11-18T14:02:00',
        deadlineAt: '2026-11-18T14:17:00',
        remainingSeconds: null,
        watermarkText: '陈思远 · #950',
        proctorAwayReminder: true,
      });
    });

    await page.route('**/api/candidate/applications/950/interview/start', async route => {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      capturedInterviewStartBodies.push(body);
      savedAiExp = (body.aiExperience as typeof savedAiExp) ?? savedAiExp;
      savedSpecialties = (body.specialties as string) ?? savedSpecialties;
      interviewStarted = true;
      appStage = 'INTERVIEWING';
      await ok(route, {
        applicationId: 950,
        jobTitle: '高级 AI 平台研发工程师',
        candidateLevel: 'senior',
        aiExperience: savedAiExp,
        specialties: savedSpecialties,
        mode: 'TEXT',
        stage: 'INTERVIEWING',
        startedAt: '2026-11-18T14:10:00',
        deadlineAt: '2026-11-18T14:40:00',
        remainingSeconds: 1800,
        totalQuestions: 1,
        currentQuestionIndex: 0,
        currentQuestion: {
          questionIndex: 0,
          question: '请详细说明 Redisson 看门狗自动续期原理及客户端宕机后的处理机制？',
          category: '分布式协调',
          followUp: false,
        },
        finished: false,
        voiceSessionId: null,
        voiceWsPath: null,
        plannedDurationMinutes: null,
        writtenTestEnabled: true,
        writtenTestStatus: 'GRADED',
        writtenQuestionCount: 2,
        writtenTimeLimitMinutes: 15,
      });
    });

    await page.route('**/api/candidate/applications/950/interview/answer', async route => {
      appStage = 'REJECTED';
      await ok(route, {
        finished: true,
        nextQuestion: null,
        currentQuestionIndex: 1,
        totalQuestions: 1,
      });
    });

    await page.route('**/api/candidate/applications/950/proctor-events', async route => {
      const payload = route.request().postDataJSON() as Record<string, unknown>;
      if (payload.type === 'PASTE') {
        capturedPasteEvents.push(payload);
      }
      await ok(route, null);
    });

    // 1. 笔试开考前选填「有 AI / 大模型项目实战经验」与其他个人特长
    await page.goto('/careers/applications/950/interview');
    await expect(page.getByTestId('written-profile-card')).toBeVisible();
    await page.getByTestId('written-profile-ai-PROJECT_PRACTICE').click();
    await page
      .getByTestId('written-profile-specialties')
      .fill('主导过企业级 Spring AI + RAG 知识库问答系统，熟悉 JVM 性能调优');
    await page.getByTestId('start-written-btn').click();
    await page.getByTestId('confirm-start-written-btn').click();

    expect(capturedWrittenStartBodies).toHaveLength(1);
    expect(capturedWrittenStartBodies[0]).toMatchObject({
      candidateLevel: 'senior',
      aiExperience: 'PROJECT_PRACTICE',
      specialties: '主导过企业级 Spring AI + RAG 知识库问答系统，熟悉 JVM 性能调优',
    });

    // 2. 笔试填空题粘贴外部文本，验证上报实际粘贴文本内容
    await page.getByTestId('written-opt-0-B').click();
    const fillInput = page.getByTestId('written-fill-1');
    await fillInput.evaluate((el, text) => {
      const dt = new DataTransfer();
      dt.setData('text/plain', text);
      el.dispatchEvent(new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: dt }));
    }, '粘贴自搜索结果：Shell 脚本释放锁');
    await fillInput.fill('Shell 脚本');
    await page.getByTestId('submit-written-btn').click();
    await page.getByTestId('confirm-submit-written-btn').click();

    // 3. 进入 AI 面试准备页：自动回显已填 AI 经验与个人特长，可继续补充后开考
    await expect(page.getByTestId('written-finished-banner')).toBeVisible();
    await expect(page.getByTestId('interview-profile-ai-PROJECT_PRACTICE')).toHaveAttribute('aria-pressed', 'true');
    await expect(page.getByTestId('interview-profile-specialties')).toHaveValue(
      '主导过企业级 Spring AI + RAG 知识库问答系统，熟悉 JVM 性能调优',
    );
    await page.getByTestId('start-interview-btn').click();
    await page.getByTestId('confirm-start-interview-btn').click();

    expect(capturedInterviewStartBodies[0]).toMatchObject({
      mode: 'TEXT',
      candidateLevel: 'senior',
      aiExperience: 'PROJECT_PRACTICE',
      specialties: '主导过企业级 Spring AI + RAG 知识库问答系统，熟悉 JVM 性能调优',
    });

    // 4. 文字面试作答框粘贴大段内容并提交交卷，校验粘贴事件携带完整 pastedText
    const answerBox = page.getByPlaceholder(/请输入您的回答/);
    await answerBox.evaluate((el, text) => {
      const dt = new DataTransfer();
      dt.setData('text/plain', text);
      el.dispatchEvent(new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: dt }));
    }, '从外部复制粘贴的答案片段：设置一个很长的过期时间即可');
    await answerBox.fill('设置一个很长的过期时间即可');

    expect(capturedPasteEvents).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          type: 'PASTE',
          detail: '笔试填空',
          questionIndex: 1,
          pastedText: '粘贴自搜索结果：Shell 脚本释放锁',
        }),
        expect.objectContaining({
          type: 'PASTE',
          detail: '文字面试作答',
          questionIndex: 0,
          pastedText: '从外部复制粘贴的答案片段：设置一个很长的过期时间即可',
        }),
      ]),
    );

    await page.getByRole('button', { name: '提交并完成面试' }).click();

    // 5. 提交后评估未通过：在完成页直接看到未通过原因 + 笔试错题解析 + 面试未达标题目解析
    await expect(page.getByTestId('interview-rejected-result')).toBeVisible();
    await expect(page.getByTestId('assessment-summary-950')).toContainText(
      '候选人对分布式锁原子释放与 MySQL 隔离级别理解存在明显偏差',
    );
    await expect(page.getByTestId('assessment-score-summary-950')).toContainText('综合得分 48 分');
    await expect(page.getByTestId('failed-written-item-950-1')).toContainText('Lua');
    await expect(page.getByTestId('failed-written-item-950-1')).toContainText(
      'Redis 服务端单线程原子执行 Lua 脚本',
    );
    await expect(page.getByTestId('failed-interview-item-950-0')).toContainText('本题得分：47 分（达标线 70 分）');
    await expect(page.getByTestId('failed-interview-item-950-0')).toContainText(
      '未显式指定 leaseTime 时默认加锁 30 秒',
    );

    // 6. 返回「我的投递」列表：同样能查看 AI 经验徽章、未通过原因及完整题目解析
    await page.getByRole('link', { name: '返回我的投递' }).click();
    await expect(page.getByTestId('my-app-ai-exp-950')).toContainText('AI 经验：有 AI / 大模型项目实战经验');
    await expect(page.getByTestId('assessment-feedback-950')).toBeVisible();
    await expect(page.getByTestId('failed-written-item-950-1')).toBeVisible();
    await expect(page.getByTestId('failed-interview-item-950-0')).toBeVisible();

    // 7. HR 后台查看投递详情：展示候选人 AI 经验与个人特长，并直接展示实际粘贴的文本内容而非次数
    await seedAdminAuth(page, 'ADMIN');
    await page.route('**/api/admin/applications/950', route =>
      ok(route, {
        id: 950,
        status: 'AI_REJECTED',
        candidateId: 120,
        candidateName: '陈思远',
        candidateEmail: 'chen@example.com',
        candidatePhone: '13800001111',
        candidateLevel: 'senior',
        aiExperience: 'PROJECT_PRACTICE',
        specialties: '主导过企业级 Spring AI + RAG 知识库问答系统，熟悉 JVM 性能调优',
        jobId: 30,
        jobTitle: '高级 AI 平台研发工程师',
        jobDifficulty: 'senior',
        aiPassThreshold: 70,
        screeningThreshold: 60,
        resumeId: 450,
        resumeFilename: 'chensiyuan.pdf',
        resumeText: '6 年后端与大模型应用工程经验',
        screeningScore: 84,
        screeningResult: null,
        writtenTest: null,
        interviewMode: 'TEXT',
        interviewSessionId: 'sess-950',
        voiceSessionId: null,
        interviewStartedAt: '2026-11-18T14:10:00',
        interviewCompletedAt: '2026-11-18T14:20:00',
        aiScore: 48,
        aiDecision: 'REJECT',
        aiReview: null,
        taskError: null,
        hrReviewerId: null,
        hrReviewerName: null,
        hrComment: null,
        hrReviewedAt: null,
        proctorCounts: { PASTE: 2, TAB_HIDDEN: 1 },
        proctorEvents: [
          {
            id: 501,
            type: 'PASTE',
            detail: '笔试填空',
            questionIndex: 1,
            chars: 19,
            pastedText: '粘贴自搜索结果：Shell 脚本释放锁',
            occurredAt: '2026-11-18T14:05:00',
          },
          {
            id: 502,
            type: 'PASTE',
            detail: '文字面试作答',
            questionIndex: 0,
            chars: 27,
            pastedText: '从外部复制粘贴的答案片段：设置一个很长的过期时间即可',
            occurredAt: '2026-11-18T14:14:00',
          },
          {
            id: 503,
            type: 'TAB_HIDDEN',
            detail: null,
            durationMs: 18000,
            questionIndex: 0,
            chars: null,
            pastedText: null,
            occurredAt: '2026-11-18T14:13:30',
          },
        ],
        proctorRisk: {
          score: 35,
          level: 'MEDIUM',
          findings: ['存在外部文本粘贴与切屏记录'],
          flaggedQuestions: [0],
        },
        answerTelemetry: [],
        logs: [],
        offlineInterview: null,
        emails: [],
        submittedAt: '2026-11-18T14:00:00',
        inviteExpiresAt: '2026-11-25T14:00:00',
        updatedAt: '2026-11-18T14:20:05',
      }),
    );
    await page.route('**/api/interview/sessions/sess-950/details', route =>
      ok(route, {
        id: 1,
        sessionId: 'sess-950',
        totalQuestions: 1,
        status: 'EVALUATED',
        overallScore: 47,
        overallFeedback: '看门狗机制理解不足',
        createdAt: '2026-11-18T14:10:00',
        completedAt: '2026-11-18T14:20:00',
        strengths: [],
        improvements: ['补充分布式锁续期原理'],
        answers: [],
      }),
    );

    await page.goto('/admin/applications/950');
    await expect(page.getByTestId('candidate-ai-exp-badge')).toContainText('AI 经验：有 AI / 大模型项目实战经验');
    await expect(page.getByTestId('candidate-specialties-card')).toContainText(
      '主导过企业级 Spring AI + RAG 知识库问答系统，熟悉 JVM 性能调优',
    );
    // 后台不再展示「粘贴内容：2 次」，而是直接展示两次实际粘贴的原始文本
    await expect(page.getByText('粘贴内容：2 次')).toHaveCount(0);
    await expect(page.getByText('切换标签页：1 次')).toBeVisible();
    await expect(page.getByTestId('pasted-text-content-501')).toHaveText('粘贴自搜索结果：Shell 脚本释放锁');
    await expect(page.getByTestId('pasted-text-content-502')).toHaveText(
      '从外部复制粘贴的答案片段：设置一个很长的过期时间即可',
    );

    // 切换到「在线面试记录」Tab 同样可直接查看实际粘贴文本对照
    await page.getByRole('button', { name: '在线面试记录' }).click();
    await expect(page.getByTestId('interview-pasted-texts')).toContainText(
      '从外部复制粘贴的答案片段：设置一个很长的过期时间即可',
    );
  });

  test('候选人投递简历时选择偏向前端/后端，后续笔试与面试自动沿用该方向出题且答题时无需再选', async ({ page }) => {
    await page.addInitScript(() => {
      localStorage.setItem('ig_candidate_token', 'cand-jwt-track-960');
      localStorage.setItem(
        'ig_candidate_profile',
        JSON.stringify({ id: 160, email: 'track@example.com', name: '周宁', phone: '13600008888' }),
      );
    });

    let stage: 'SCREENING' | 'INTERVIEW_PENDING' | 'INTERVIEWING' = 'SCREENING';
    let selectedTrack: 'FRONTEND' | 'BACKEND' = 'BACKEND';
    let writtenStatus: 'IN_PROGRESS' | 'GRADED' | null = null;
    let interviewStarted = false;

    await page.route('**/api/public/jobs/35', route =>
      ok(route, {
        id: 35,
        title: '全栈软件研发工程师',
        department: '产品工程部',
        location: '深圳',
        employmentType: 'FULL_TIME',
        headcount: 3,
        salaryRange: '25K-40K',
        jdText: '参与企业级 Web 应用前后端研发与工程化建设。',
        difficulty: 'mid',
        interviewMode: 'BOTH',
        questionCount: 2,
        timeLimitMinutes: 30,
        writtenTestEnabled: true,
        writtenQuestionCount: 1,
        writtenTimeLimitMinutes: 15,
        deadline: '2026-12-31T23:59:59',
        publishedAt: '2026-11-01T10:00:00',
      }),
    );

    await page.route('**/api/candidate/jobs/35/invitation', route =>
      ok(route, {
        inviteOnly: true,
        canApply: true,
        invited: true,
        expired: false,
        revoked: false,
        skipScreening: false,
        expiresAt: '2026-12-31T23:59:59',
        message: '已获本岗位面试邀请',
      }),
    );

    const buildCandidateApp = () => ({
      id: 960,
      jobId: 35,
      jobTitle: '全栈软件研发工程师',
      department: '产品工程部',
      location: '深圳',
      candidateLevel: 'mid',
      candidateTrack: selectedTrack,
      stage,
      availableModes: ['TEXT', 'VOICE'],
      interviewMode: interviewStarted ? 'TEXT' : null,
      questionCount: 2,
      timeLimitMinutes: 30,
      submittedAt: '2026-11-19T10:00:00',
      inviteExpiresAt: '2026-11-26T10:00:00',
      interviewStartedAt: interviewStarted ? '2026-11-19T10:20:00' : null,
      interviewDeadlineAt: interviewStarted ? '2026-11-19T10:50:00' : null,
      interviewCompletedAt: null,
      offlineInterview: null,
    });

    await page.route('**/api/candidate/jobs/35/apply', route => {
      const postBody = route.request().postData() ?? '';
      expect(postBody).toContain('name="candidateTrack"');
      expect(postBody).toContain('FRONTEND');
      selectedTrack = 'FRONTEND';
      stage = 'SCREENING';
      return ok(route, buildCandidateApp());
    });

    await page.route('**/api/candidate/applications', route => ok(route, [buildCandidateApp()]));
    await page.route('**/api/candidate/applications/960', route => ok(route, buildCandidateApp()));
    await page.route('**/api/candidate/applications/960/proctor-events', route => ok(route, null));

    await page.route('**/api/candidate/applications/960/interview', route =>
      ok(route, {
        applicationId: 960,
        jobTitle: '全栈软件研发工程师',
        candidateLevel: 'mid',
        candidateTrack: selectedTrack,
        mode: interviewStarted ? 'TEXT' : null,
        stage: interviewStarted ? 'INTERVIEWING' : 'INTERVIEW_PENDING',
        startedAt: interviewStarted ? '2026-11-19T10:20:00' : null,
        deadlineAt: interviewStarted ? '2026-11-19T10:50:00' : null,
        remainingSeconds: interviewStarted ? 1800 : null,
        totalQuestions: interviewStarted ? 1 : 0,
        currentQuestionIndex: 0,
        currentQuestion: interviewStarted
          ? {
              questionIndex: 0,
              question: '请结合 React Fiber 架构说明并发渲染的调度机制',
              category: 'React 原理',
              followUp: false,
            }
          : null,
        finished: false,
        voiceSessionId: null,
        voiceWsPath: null,
        plannedDurationMinutes: null,
        writtenTestEnabled: true,
        writtenTestStatus: writtenStatus,
        writtenQuestionCount: 1,
        writtenTimeLimitMinutes: 15,
      }),
    );

    await page.route('**/api/candidate/applications/960/written-test/start', route => {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      // 答题开始接口无需额外传 candidateTrack，后端直接读取投递记录中的技术方向
      expect(body.candidateTrack).toBeUndefined();
      writtenStatus = 'IN_PROGRESS';
      return ok(route, {
        applicationId: 960,
        candidateLevel: 'mid',
        candidateTrack: 'FRONTEND',
        status: 'IN_PROGRESS',
        totalQuestions: 1,
        questions: [
          {
            index: 0,
            type: 'SINGLE_CHOICE',
            question: '在浏览器事件循环中，Promise.then 回调属于哪类队列？',
            options: ['宏任务队列', '微任务队列', '渲染帧队列'],
            category: 'JavaScript 与浏览器',
          },
        ],
        answers: {},
        startedAt: '2026-11-19T10:05:00',
        deadlineAt: '2026-11-19T10:20:00',
        remainingSeconds: 900,
        watermarkText: '周宁 · #960',
        proctorAwayReminder: true,
      });
    });

    await page.route('**/api/candidate/applications/960/written-test/answers', route => ok(route, null));

    await page.route('**/api/candidate/applications/960/written-test/submit', route => {
      writtenStatus = 'GRADED';
      return ok(route, {
        applicationId: 960,
        candidateLevel: 'mid',
        candidateTrack: 'FRONTEND',
        status: 'GRADED',
        totalQuestions: 1,
        questions: [],
        answers: {},
        startedAt: '2026-11-19T10:05:00',
        deadlineAt: '2026-11-19T10:20:00',
        remainingSeconds: null,
        watermarkText: '周宁 · #960',
        proctorAwayReminder: true,
      });
    });

    await page.route('**/api/candidate/applications/960/interview/start', route => {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      expect(body.candidateTrack).toBeUndefined();
      interviewStarted = true;
      stage = 'INTERVIEWING';
      return ok(route, {
        applicationId: 960,
        jobTitle: '全栈软件研发工程师',
        candidateLevel: 'mid',
        candidateTrack: 'FRONTEND',
        mode: 'TEXT',
        stage: 'INTERVIEWING',
        startedAt: '2026-11-19T10:20:00',
        deadlineAt: '2026-11-19T10:50:00',
        remainingSeconds: 1800,
        totalQuestions: 1,
        currentQuestionIndex: 0,
        currentQuestion: {
          questionIndex: 0,
          question: '请结合 React Fiber 架构说明并发渲染的调度机制',
          category: 'React 原理',
          followUp: false,
        },
        finished: false,
        voiceSessionId: null,
        voiceWsPath: null,
        plannedDurationMinutes: null,
      });
    });

    // 1. 候选人在岗位详情页投递简历时选择「偏向前端」
    await page.goto('/careers/35');
    await expect(page.getByTestId('apply-track-BACKEND')).toHaveAttribute('aria-pressed', 'true');
    await page.getByTestId('apply-track-FRONTEND').click();
    await expect(page.getByTestId('apply-track-FRONTEND')).toHaveAttribute('aria-pressed', 'true');

    await page.locator('input[type="file"]').setInputFiles({
      name: 'zhouning-fe.pdf',
      mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.4 frontend resume'),
    });
    await page.locator('input[type="checkbox"]').check();
    await page.getByRole('button', { name: '提交简历' }).click();
    await page.getByTestId('confirm-apply-dialog-btn').click();

    // 2. 我的投递页直接展示已选方向徽章「方向：偏向前端」
    await expect(page.getByRole('heading', { name: '我的投递' })).toBeVisible();
    await expect(page.getByTestId('my-app-track-960')).toContainText('方向：偏向前端');

    // 3. 初筛通过后进入在线笔试：展示只读「出题方向：偏向前端（投递时已选定）」，不再出现前后端选择器
    stage = 'INTERVIEW_PENDING';
    await page.getByRole('button', { name: '刷新进度' }).click();
    await page.getByRole('link', { name: '开始在线面试' }).click();
    await expect(page.getByTestId('written-intro-card')).toBeVisible();
    await expect(page.getByTestId('written-intro-track')).toContainText('出题方向：偏向前端（投递时已选定）');
    await expect(page.locator('[data-testid$="-FRONTEND"]')).toHaveCount(0);
    await expect(page.locator('[data-testid$="-BACKEND"]')).toHaveCount(0);

    await page.getByTestId('start-written-btn').click();
    await page.getByTestId('confirm-start-written-btn').click();
    await expect(page.getByTestId('written-active-panel')).toBeVisible();
    await expect(page.getByTestId('written-active-track')).toContainText('方向：偏向前端');
    await page.getByTestId('written-opt-0-B').click();
    await page.getByTestId('submit-written-btn').click();
    await page.getByTestId('confirm-submit-written-btn').click();

    // 4. 笔试交卷进入 AI 面试：同样只读展示「出题方向：偏向前端（投递时已选定）」，无需重复选择
    await expect(page.getByTestId('written-finished-banner')).toBeVisible();
    await expect(page.getByTestId('interview-intro-track')).toContainText('出题方向：偏向前端（投递时已选定）');
    await expect(page.locator('[data-testid$="-FRONTEND"]')).toHaveCount(0);
    await expect(page.locator('[data-testid$="-BACKEND"]')).toHaveCount(0);

    await page.getByTestId('start-interview-btn').click();
    await page.getByTestId('confirm-start-interview-btn').click();
    await expect(page.getByTestId('interview-active-track')).toContainText('方向：偏向前端');
    await expect(page.getByText('请结合 React Fiber 架构说明并发渲染的调度机制')).toBeVisible();

    // 5. HR 后台投递详情展示候选人所选技术方向徽章
    await seedAdminAuth(page, 'ADMIN');
    await page.route('**/api/admin/applications/960', route =>
      ok(route, {
        id: 960,
        status: 'INTERVIEWING',
        candidateId: 160,
        candidateName: '周宁',
        candidateEmail: 'track@example.com',
        candidatePhone: '13600008888',
        candidateLevel: 'mid',
        candidateTrack: 'FRONTEND',
        jobId: 35,
        jobTitle: '全栈软件研发工程师',
        jobDifficulty: 'mid',
        aiPassThreshold: 70,
        screeningThreshold: 60,
        resumeId: 490,
        resumeFilename: 'zhouning-fe.pdf',
        resumeText: '4 年 React / TypeScript 前端工程化研发经验',
        screeningScore: 86,
        screeningResult: null,
        writtenTest: null,
        interviewMode: 'TEXT',
        interviewSessionId: 'sess-960',
        voiceSessionId: null,
        interviewStartedAt: '2026-11-19T10:20:00',
        interviewCompletedAt: null,
        aiScore: null,
        aiDecision: null,
        aiReview: null,
        taskError: null,
        hrReviewerId: null,
        hrReviewerName: null,
        hrComment: null,
        hrReviewedAt: null,
        proctorCounts: {},
        proctorEvents: [],
        proctorRisk: null,
        answerTelemetry: [],
        logs: [],
        offlineInterview: null,
        emails: [],
        submittedAt: '2026-11-19T10:00:00',
        inviteExpiresAt: '2026-11-26T10:00:00',
        updatedAt: '2026-11-19T10:20:05',
      }),
    );

    await page.goto('/admin/applications/960');
    await expect(page.getByTestId('candidate-track-badge')).toContainText('技术方向：偏向前端');
  });

  test('HR 后台批量上传多张简历图片自动识别姓名、邮箱与地址，支持手动补填核对后一键发送邮件邀请', async ({
    page,
  }) => {
    await seedAdminAuth(page, 'HR');

    const pngHeader = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
    let invitedRecipients: Array<{ email: string; candidateName?: string }> = [];
    let capturedInviteBody: Record<string, unknown> | null = null;
    let parseCallMultipartBody = '';

    await page.route('**/api/admin/jobs', route =>
      ok(route, [
        {
          id: 42,
          title: '高级全栈研发工程师',
          department: '核心平台部',
          location: '上海',
          employmentType: 'FULL_TIME',
          headcount: 3,
          salaryRange: '30K-50K',
          jdText: '负责企业级平台研发。',
          status: 'OPEN',
          skillId: 'java-backend',
          difficulty: 'senior',
          interviewMode: 'BOTH',
          questionCount: 5,
          timeLimitMinutes: 30,
          aiPassThreshold: 70,
          screeningEnabled: true,
          screeningThreshold: 60,
          writtenTestEnabled: true,
          writtenQuestionCount: 5,
          writtenTimeLimitMinutes: 20,
          writtenWeight: 40,
          proctorAwayReminder: true,
          deadline: null,
          publishedAt: '2026-11-18T09:00:00',
          createdAt: '2026-11-18T09:00:00',
          updatedAt: '2026-11-18T09:00:00',
        },
      ]),
    );

    const buildInvitationRows = () =>
      invitedRecipients.map((item, idx) => ({
        id: 1201 + idx,
        jobId: 42,
        jobTitle: '高级全栈研发工程师',
        email: item.email,
        candidateName: item.candidateName ?? null,
        status: 'ACTIVE',
        skipScreening: true,
        note: '欢迎投递全栈研发岗位',
        invitedByName: 'HR 张经理',
        invitedAt: '2026-11-19T10:30:00',
        expiresAt: '2026-11-26T10:30:00',
        revokedAt: null,
        sendCount: 1,
        emailStatus: 'SENT',
        emailSentAt: '2026-11-19T10:30:02',
        emailError: null,
        participated: false,
        participationStatus: 'NOT_APPLIED',
        participationDetail: '未参加 · 尚未投递简历',
        applicationId: null,
        applicationStatus: null,
        interviewMode: null,
        screeningScore: null,
        writtenScore: null,
        aiScore: null,
        submittedAt: null,
        interviewStartedAt: null,
        interviewCompletedAt: null,
      }));

    await page.route('**/api/admin/invitations/stats*', route => {
      const rows = buildInvitationRows();
      return ok(route, {
        total: rows.length,
        participated: 0,
        pendingInterview: 0,
        notApplied: rows.length,
        screenRejected: 0,
        expiredOrRevoked: 0,
      });
    });

    await page.route('**/api/admin/invitations?*', route => {
      const rows = buildInvitationRows();
      return ok(route, {
        items: rows,
        total: rows.length,
        page: 1,
        size: 20,
      });
    });

    await page.route('**/api/admin/invitations/parse-resume-images', async route => {
      parseCallMultipartBody = route.request().postData() ?? '';
      await ok(route, {
        totalCount: 3,
        validEmailCount: 2,
        items: [
          {
            filename: 'zhangsan-resume.png',
            recognized: true,
            candidateName: '张三',
            email: 'zhangsan@example.com',
            emailValid: true,
            location: '上海·浦东新区',
            phone: '13800138000',
            error: null,
          },
          {
            filename: 'lisi-resume.jpg',
            recognized: true,
            candidateName: '李四',
            email: 'lisi@tech.cn',
            emailValid: true,
            location: '杭州市滨江区',
            phone: '13911112222',
            error: null,
          },
          {
            filename: 'wangwu-screenshot.png',
            recognized: true,
            candidateName: '王五',
            email: null,
            emailValid: false,
            location: '深圳市南山区',
            phone: null,
            error: '图片中未识别到邮箱地址，可手动补填',
          },
        ],
      });
    });

    await page.route('**/api/admin/invitations', async route => {
      if (route.request().method() !== 'POST') {
        return route.fallback();
      }
      const body = route.request().postDataJSON() as Record<string, unknown>;
      capturedInviteBody = body;
      invitedRecipients = (body.recipients as Array<{ email: string; candidateName?: string }>) ?? [];
      const rows = buildInvitationRows();
      await ok(route, {
        createdCount: rows.length,
        resentCount: 0,
        mailEnabled: true,
        invitations: rows,
        failed: [],
      });
    });

    // 1. 打开面试邀请管理页，点击「批量传图识别邀请」
    await page.goto('/admin/invitations');
    await expect(page.getByRole('heading', { name: '面试邀请管理' })).toBeVisible();
    await page.getByTestId('open-image-invite-btn').click();
    await expect(page.getByTestId('send-invite-modal')).toBeVisible();
    await expect(page.getByTestId('invite-image-dropzone')).toBeVisible();

    // 2. 一次性批量上传 3 张简历图片，验证自动调用后端多模态识别并回填姓名、邮箱与所在地
    await page.getByTestId('invite-image-input').setInputFiles([
      { name: 'zhangsan-resume.png', mimeType: 'image/png', buffer: pngHeader },
      { name: 'lisi-resume.jpg', mimeType: 'image/jpeg', buffer: pngHeader },
      { name: 'wangwu-screenshot.png', mimeType: 'image/png', buffer: pngHeader },
    ]);

    await expect(page.getByTestId('recognized-candidates-table')).toBeVisible();
    expect(parseCallMultipartBody).toContain('zhangsan-resume.png');
    expect(parseCallMultipartBody).toContain('lisi-resume.jpg');
    expect(parseCallMultipartBody).toContain('wangwu-screenshot.png');

    await expect(page.getByTestId('recognized-name-0')).toHaveValue('张三');
    await expect(page.getByTestId('recognized-email-0')).toHaveValue('zhangsan@example.com');
    await expect(page.getByTestId('recognized-location-0')).toContainText('上海·浦东新区');
    await expect(page.getByTestId('recognized-check-0')).toBeChecked();

    await expect(page.getByTestId('recognized-name-1')).toHaveValue('李四');
    await expect(page.getByTestId('recognized-email-1')).toHaveValue('lisi@tech.cn');
    await expect(page.getByTestId('recognized-location-1')).toContainText('杭州市滨江区');
    await expect(page.getByTestId('recognized-check-1')).toBeChecked();

    // 第 3 张截图未识别到邮箱：展示所在地与原因提示，初始不勾选，按钮显示向 2 位候选人发送
    await expect(page.getByTestId('recognized-name-2')).toHaveValue('王五');
    await expect(page.getByTestId('recognized-email-2')).toHaveValue('');
    await expect(page.getByTestId('recognized-location-2')).toContainText('深圳市南山区');
    await expect(page.getByTestId('recognized-check-2')).not.toBeChecked();
    await expect(page.getByTestId('confirm-send-image-invite-btn')).toContainText('向已选 2 位候选人发送邀请');

    // 3. HR 为王五手动补填邮箱，自动勾选第 3 行，随后勾选免初筛并批量发送邀请邮件
    await page.getByTestId('recognized-email-2').fill('wangwu@example.org');
    await expect(page.getByTestId('recognized-check-2')).toBeChecked();
    await expect(page.getByTestId('confirm-send-image-invite-btn')).toContainText('向已选 3 位候选人发送邀请');

    await page.getByTestId('invite-skip-screening').check();
    await page.getByTestId('invite-note').fill('欢迎投递全栈研发岗位');
    await page.getByTestId('confirm-send-image-invite-btn').click();

    expect(capturedInviteBody).toMatchObject({
      jobId: 42,
      skipScreening: true,
      note: '欢迎投递全栈研发岗位',
      recipients: [
        { email: 'zhangsan@example.com', candidateName: '张三' },
        { email: 'lisi@tech.cn', candidateName: '李四' },
        { email: 'wangwu@example.org', candidateName: '王五' },
      ],
    });

    await expect(page.getByText('新增邀请 3 人')).toBeVisible();
    await expect(page.getByTestId('invitation-row-1201')).toContainText('zhangsan@example.com');
    await expect(page.getByTestId('invitation-row-1201')).toContainText('张三');
    await expect(page.getByTestId('invitation-row-1202')).toContainText('lisi@tech.cn');
    await expect(page.getByTestId('invitation-row-1202')).toContainText('李四');
    await expect(page.getByTestId('invitation-row-1203')).toContainText('wangwu@example.org');
    await expect(page.getByTestId('invitation-row-1203')).toContainText('王五');
  });
});


