package com.qin.hi;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

public class App {
    public static final DataSource dataSource;

    private static final Logger logger = LoggerFactory.getLogger(App.class);

    static {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:postgresql://localhost:5432/jpa?ssl=false");
        config.setDriverClassName("org.postgresql.Driver");
        config.setUsername("postgres");
        config.setPassword("asdfjj");
//        dataSource.logger=com.mysql.jdbc.log.StandardLogger
//        dataSource.logSlowQueries=true
//        dataSource.dumpQueriesOnException=true
//        config.addDataSourceProperty("logger", "com.mysql.cj.log.StandardLogger");
//        config.addDataSourceProperty("logSlowQueries", "true");
//        config.addDataSourceProperty("dumpQueriesOnException", "true");
//        config.addDataSourceProperty("cachePrepStmts", "true");
//        config.addDataSourceProperty("prepStmtCacheSize", "250");
//        config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
        dataSource = new HikariDataSource(config);
    }
    private static final String TENANT_KEY = "tenantId";

    static void main() {
        MDC.put(TENANT_KEY, "1");
//        -Dlog4j2.contextSelector=org.apache.logging.log4j.core.async.AsyncLoggerContextSelector
//        # 激活全异步 Logger 上下文选择器（核心）
//        -Dlog4j2.contextSelector=org.apache.logging.log4j.core.async.AsyncLoggerContextSelector

//        # 针对高频日志，开启无垃圾（Garbage-Free）模式，大幅减轻 YGC 压力
//        -Dlog4j2.enableThreadlocals=true
//        -Dlog4j2.enableDirectEncoders=true

//        # 当异步队列满了以后的丢弃策略：
//        # 生产推荐使用 Discard（丢弃不重要的日志）或者 Block（阻塞，安全第一，但极端下会拖慢业务）
//        # 如果追求性能且不允许阻塞业务线程，通常结合下方的级别丢弃
//        -Dlog4j2.asyncLoggerQueueFullPolicy=Discard
//        -Dlog4j2.discardThreshold=INFO
//        System.setProperty("log4j2.contextSelector", "org.apache.logging.log4j.core.async.AsyncLoggerContextSelector");
        try(
                Connection con = dataSource.getConnection();
                PreparedStatement preparedStatement = con.prepareStatement(
                        "select id, admin_id, login_ip, login_address, login_time, login_type, input_time from sys_admin_login_record offset 1000 limit 15000");
                ResultSet resultSet = preparedStatement.executeQuery()
        ) {
            while (resultSet.next()) {

            }
        } catch (SQLException e) {
            throw new RuntimeException(e);

        }
        logger.info("打印日志");
        logger.error("错误日志");
        MDC.clear();
    }
}
