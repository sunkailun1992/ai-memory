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
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.URL;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 本服务 {@code application.yml} 的数据源块建出 master、gray 两个 Druid 池，取连接最多等 1 秒：比 Dubbo 调用方（3 秒）先放弃，
 * 调用方已经走了的请求不再排队占着连接池（服务间熔断设计稿「Redis、数据库、Keycloak 与 OpenBao」）。键名写错时 Druid 退回缺省的
 * 无限等待，所以按真实装配建池再看取值，不只比对文本。
 *
 * <p>只看打包进制品的那份 {@code application.yml} 与这里给的合成值：去掉系统属性与环境变量两个来源，结果不随运行环境变；运行时它们
 * 和 Nacos 仍可覆盖这个值。Nacos 里的地址与账号用不可达的合成值；池延迟初始化，Seata 代理建出来就要连库读表结构，这里关掉，池的参数
 * 与开着时相同。</p>
 */
class DataSourcePoolBudgetTest {

    private static final String UNREACHABLE = "jdbc:postgresql://127.0.0.1:1/ai_memory_none";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DynamicDataSourceAutoConfiguration.class, DruidDataSourceAutoConfigure.class))
            .withPropertyValues("spring.datasource.dynamic.lazy=true", "spring.datasource.dynamic.seata=false")
            .withPropertyValues(nacosKeys("master"))
            .withPropertyValues(nacosKeys("gray"));

    @Test
    void bothPoolsStopWaitingForAConnectionAfterOneSecond() throws IOException {
        List<PropertySource<?>> applicationYaml = new YamlPropertySourceLoader().load("application.yml", packagedApplicationYaml());
        runner.withInitializer(context -> {
            MutablePropertySources sources = context.getEnvironment().getPropertySources();
            sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
            sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
            applicationYaml.forEach(sources::addLast);
        }).run(context -> {
            assertThat(context).hasNotFailed();
            Map<String, DataSource> pools = context.getBean(DynamicRoutingDataSource.class).getDataSources();
            assertThat(pools).containsOnlyKeys("master", "gray");
            pools.forEach((name, pool) -> assertThat(druid(pool).getMaxWait()).as(name + " 取连接最多等的毫秒数").isEqualTo(1000));
        });
    }

    /**
     * 类路径上只能有一份 {@code application.yml}，就是 {@code src/main/resources} 打包进制品的那份；以后测试资源里再放一份会遮住它，
     * 这里直接失败，免得核对错文件。
     */
    private static Resource packagedApplicationYaml() throws IOException {
        List<URL> found = Collections.list(DataSourcePoolBudgetTest.class.getClassLoader().getResources("application.yml"));
        assertThat(found).as("类路径上的 application.yml").hasSize(1);
        return new UrlResource(found.getFirst());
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
