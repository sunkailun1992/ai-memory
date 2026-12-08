package com.kellen.memory.support;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.kellen.config.mybatis.MyBatisPlusConfig;
import com.kellen.config.mybatis.MyMetaObjectHandler;
import com.kellen.database.MigrationTables;
import com.kellen.memory.mapper.MemoryEventMapper;
import com.kellen.memory.mapper.MemoryLongFactMapper;
import com.kellen.memory.mapper.MemoryRetrievalEvalMapper;
import com.kellen.memory.mapper.MemoryShortMessageMapper;
import com.kellen.memory.mapper.MemoryShortSummaryMapper;
import com.kellen.security.config.TenantProperties;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;

/**
 * 召回涉及的记忆表的 H2（PostgreSQL 模式）测试上下文：真实的 MyBatis-Plus 配置（租户插件、数据权限、审计字段自动填充）、Spring 事务
 * 与召回用到的全部 Mapper。事务代理用类代理，与 Spring Boot 默认（{@code spring.aop.proxy-target-class=true}）一致。
 * 表结构由 {@link MigrationTables} 按 Flyway 迁移重放，不连接个人业务库。
 */
@Configuration(proxyBeanMethods = false)
@EnableTransactionManagement(proxyTargetClass = true)
@Import(MyBatisPlusConfig.class)
@ImportAutoConfiguration({PropertyPlaceholderAutoConfiguration.class, ConfigurationPropertiesAutoConfiguration.class})
public class MemoryH2TestConfiguration {

    /**
     * 召回读写的表：读长期事实、会话摘要与会话窗口，写审计事件与召回评估。
     */
    public static final List<String> TABLES = List.of("ai_memory_long_fact", "ai_memory_short_summary", "ai_memory_short_message",
            "ai_memory_event", "ai_memory_retrieval_eval");

    /**
     * 按迁移重放建表（已存在则先删）。
     *
     * @param dataSource 数据源
     */
    public static void recreateTables(DataSource dataSource) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        for (String table : TABLES) {
            jdbc.execute("DROP TABLE IF EXISTS " + table);
            jdbc.execute(MigrationTables.createTable(table));
        }
    }

    @Bean
    DataSource dataSource() {
        return new DriverManagerDataSource("jdbc:h2:mem:memory_" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
    }

    @Bean
    PlatformTransactionManager transactionManager(DataSource dataSource) {
        return new DataSourceTransactionManager(dataSource);
    }

    @Bean
    SqlSessionFactory sqlSessionFactory(DataSource dataSource, MybatisPlusInterceptor interceptor, TenantProperties tenant) throws Exception {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        GlobalConfig global = new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig()).setMetaObjectHandler(new MyMetaObjectHandler(tenant));
        GlobalConfigUtils.setGlobalConfig(configuration, global);
        for (Class<?> mapper : List.of(MemoryLongFactMapper.class, MemoryShortSummaryMapper.class, MemoryShortMessageMapper.class,
                MemoryEventMapper.class, MemoryRetrievalEvalMapper.class)) {
            configuration.addMapper(mapper);
        }
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        factory.setGlobalConfig(global);
        factory.setPlugins(interceptor);
        return factory.getObject();
    }

    @Bean
    SqlSessionTemplate sqlSessionTemplate(SqlSessionFactory factory) {
        return new SqlSessionTemplate(factory);
    }

    @Bean
    MemoryLongFactMapper memoryLongFactMapper(SqlSessionTemplate template) {
        return template.getMapper(MemoryLongFactMapper.class);
    }

    @Bean
    MemoryShortSummaryMapper memoryShortSummaryMapper(SqlSessionTemplate template) {
        return template.getMapper(MemoryShortSummaryMapper.class);
    }

    @Bean
    MemoryShortMessageMapper memoryShortMessageMapper(SqlSessionTemplate template) {
        return template.getMapper(MemoryShortMessageMapper.class);
    }

    @Bean
    MemoryEventMapper memoryEventMapper(SqlSessionTemplate template) {
        return template.getMapper(MemoryEventMapper.class);
    }

    @Bean
    MemoryRetrievalEvalMapper memoryRetrievalEvalMapper(SqlSessionTemplate template) {
        return template.getMapper(MemoryRetrievalEvalMapper.class);
    }
}
