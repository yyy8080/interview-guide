package interview.guide.modules.mail.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum WeComNoticeKind {
  APPLICATION("收到新简历"),
  RESUBMISSION("候选人重新提交了简历"),
  INTERVIEW_FINISHED("候选人已完成在线面试"),
  OFFLINE_CONFIRMED("候选人已确认线下面试"),
  RESCHEDULE_REQUESTED("候选人申请改期"),
  MAIL_REPLY("收到候选人的邮件回复");

  private final String title;
}
