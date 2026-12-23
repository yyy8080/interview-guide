-- 仅用于首次邀约的预填，不回写已有面试日程。全公司共用一份配置。
CREATE TABLE offline_interview_settings (
    id BIGINT PRIMARY KEY CHECK (id = 1),
    enabled BOOLEAN NOT NULL,
    slots_json TEXT NOT NULL,
    duration_minutes INTEGER NOT NULL CHECK (duration_minutes BETWEEN 10 AND 480),
    round_number INTEGER NOT NULL CHECK (round_number BETWEEN 1 AND 20),
    location VARCHAR(512) NOT NULL,
    interviewer VARCHAR(255),
    notes VARCHAR(2000),
    updated_by BIGINT,
    updated_at TIMESTAMP NOT NULL
);
