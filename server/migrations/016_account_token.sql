-- 参考 DDL（运行时由 Exposed SchemaUtils.create 建表 + Migrations.backfillAccountTokens 幂等回填）
-- 多设备登录（2026-12-04）：一次邮箱验证登录签发一条设备级 token，同账号多设备互不踢出；
-- 额度仍按账号共享（account.llm_calls_used），本表只承载「设备 → 账号」的鉴权映射。
CREATE TABLE IF NOT EXISTS account_token (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    account_id INTEGER NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    token_plain VARCHAR(128) DEFAULT '' NOT NULL,
    device_id VARCHAR(128) DEFAULT '' NOT NULL,
    platform VARCHAR(16) NULL,
    created_at BIGINT NOT NULL,
    last_seen_at BIGINT NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS account_token_token_hash ON account_token (token_hash);
CREATE INDEX IF NOT EXISTS account_token_account_id ON account_token (account_id);

-- 存量迁移：把 account 单槽 token 落成每账号一条 token 记录，老客户端无感（运行时幂等回填同语义）
INSERT INTO account_token (account_id, token_hash, token_plain, device_id, platform, created_at, last_seen_at)
SELECT a.id, a.token_hash, a.token_plain, '', a.last_platform, a.created_at, a.created_at
FROM account a
WHERE a.token_hash <> ''
  AND NOT EXISTS (SELECT 1 FROM account_token t WHERE t.token_hash = a.token_hash);
