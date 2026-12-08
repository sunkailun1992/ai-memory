package com.kellen.memory.service;

import com.kellen.security.identity.SpiffeId;
import com.kellen.security.txn.VerifiedTxnToken;

import java.util.Optional;

/**
 * 一次记忆召回的调用方与验过的用户（服务身份第三期）。都取自传输层验过的身份，不取请求体：发起方是事务令牌的
 * {@code req_wl}（没有令牌时同直接调用方），直接调用方是 mTLS 对端证书的身份。身份按服务名记；路径不是恰好一段的身份
 * 不是本集群的服务（permissive 下可能放进来），记完整 SPIFFE ID，不因取不到服务名让召回失败。
 *
 * @param initiator        发起方；传输层没有给出身份时为空
 * @param directCaller     直接调用方；传输层没有给出身份时为空
 * @param verifiedUserId   事务令牌的用户；没有令牌时为空
 * @param verifiedTenantId 事务令牌的租户；没有令牌时为空
 */
public record MemoryCallContext(String initiator, String directCaller, String verifiedUserId, String verifiedTenantId) {

    /**
     * 按验过的事务令牌与直接调用方的身份建立。
     *
     * @param token        提供方过滤器验过并绑定的事务令牌；HTTP 入口没有
     * @param directCaller 直接调用方的身份：RPC 取 mTLS 对端，HTTP 取 HTTP mTLS 对端
     * @return 调用上下文
     */
    public static MemoryCallContext of(Optional<VerifiedTxnToken> token, Optional<SpiffeId> directCaller) {
        String direct = directCaller.map(MemoryCallContext::workload).orElse(null);
        return token.map(verified -> new MemoryCallContext(workload(verified.requestingWorkload()), direct, verified.userId(),
                        verified.tenantId()))
                .orElseGet(() -> new MemoryCallContext(direct, direct, null, null));
    }

    /**
     * 有没有验过的事务令牌：有才核对请求里的用户与租户。
     *
     * @return 有验过的用户时为 {@code true}
     */
    public boolean hasVerifiedUser() {
        return verifiedUserId != null;
    }

    private static String workload(SpiffeId id) {
        if (id == null) {
            return null;
        }
        try {
            return id.serviceName();
        } catch (IllegalStateException notAService) {
            return id.toString();
        }
    }
}
