package com.agenticsystemdesign.dataanalystagent.desk;

import com.agenticsystemdesign.dataanalystagent.gate.Logins;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** What the desk reads once, at the start: the days that the data covers, the films, and when cinemas were closed. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DeskProperties.class)
class DeskConfig {

    @Bean
    @DependsOnDatabaseInitialization
    Calendar calendar(DeskProperties desk, Logins logins) throws SQLException {
        String days = "SELECT min(business_day) AS first, max(business_day) AS last FROM mart.order_facts";
        return new Calendar(desk.today(), read(logins, days, (row, number) -> new Period(
                row.getObject("first", LocalDate.class), row.getObject("last", LocalDate.class))).getFirst());
    }

    @Bean
    @DependsOnDatabaseInitialization
    Films films(Logins logins) throws SQLException {
        return new Films(read(logins, "SELECT title FROM till.films ORDER BY released_on",
                (row, number) -> row.getString("title")));
    }

    @Bean
    @DependsOnDatabaseInitialization
    Closures closures(Logins logins) throws SQLException {
        String closures = "SELECT * FROM mart.closures JOIN mart.cinemas USING (cinema_id) ORDER BY closed_from";
        return new Closures(read(logins, closures, (row, number) -> new Closure(row.getString("name"), new Period(
                row.getObject("closed_from", LocalDate.class), row.getObject("closed_to", LocalDate.class)),
                row.getString("reason"))));
    }

    private static <T> List<T> read(Logins logins, String sql, RowMapper<T> mapper) throws SQLException {
        try (Connection connection = logins.open(Login.ALL)) {
            return JdbcClient.create(new SingleConnectionDataSource(connection, true)).sql(sql).query(mapper).list();
        }
    }
}
