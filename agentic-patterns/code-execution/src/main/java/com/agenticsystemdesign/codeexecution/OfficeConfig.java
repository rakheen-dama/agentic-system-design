package com.agenticsystemdesign.codeexecution;

import com.agenticsystemdesign.codeexecution.analyst.Analyst;
import com.agenticsystemdesign.codeexecution.analyst.Programs;
import com.agenticsystemdesign.codeexecution.analyst.Report;
import com.agenticsystemdesign.codeexecution.gateway.ModelGateway;
import com.agenticsystemdesign.codeexecution.naive.Escapes;
import com.agenticsystemdesign.codeexecution.naive.PlainContainer;
import com.agenticsystemdesign.codeexecution.naive.ToolLoop;
import com.agenticsystemdesign.codeexecution.rival.Queries;
import com.agenticsystemdesign.codeexecution.rival.QueryTool;
import com.agenticsystemdesign.codeexecution.sandbox.Docker;
import com.agenticsystemdesign.codeexecution.sandbox.Docker.DockerException;
import com.agenticsystemdesign.codeexecution.sandbox.DockerSandbox;
import com.agenticsystemdesign.codeexecution.sandbox.Sandbox;
import com.agenticsystemdesign.codeexecution.shop.CustomersBook;
import com.agenticsystemdesign.codeexecution.shop.VanApp;
import com.agenticsystemdesign.codeexecution.tools.Door;
import com.agenticsystemdesign.codeexecution.tools.ShopTools;
import com.agenticsystemdesign.codeexecution.tools.Tool;
import java.time.Duration;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;

/** Puts the two systems, the tools, the sandbox and the three versions together. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OfficeConfig.SandboxSettings.class)
class OfficeConfig {

    @ConfigurationProperties("sandbox")
    record SandboxSettings(String docker, Duration orderLimit, Duration timeLimit) { }

    private final VanApp van = new VanApp("/deliveries.csv");
    private final CustomersBook book = new CustomersBook("/customers.csv");
    private final List<Tool> tools = ShopTools.over(van, book);
    private final Report report = new Report(van.all().size(), book.all().size());

    @Bean
    Docker docker(SandboxSettings settings) {
        return new Docker(settings.docker(), settings.orderLimit());
    }

    /** Only one app can hold a port, so what carries this one's label is left over from an earlier start. */
    @EventListener
    void theServerHasItsPort(WebServerInitializedEvent event) {
        Docker docker = event.getApplicationContext().getBean(Docker.class);
        try {
            docker.open(String.valueOf(event.getWebServer().getPort()));
        } catch (DockerException e) {
            LoggerFactory.getLogger(OfficeConfig.class).warn("No program can run: {}", e.getMessage());
        }
    }

    @Bean
    Sandbox sandbox(Docker docker, SandboxSettings settings) {
        return new DockerSandbox(docker, settings.timeLimit());
    }

    @Bean
    Programs programs(Sandbox sandbox) {
        return new Programs(sandbox, tools, Door::new);
    }

    @Bean
    Queries queries() {
        return new Queries(new QueryTool(van, book));
    }

    @Bean
    Analyst analyst(ModelGateway gateway) {
        return new Analyst(gateway);
    }

    @Bean
    ToolLoop toolLoop(ModelGateway wideGateway) {
        return new ToolLoop(wideGateway, tools, Door::new);
    }

    @Bean
    Escapes escapes(Docker docker, SandboxSettings settings) {
        return new Escapes(docker, one -> new PlainContainer(one, settings.timeLimit()),
                one -> new DockerSandbox(one, settings.timeLimit()), one -> new Programs(one, tools, Door::new), report);
    }

    @Bean
    Report report() {
        return report;
    }
}
