package interview.guide.modules.recruitment.model;

import jakarta.validation.constraints.NotNull;

public record UpdateApplicationPolicyRequest(
    @NotNull(message = "请指定是否仅限受邀投递") Boolean inviteOnly
) {
}
