package interview.guide.modules.recruitment.model;

/** 公开投递策略，不包含后台操作人等内部信息。 */
public record ApplicationPolicyDTO(boolean inviteOnly) {
}
