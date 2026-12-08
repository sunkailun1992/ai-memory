package com.kellen.memory.rpc;

import com.kellen.memory.controller.MemoryController;
import com.kellen.memory.entity.MemoryEventEntity;
import com.kellen.memory.entity.MemoryRetrievalEvalEntity;
import com.kellen.memory.mapper.MemoryLongFactMapper;
import com.kellen.memory.mapper.MemoryRetrievalEvalMapper;
import com.kellen.memory.mapper.MemoryShortMessageMapper;
import com.kellen.memory.mapper.MemoryShortSummaryMapper;
import com.kellen.memory.service.MemoryCandidateService;
import com.kellen.memory.service.MemoryEventService;
import com.kellen.memory.service.MemoryGovernanceService;
import com.kellen.memory.service.MemoryShortMemoryService;
import com.kellen.memory.service.impl.DefaultMemoryRetrievalService;
import com.kellen.memory.service.policy.MemoryAuthorizationPolicy;
import com.kellen.memory.service.policy.MemoryMaskingPolicy;
import com.kellen.memory.service.policy.MemoryRetrievalPolicy;
import com.kellen.memory.service.policy.MemoryTextPolicy;
import com.kellen.memory.support.UserContextTestModes;
import com.kellen.rpc.memory.MemoryRetrievalRpcRequest;
import com.kellen.security.http.servlet.HttpCallerIdentity;
import com.kellen.security.identity.SpiffeId;
import com.kellen.security.rpc.RpcCallerContext;
import com.kellen.security.txn.TxnTokenContext;
import com.kellen.security.txn.TxnTokens;
import com.kellen.security.txn.UserContextGuard;
import com.kellen.security.txn.UserContextRejectedException;
import com.kellen.security.txn.VerifiedTxnToken;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 召回的调用方记录与用户、租户核对（设计测试 7）：发起方取事务令牌的 {@code req_wl}，直接调用方取 mTLS 身份，请求体的 {@code caller} 不读；
 * 有令牌时请求里的用户、租户须与令牌一致，按用户上下文模式处置。服务身份过滤器与提供方过滤器在线程上绑定的上下文由测试按它们的样子绑定
 * （过滤器本身在 utils 里测），记录用的 Mapper 与事件服务是替身。
 */
class MemoryRetrievalCallerAuditTest {

    private static final String TRUST_DOMAIN = "github-dev";

    private static final Instant EXPIRES_AT = Instant.parse("2026-01-01T00:05:00Z");

    private final MemoryLongFactMapper facts = mock(MemoryLongFactMapper.class);

    private final MemoryRetrievalEvalMapper evaluations = mock(MemoryRetrievalEvalMapper.class);

    private final MemoryEventService events = mock(MemoryEventService.class);

    private SimpleMeterRegistry registry;

    @BeforeEach
    void metrics() {
        registry = new SimpleMeterRegistry();
        Metrics.globalRegistry.add(registry);
    }

    @AfterEach
    void removeMetrics() {
        Metrics.globalRegistry.remove(registry);
    }

    @Test
    void requestUserOrTenantDifferentFromTheTokenIsRejected() {
        try (RpcCallerContext.Scope caller = caller("ai-agent"); TxnTokenContext.Scope token = token("ai", "u1", "tenant-a")) {
            MemoryRetrievalRpcServiceImpl strict = rpc("strict");
            assertThatThrownBy(() -> strict.retrieve(request("u2", "tenant-a")))
                    .isInstanceOf(UserContextRejectedException.class).hasMessage("user_mismatch");
            assertThatThrownBy(() -> strict.retrieve(request("u1", "tenant-b")))
                    .isInstanceOf(UserContextRejectedException.class).hasMessage("tenant_mismatch");
            // 拒绝时不读记忆、不写审计与评估
            verifyNoInteractions(facts, events, evaluations);

            assertThat(rpc("permissive").retrieve(request("u2", "tenant-b")).isEnabled()).isTrue();
            verify(evaluations).save(any(MemoryRetrievalEvalEntity.class));
        }
        assertThat(decisions("rejected", "user_mismatch")).isEqualTo(1.0);
        assertThat(decisions("rejected", "tenant_mismatch")).isEqualTo(1.0);
        assertThat(decisions("would_reject", "user_mismatch")).isEqualTo(1.0);
        assertThat(decisions("would_reject", "tenant_mismatch")).isEqualTo(1.0);
    }

    @Test
    void auditRecordsTheInitiatorAndTheDirectCaller() {
        try (RpcCallerContext.Scope caller = caller("ai-agent"); TxnTokenContext.Scope token = token("ai", "u1", "tenant-a")) {
            rpc("strict").retrieve(request("u1", "tenant-a"));
        }
        assertRecorded("ai", "ai-agent");
    }

    @Test
    void bodyCallerIsIgnored() {
        MemoryRetrievalRpcRequest request = request("u1", "tenant-a");
        request.setCaller("report");
        try (RpcCallerContext.Scope caller = caller("ai-agent"); TxnTokenContext.Scope token = token("ai", "u1", "tenant-a")) {
            rpc("strict").retrieve(request);
        }
        assertRecorded("ai", "ai-agent");
    }

    @Test
    void withoutATokenTheInitiatorIsTheDirectCaller() {
        // 请求体不带 caller：不再必填
        try (RpcCallerContext.Scope caller = caller("ai-agent")) {
            rpc("off").retrieve(request("u1", "tenant-a"));
        }
        assertRecorded("ai-agent", "ai-agent");
    }

    @Test
    void withoutATokenTheRequestUserAndTenantAreNotChecked() {
        // permissive 下没带令牌（提供方过滤器已记“本该拒绝”、照常执行）：没有验过的用户可比，不核、不拒
        try (RpcCallerContext.Scope caller = caller("ai-agent")) {
            assertThat(rpc("permissive").retrieve(request("someone-else", "tenant-x")).isEnabled()).isTrue();
        }
        assertThat(registry.find("fleet.user.context.decisions").counters()).isEmpty();
        assertRecorded("ai-agent", "ai-agent");
    }

    @Test
    void httpRetrievalRecordsThePeerIdentityOfTheHttpCaller() {
        // 经网关的 HTTP 召回：直接调用方取 HTTP mTLS 身份（网关转发带证书），没有事务令牌，发起方同直接调用方；请求体的 caller 不读
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.setAttribute(HttpCallerIdentity.class.getName(), SpiffeId.forService(TRUST_DOMAIN, "gateway"));
        MemoryRetrievalRpcRequest request = request("u1", "tenant-a");
        request.setCaller("report");
        controller("strict").retrieve(request, http);
        assertRecorded("gateway", "gateway");
    }

    @Test
    void aWorkloadThatIsNotAServiceIsRecordedByItsFullIdentity() {
        // permissive 的服务身份链路可能放进路径不止一段的身份：记完整身份，不因取不到服务名而让召回失败
        try (RpcCallerContext.Scope caller = RpcCallerContext.enter(new SpiffeId(TRUST_DOMAIN, "/ns/tools/sa/batch"))) {
            rpc("off").retrieve(request("u1", "tenant-a"));
        }
        assertRecorded("spiffe://github-dev/ns/tools/sa/batch", "spiffe://github-dev/ns/tools/sa/batch");
    }

    private MemoryRetrievalRpcServiceImpl rpc(String mode) {
        return new MemoryRetrievalRpcServiceImpl(service(mode));
    }

    private MemoryController controller(String mode) {
        return new MemoryController(mock(MemoryShortMemoryService.class), mock(MemoryCandidateService.class), service(mode),
                mock(MemoryGovernanceService.class));
    }

    private DefaultMemoryRetrievalService service(String mode) {
        MemoryTextPolicy text = new MemoryTextPolicy();
        return new DefaultMemoryRetrievalService(mock(MemoryShortSummaryMapper.class), mock(MemoryShortMessageMapper.class), facts,
                evaluations, new MemoryAuthorizationPolicy(text, new UserContextGuard(UserContextTestModes.of(mode))),
                new MemoryRetrievalPolicy(text), new MemoryMaskingPolicy(), text, events);
    }

    private void assertRecorded(String initiator, String directCaller) {
        ArgumentCaptor<MemoryEventEntity> event = ArgumentCaptor.forClass(MemoryEventEntity.class);
        verify(events).record(event.capture());
        assertThat(event.getValue().getCaller()).isEqualTo(initiator);
        assertThat(event.getValue().getDirectCaller()).isEqualTo(directCaller);
        ArgumentCaptor<MemoryRetrievalEvalEntity> eval = ArgumentCaptor.forClass(MemoryRetrievalEvalEntity.class);
        verify(evaluations).save(eval.capture());
        assertThat(eval.getValue().getCaller()).isEqualTo(initiator);
        assertThat(eval.getValue().getDirectCaller()).isEqualTo(directCaller);
    }

    private double decisions(String result, String reason) {
        Counter counter = registry.find("fleet.user.context.decisions")
                .tags("link", "rpc", "side", "provider", "result", result, "reason", reason).counter();
        return counter == null ? 0 : counter.count();
    }

    private static RpcCallerContext.Scope caller(String service) {
        return RpcCallerContext.enter(SpiffeId.forService(TRUST_DOMAIN, service));
    }

    private static TxnTokenContext.Scope token(String requester, String userId, String tenantId) {
        return TxnTokenContext.bind(new VerifiedTxnToken("txn-fixture", userId, tenantId, "idp-fixture", Set.of(TxnTokens.SCOPE_RPC),
                SpiffeId.forService(TRUST_DOMAIN, requester), EXPIRES_AT, "synthetic-compact"));
    }

    private static MemoryRetrievalRpcRequest request(String userId, String tenantId) {
        MemoryRetrievalRpcRequest request = new MemoryRetrievalRpcRequest();
        request.setUserId(userId);
        request.setTenantId(tenantId);
        request.setPatientId("patient-fixture");
        request.setSourceTenantId("source-fixture");
        request.setPurpose("test-retrieval");
        return request;
    }
}
