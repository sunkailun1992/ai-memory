package com.kellen.database;

import com.kellen.entity.TenantEntityBase;
import com.kellen.memory.entity.MemoryCandidateEntity;
import com.kellen.memory.entity.MemoryEventEntity;
import com.kellen.memory.entity.MemoryLongFactEntity;
import com.kellen.memory.entity.MemoryRetrievalEvalEntity;
import com.kellen.memory.entity.MemoryShortMessageEntity;
import com.kellen.memory.entity.MemoryShortSummaryEntity;
import com.kellen.memory.entity.MemoryVectorTaskEntity;

import java.util.List;

/** 本服务的全部数据库实体：单元测试核对它们不重复声明公共字段，容器集成测试核对每个字段都有对应的列。新增实体时加在这里。 */
public final class MemoryEntities {

    /** 七个记忆实体，都直接继承租户基类。 */
    public static final List<Class<? extends TenantEntityBase>> ALL = List.of(MemoryCandidateEntity.class,
            MemoryEventEntity.class, MemoryLongFactEntity.class, MemoryRetrievalEvalEntity.class,
            MemoryShortMessageEntity.class, MemoryShortSummaryEntity.class, MemoryVectorTaskEntity.class);

    private MemoryEntities() {
    }
}
