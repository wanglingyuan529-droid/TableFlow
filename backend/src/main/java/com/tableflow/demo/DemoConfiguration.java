package com.tableflow.demo;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "tableflow.demo-mode", havingValue = "true")
class DemoConfiguration {

    @Bean
    FlywayMigrationStrategy demoMigrationGuard() {
        return flyway -> {
            // 在迁移或演示写入前核对 MySQL 实际连接的库，独立于传入的 JDBC URL。
            try (Connection connection = flyway.getConfiguration().getDataSource().getConnection()) {
                requireDemoSchema(connection.getCatalog());
            } catch (SQLException unavailable) {
                throw new IllegalStateException("无法核对 TableFlow 演示数据库", unavailable);
            }
            flyway.migrate();
        };
    }

    @Bean
    @Primary
    @DependsOn("flywayInitializer")
    DemoClock demoClock(JdbcTemplate jdbc) {
        requireDemoSchema(jdbc.queryForObject("SELECT DATABASE()", String.class));
        Instant opening = LocalDate.now(DemoClock.STORE_ZONE).atTime(LocalTime.of(18, 20))
                .atZone(DemoClock.STORE_ZONE).toInstant();
        return new DemoClock(jdbc, new DemoClock.State(null, opening, Instant.now(), 1, false,
                opening.plusSeconds(240)));
    }

    static void requireDemoSchema(String schema) {
        if (schema == null || !schema.matches("tableflow_demo(?:_[a-z0-9]+)*")) {
            throw new IllegalStateException(
                    "演示模式必须连接独立的 tableflow_demo 数据库（也可使用 tableflow_demo_* 作为测试库）");
        }
    }
}
