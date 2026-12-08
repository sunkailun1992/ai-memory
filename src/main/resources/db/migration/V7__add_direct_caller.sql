-- 服务身份第三期：召回时记两个调用方。caller 改记发起方（事务令牌的 req_wl，没有令牌时同直接调用方），
-- 新列 direct_caller 记直接调用方（mTLS 对端证书的服务身份）；两者都不再取请求体。
-- 只加可空列，不删列、不改已有数据；已有行的直接调用方未知，保持为空。

-- 召回之外的操作（候选、治理、短期记忆）写事件时 caller 照旧取请求，列注释按两种情况写。

-- AI 记忆审计事件。
ALTER TABLE ai_memory_event ADD COLUMN direct_caller varchar(64) COLLATE fleet_general_ci;
COMMENT ON COLUMN ai_memory_event.direct_caller IS '直接调用方服务名（mTLS 身份）；召回之外的操作为空';
COMMENT ON COLUMN ai_memory_event.caller IS '调用方；召回记发起方（事务令牌的 req_wl，没有令牌时同直接调用方）';

-- AI 记忆召回评估记录。
ALTER TABLE ai_memory_retrieval_eval ADD COLUMN direct_caller varchar(64) COLLATE fleet_general_ci;
COMMENT ON COLUMN ai_memory_retrieval_eval.direct_caller IS '直接调用方服务名（mTLS 身份）';
COMMENT ON COLUMN ai_memory_retrieval_eval.caller IS '发起方服务名（事务令牌的 req_wl，没有令牌时同直接调用方）';
