-- 后台首次保存前沿用 APP_RECRUITMENT_INVITE_ONLY，保留已有部署的准入策略。
CREATE TABLE IF NOT EXISTS recruitment_settings (
    id BIGINT PRIMARY KEY CHECK (id = 1),
    invite_only BOOLEAN,
    updated_by BIGINT,
    updated_at TIMESTAMP
);

INSERT INTO recruitment_settings (id) VALUES (1) ON CONFLICT (id) DO NOTHING;
