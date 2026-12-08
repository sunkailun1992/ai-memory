package com.kellen.memory.entity;

import com.kellen.entity.TenantEntityBase;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * AI 记忆治理与召回审计事件。
 */
@Getter
@Setter
@TableName("ai_memory_event")
public class MemoryEventEntity extends TenantEntityBase {

    private String operation;

    private String targetType;

    private String targetId;

    private String caller;

    /**
     * 直接调用方服务名（mTLS 身份）；召回之外的操作为空。
     */
    private String directCaller;

    private String purpose;

    private String traceId;

    private String userId;

    private String sourceTenantId;

    private String patientId;

    private String reason;

    private String result;

    private String detailJson;
}
