package com.kellen.memory.service.policy;

import com.kellen.memory.service.MemoryCallContext;
import com.kellen.rpc.memory.MemoryCandidateRpcRequest;
import com.kellen.rpc.memory.MemoryGovernanceRpcRequest;
import com.kellen.rpc.memory.MemoryRetrievalRpcRequest;
import com.kellen.rpc.memory.MemoryShortMessageRpcRequest;
import com.kellen.rpc.memory.MemoryShortSummaryRpcRequest;
import com.kellen.rpc.memory.MemoryVectorRebuildRpcRequest;
import com.kellen.security.txn.UserContextGuard;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 记忆访问授权和租户隔离策略。
 */
@Component
public class MemoryAuthorizationPolicy {

    private final MemoryTextPolicy textPolicy;

    private final UserContextGuard guard;

    public MemoryAuthorizationPolicy(MemoryTextPolicy textPolicy, UserContextGuard guard) {
        this.textPolicy = textPolicy;
        this.guard = guard;
    }

    public void assertCanWriteCandidate(MemoryCandidateRpcRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        requirePatientScope(request.getPatientId(), request.getSourceTenantId());
        textPolicy.required(request.getCaller(), "caller");
        textPolicy.required(request.getMemoryType(), "memoryType");
        textPolicy.required(request.getMemoryKey(), "memoryKey");
        textPolicy.required(request.getContent(), "content");
    }

    public void assertCanAppendShortMessage(MemoryShortMessageRpcRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        textPolicy.required(request.getConversationId(), "conversationId");
        textPolicy.required(request.getCaller(), "caller");
        textPolicy.required(request.getMessageRole(), "messageRole");
        textPolicy.required(request.getContent(), "content");
    }

    public void assertCanUpsertSummary(MemoryShortSummaryRpcRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        textPolicy.required(request.getConversationId(), "conversationId");
        textPolicy.required(request.getCaller(), "caller");
        textPolicy.required(request.getSummaryText(), "summaryText");
    }

    /**
     * 召回前的核对。调用方取自传输层验过的身份，请求体的 {@code caller} 不再必填也不读；带了事务令牌时，请求里的用户与租户
     * 须与令牌一致，不一致按用户上下文模式处置（strict 拒绝，permissive 只记“本该拒绝”）。没有令牌时没有验过的用户可比，不核。
     *
     * @param request 召回请求
     * @param call    调用方与验过的用户，不为空
     */
    public void assertCanRetrieve(MemoryRetrievalRpcRequest request, MemoryCallContext call) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        if (call.hasVerifiedUser()) {
            guard.check("user_mismatch", call.verifiedUserId().equals(request.getUserId()));
            guard.check("tenant_mismatch", Objects.equals(call.verifiedTenantId(), request.getTenantId()));
        }
        requirePatientScope(request.getPatientId(), request.getSourceTenantId());
        textPolicy.required(request.getPurpose(), "purpose");
    }

    public void assertCanGovern(MemoryGovernanceRpcRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        requirePatientScope(request.getPatientId(), request.getSourceTenantId());
        textPolicy.required(request.getCaller(), "caller");
        textPolicy.required(request.getOperation(), "operation");
    }

    public void assertCanRebuild(MemoryVectorRebuildRpcRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        textPolicy.required(request.getCaller(), "caller");
    }

    private void requirePatientScope(String patientId, String sourceTenantId) {
        textPolicy.required(patientId, "patientId");
        textPolicy.required(sourceTenantId, "sourceTenantId");
    }
}
