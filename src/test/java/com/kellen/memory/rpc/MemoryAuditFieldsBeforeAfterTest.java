package com.kellen.memory.rpc;

import com.kellen.memory.service.impl.DefaultMemoryEventService;
import com.kellen.memory.service.impl.DefaultMemoryRetrievalService;
import com.kellen.memory.service.policy.MemoryAuthorizationPolicy;
import com.kellen.memory.service.policy.MemoryMaskingPolicy;
import com.kellen.memory.service.policy.MemoryRetrievalPolicy;
import com.kellen.memory.service.policy.MemoryTextPolicy;
import com.kellen.memory.support.MemoryH2TestConfiguration;
import com.kellen.memory.support.UserContextTestModes;
import com.kellen.rpc.memory.MemoryRetrievalItemRpcDTO;
import com.kellen.rpc.memory.MemoryRetrievalRpcDTO;
import com.kellen.rpc.memory.MemoryRetrievalRpcRequest;
import com.kellen.security.SecurityUser;
import com.kellen.security.UserContextHolder;
import com.kellen.security.identity.SpiffeId;
import com.kellen.security.rpc.RpcCallerContext;
import com.kellen.security.txn.TxnTokenContext;
import com.kellen.security.txn.TxnTokens;
import com.kellen.security.txn.UserContextGuard;
import com.kellen.security.txn.VerifiedTxnToken;
import com.kellen.utils.context.TenantContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 召回的前后对比（设计测试 6）：第三期起提供方过滤器按事务令牌把调用方的用户上下文与令牌的租户绑到线程上（之前提供方线程上只有附件带来的
 * 租户与 mTLS 给出的直接调用方）。逐个覆盖召回涉及的查询与写入：
 * <ul>
 *   <li>写 {@code ai_memory_event}、{@code ai_memory_retrieval_eval}：之前 {@code create_by}、{@code update_by}、{@code create_dept} 为空，
 *   之后填真实用户与部门；{@code caller} 之前是直接调用方，之后是发起方，{@code direct_caller} 前后都是直接调用方。</li>
 *   <li>读长期事实、会话摘要与会话窗口：只受租户插件约束（数据权限只过滤线上 {@code security-auth.yaml} 列出的认证表），附件租户与令牌
 *   租户相同时前后读到的行一样；另一个租户的同一患者、同一会话读不到。</li>
 * </ul>
 * 真实 Mapper、租户插件、数据权限插件与审计字段自动填充跑在 H2（PostgreSQL 模式）上，配置与线上 {@code security-auth.yaml} 相同。
 */
@SpringBootTest(classes = MemoryAuditFieldsBeforeAfterTest.Config.class, properties = {
        "spring.config.name=ai-memory-audit-isolated", "spring.cloud.nacos.config.enabled=false",
        "spring.cloud.nacos.discovery.enabled=false", "spring.cloud.nacos.config.import-check.enabled=false",
        "tenant.enabled=true", "tenant.ignore-without-tenant=false",
        "security.data-permission.enabled=true",
        "security.data-permission.table-rules.auth_user.user-column=id",
        "security.data-permission.table-rules.auth_user.dept-column=dept_id",
        "security.data-permission.table-rules.auth_dept.user-column=owner_user_id",
        "security.data-permission.table-rules.auth_dept.dept-column=id",
        "security.data-permission.table-rules.auth_role.user-column=owner_user_id",
        "security.data-permission.table-rules.auth_role.dept-column=dept_id"})
class MemoryAuditFieldsBeforeAfterTest {

    private static final String TRUST_DOMAIN = "github-dev";

    private static final String TENANT = "tenant-a";

    private static final String OTHER_TENANT = "tenant-b";

    private static final String USER = "u1";

    private static final String DEPT = "dept-a";

    private static final String PATIENT = "patient-fixture";

    private static final String SOURCE = "source-fixture";

    private static final String CONVERSATION = "conversation-fixture";

    @Autowired
    private MemoryRetrievalRpcServiceImpl retrieval;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void fixture() {
        MemoryH2TestConfiguration.recreateTables(dataSource);
        jdbc = new JdbcTemplate(dataSource);
        fact("fact-a1", TENANT, "2026-01-01T08:00:00");
        fact("fact-a2", TENANT, "2026-01-02T08:00:00");
        fact("fact-b1", OTHER_TENANT, "2026-01-03T08:00:00");
        jdbc.update("INSERT INTO ai_memory_short_summary (id, tenant_id, conversation_id, summary_text) VALUES (?, ?, ?, ?)",
                "summary-a", TENANT, CONVERSATION, "tenant-a summary");
        jdbc.update("INSERT INTO ai_memory_short_summary (id, tenant_id, conversation_id, summary_text) VALUES (?, ?, ?, ?)",
                "summary-b", OTHER_TENANT, CONVERSATION, "tenant-b summary");
        message("message-a1", TENANT, "tenant-a message");
        message("message-b1", OTHER_TENANT, "tenant-b message");
    }

    @AfterEach
    void clear() {
        UserContextHolder.clear();
        TenantContextHolder.clear();
    }

    @Test
    void eventAndEvalRowsGetTheRealUserOnceAUserContextIsBound() {
        before("trace-before");
        after("trace-after");
        for (String table : List.of("ai_memory_event", "ai_memory_retrieval_eval")) {
            Map<String, Object> before = row(table, "trace-before");
            Map<String, Object> after = row(table, "trace-after");
            // 之前：提供方线程上没有用户上下文，审计字段为空；之后：提供方过滤器写入的用户与部门
            assertThat(before.get("create_by")).as(table).isNull();
            assertThat(before.get("update_by")).as(table).isNull();
            assertThat(before.get("create_dept")).as(table).isNull();
            assertThat(after.get("create_by")).as(table).isEqualTo(USER);
            assertThat(after.get("update_by")).as(table).isEqualTo(USER);
            assertThat(after.get("create_dept")).as(table).isEqualTo(DEPT);
            // 行的租户前后都是请求里的租户（之后它须等于令牌租户，不同就被拒）
            assertThat(before.get("tenant_id")).as(table).isEqualTo(TENANT);
            assertThat(after.get("tenant_id")).as(table).isEqualTo(TENANT);
            // 调用方：之前没有令牌，发起方即直接调用方；之后发起方取令牌的 req_wl
            assertThat(before.get("caller")).as(table).isEqualTo("ai-agent");
            assertThat(before.get("direct_caller")).as(table).isEqualTo("ai-agent");
            assertThat(after.get("caller")).as(table).isEqualTo("ai");
            assertThat(after.get("direct_caller")).as(table).isEqualTo("ai-agent");
        }
    }

    @Test
    void retrievalReturnsTheSameRowsWithTheTokenTenant() {
        MemoryRetrievalRpcDTO before = before("trace-before");
        MemoryRetrievalRpcDTO after = after("trace-after");
        assertThat(memoryIds(before)).containsExactly("fact-a2", "fact-a1");
        assertThat(memoryIds(after)).isEqualTo(memoryIds(before));
        assertThat(after.getHitSources()).isEqualTo(before.getHitSources())
                .containsExactly("MYSQL_SHORT_SUMMARY", "MYSQL_SHORT_WINDOW", "MYSQL_LONG_MEMORY");
        assertThat(after.getContext()).isEqualTo(before.getContext())
                .contains("tenant-a summary", "tenant-a message").doesNotContain("tenant-b");
    }

    /**
     * 第三期之前提供方线程上的样子：租户来自附件（上下文传递过滤器写入），直接调用方来自 mTLS，没有用户上下文与事务令牌。
     */
    private MemoryRetrievalRpcDTO before(String traceId) {
        TenantContextHolder.setTenantId(TENANT);
        try (RpcCallerContext.Scope caller = caller()) {
            return retrieval.retrieve(request(traceId));
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 提供方过滤器核对通过之后：绑定事务令牌，写入用户上下文，租户写令牌租户（与附件里的相同，不同就在过滤器里被拒）。
     */
    private MemoryRetrievalRpcDTO after(String traceId) {
        TenantContextHolder.setTenantId(TENANT);
        UserContextHolder.set(user());
        try (RpcCallerContext.Scope caller = caller(); TxnTokenContext.Scope token = TxnTokenContext.bind(token())) {
            return retrieval.retrieve(request(traceId));
        } finally {
            UserContextHolder.clear();
            TenantContextHolder.clear();
        }
    }

    private Map<String, Object> row(String table, String traceId) {
        return jdbc.queryForMap("SELECT create_by, update_by, create_dept, tenant_id, caller, direct_caller FROM " + table
                + " WHERE trace_id = ?", traceId);
    }

    private void fact(String id, String tenantId, String occurredAt) {
        jdbc.update("INSERT INTO ai_memory_long_fact (id, tenant_id, patient_id, source_tenant_id, memory_type, memory_key, title, content,"
                        + " occurred_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, tenantId, PATIENT, SOURCE, "FIXTURE", id, tenantId + " title " + id, tenantId + " content " + id,
                Timestamp.valueOf(LocalDateTime.parse(occurredAt)));
    }

    private void message(String id, String tenantId, String content) {
        jdbc.update("INSERT INTO ai_memory_short_message (id, tenant_id, conversation_id, caller, message_role, content) VALUES (?, ?, ?, ?, ?, ?)",
                id, tenantId, CONVERSATION, "ai", "user", content);
    }

    private static List<String> memoryIds(MemoryRetrievalRpcDTO result) {
        return result.getItems().stream().map(MemoryRetrievalItemRpcDTO::getMemoryId).toList();
    }

    private static RpcCallerContext.Scope caller() {
        return RpcCallerContext.enter(SpiffeId.forService(TRUST_DOMAIN, "ai-agent"));
    }

    private static VerifiedTxnToken token() {
        return new VerifiedTxnToken("txn-fixture", USER, TENANT, "idp-fixture", Set.of(TxnTokens.SCOPE_RPC),
                SpiffeId.forService(TRUST_DOMAIN, "ai"), Instant.parse("2026-01-01T00:05:00Z"), "synthetic-compact");
    }

    private static SecurityUser user() {
        // 本人数据范围：数据权限若作用到记忆表，别人创建的记忆就读不到，前后对比会不同
        return SecurityUser.builder().userId(USER).username(USER).tenantId(TENANT).deptId(DEPT).dataScope("SELF")
                .dataScopeDeptIds(List.of()).authorities(List.of()).enabled(true).tenantIds(List.of(TENANT)).build();
    }

    private static MemoryRetrievalRpcRequest request(String traceId) {
        MemoryRetrievalRpcRequest request = new MemoryRetrievalRpcRequest();
        request.setTraceId(traceId);
        request.setUserId(USER);
        request.setTenantId(TENANT);
        request.setPatientId(PATIENT);
        request.setSourceTenantId(SOURCE);
        request.setConversationId(CONVERSATION);
        request.setPurpose("test-retrieval");
        return request;
    }

    @Configuration(proxyBeanMethods = false)
    @Import({MemoryH2TestConfiguration.class, MemoryRetrievalRpcServiceImpl.class, DefaultMemoryRetrievalService.class,
            DefaultMemoryEventService.class, MemoryAuthorizationPolicy.class, MemoryRetrievalPolicy.class, MemoryMaskingPolicy.class,
            MemoryTextPolicy.class})
    static class Config {

        @Bean
        UserContextGuard userContextGuard() {
            return new UserContextGuard(UserContextTestModes.of("strict"));
        }
    }
}
