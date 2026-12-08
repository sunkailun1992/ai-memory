package com.kellen.memory.rpc;

import com.kellen.memory.service.MemoryCallContext;
import com.kellen.memory.service.MemoryRetrievalService;
import com.kellen.rpc.memory.MemoryRetrievalRpcDTO;
import com.kellen.rpc.memory.MemoryRetrievalRpcRequest;
import com.kellen.rpc.memory.MemoryRetrievalRpcService;
import com.kellen.security.rpc.RpcCallerContext;
import com.kellen.security.txn.TxnTokenContext;
import org.apache.dubbo.config.annotation.DubboService;
import org.apache.dubbo.config.annotation.Method;

/**
 * AI 记忆召回 RPC Provider。
 *
 * <p>{@code retrieve} 声明为幂等（{@code idempotent}）：它不改记忆本身，每次执行只写一条审计事件与一条检索评估记录。
 * 这两条是执行记录，不是业务状态；RFC 9110 §9.2.2 写明服务端可以为每个幂等请求单独记日志，不影响方法的幂等。
 * 重试多出的记录如实反映又执行了一次，调用方传了 traceId 时两次记录带同一个。照常声明由维护者 2026-11-24 09:03 定，
 * 见 kellen-workspace 的 Dubbo 调用端统一重试设计稿「幂等声明」。utils 2.1.1 起的 Dubbo 调用端统一重试据此在请求发出后的
 * 连接类失败时重试它。</p>
 *
 * <p>调用方取提供方过滤器验过并绑定在线程上的身份（服务身份第三期）：发起方是事务令牌的 {@code req_wl}，直接调用方是 mTLS
 * 对端证书的服务身份；请求体的 {@code caller} 不读。带了令牌时请求里的用户与租户须与令牌一致，见
 * {@link com.kellen.memory.service.policy.MemoryAuthorizationPolicy#assertCanRetrieve}。</p>
 */
@DubboService(methods = @Method(name = "retrieve", parameters = {"idempotent", "true"}))
public class MemoryRetrievalRpcServiceImpl implements MemoryRetrievalRpcService {

    private final MemoryRetrievalService memoryRetrievalService;

    public MemoryRetrievalRpcServiceImpl(MemoryRetrievalService memoryRetrievalService) {
        this.memoryRetrievalService = memoryRetrievalService;
    }

    @Override
    public MemoryRetrievalRpcDTO retrieve(MemoryRetrievalRpcRequest request) {
        return memoryRetrievalService.retrieve(request, MemoryCallContext.of(TxnTokenContext.current(), RpcCallerContext.current()));
    }
}
