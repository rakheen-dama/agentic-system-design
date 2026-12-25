package com.agenticsystemdesign.dataanalystagent.desk;

import com.agenticsystemdesign.dataanalystagent.gate.Logins;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What the desk reads once, at the start: the days that the data covers, and the films. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DeskProperties.class)
class DeskConfig {

    @Bean
    @DependsOnDatabaseInitialization
    Calendar calendar(DeskProperties desk, Logins logins) throws SQLException {
        try (Connection connection = logins.open(Login.ALL);
             Statement statement = connection.createStatement();
             ResultSet days = statement.executeQuery(
                     "SELECT min(business_day), max(business_day) FROM mart.order_facts")) {
            days.next();
            return new Calendar(desk.today(),
                    new Period(days.getObject(1, LocalDate.class), days.getObject(2, LocalDate.class)));
        }
    }

    @Bean
    @DependsOnDatabaseInitialization
    Films films(Logins logins) throws SQLException {
        try (Connection connection = logins.open(Login.ALL);
             Statement statement = connection.createStatement();
             ResultSet film = statement.executeQuery("SELECT title FROM till.films ORDER BY released_on")) {
            List<String> titles = new ArrayList<>();
            while (film.next()) {
                titles.add(film.getString(1));
            }
            return new Films(titles);
        }
    }
}
