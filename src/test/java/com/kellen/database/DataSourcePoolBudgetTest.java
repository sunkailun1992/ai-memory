package com.kellen.database;

import com.alibaba.druid.pool.DruidDataSource;
import com.alibaba.druid.spring.boot4.autoconfigure.DruidDataSourceAutoConfigure;
import com.baomidou.dynamic.datasource.DynamicRoutingDataSource;
import com.baomidou.dynamic.datasource.ds.ItemDataSource;
import com.baomidou.dynamic.datasource.spring.boot.autoconfigure.DynamicDataSourceAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 本服务 {@code application.yml} 的数据源块建出 master、gray 两个 Druid 池，取连接最多等 1 秒：比 Dubbo 调用方（3 秒）先放弃，
 * 调用方已经走了的请求不再排队占着连接池（服务间熔断设计稿「Redis、数据库、Keycloak 与 OpenBao」）。键名写错时 Druid 退回缺省的
 * 无限等待，所以按真实装配建池再看取值，不只比对文本。
 *
 * <p>读的是打包进制品的 {@code application.yml} 本身，优先级低于系统属性与环境变量，与运行时相同。Nacos 里的地址与账号用不可达的
 * 合成值；池延迟初始化，Seata 代理建出来就要连库读表结构，这里关掉，池的参数与开着时相同。</p>
 */
class DataSourcePoolBudgetTest {

    private static final String UNREACHABLE = "jdbc:postgresql://127.0.0.1:1/ai_memory_none";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DynamicDataSourceAutoConfiguration.class, DruidDataSourceAutoConfigure.class))
            .withInitializer(context -> {
                try {
                    new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))
                            .forEach(source -> context.getEnvironment().getPropertySources().addLast(source));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            })
            .withPropertyValues("spring.datasource.dynamic.lazy=true", "spring.datasource.dynamic.seata=false")
            .withPropertyValues(nacosKeys("master"))
            .withPropertyValues(nacosKeys("gray"));

    @Test
    void bothPoolsStopWaitingForAConnectionAfterOneSecond() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            Map<String, DataSource> pools = context.getBean(DynamicRoutingDataSource.class).getDataSources();
            assertThat(pools).containsOnlyKeys("master", "gray");
            pools.forEach((name, pool) -> assertThat(druid(pool).getMaxWait()).as(name + " 取连接最多等的毫秒数").isEqualTo(1000));
        });
    }

    private static String[] nacosKeys(String pool) {
        String prefix = "spring.datasource.dynamic.datasource." + pool + ".";
        return new String[]{prefix + "url=" + UNREACHABLE, prefix + "username=fixture", prefix + "password=synthetic-fixture",
                prefix + "driver-class-name=org.postgresql.Driver"};
    }

    private static DruidDataSource druid(DataSource pool) {
        assertThat(pool).isInstanceOf(ItemDataSource.class);
        DataSource real = ((ItemDataSource) pool).getRealDataSource();
        assertThat(real).isInstanceOf(DruidDataSource.class);
        return (DruidDataSource) real;
    }
}
