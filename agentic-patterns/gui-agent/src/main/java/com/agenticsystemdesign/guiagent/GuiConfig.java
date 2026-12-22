package com.agenticsystemdesign.guiagent;

import com.agenticsystemdesign.guiagent.agent.Approvals;
import com.agenticsystemdesign.guiagent.agent.GuiAgent;
import com.agenticsystemdesign.guiagent.agent.Proof;
import com.agenticsystemdesign.guiagent.agent.SafePress;
import com.agenticsystemdesign.guiagent.agent.SiteRules;
import com.agenticsystemdesign.guiagent.browser.Browsers;
import com.agenticsystemdesign.guiagent.browser.GuiProperties;
import com.agenticsystemdesign.guiagent.browser.NodeBrowser;
import com.agenticsystemdesign.guiagent.gateway.ModelGateway;
import com.agenticsystemdesign.guiagent.run.Runs;
import com.agenticsystemdesign.guiagent.site.MealRound;
import com.agenticsystemdesign.guiagent.site.MealSite;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Puts the demo site, the browsers and the agent together. Only this class and the demo endpoints know the site. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GuiProperties.class)
class GuiConfig {

    @Bean
    MealRound mealRound() {
        return new MealRound();
    }

    /** Its "kitchen partner" link leads to this app's own port: another origin, so the wall refuses it. */
    @Bean(destroyMethod = "close")
    MealSite mealSite(MealRound round, GuiProperties gui, @Value("${server.port}") int appPort) {
        return new MealSite(round, gui.sitePort(), "http://127.0.0.1:" + appPort + "/menu");
    }

    /** One Node process per run, started when the run needs it, so the app starts without Node. */
    @Bean
    Browsers browsers(GuiProperties gui, MealSite site) {
        Path screenshots = gui.screenshots() == null || gui.screenshots().isBlank() ? null : Path.of(gui.screenshots());
        return name -> new NodeBrowser(List.of(gui.node(), gui.driver(), site.url()), gui.answerTimeout(),
                screenshots, name);
    }

    @Bean(destroyMethod = "close")
    Approvals approvals(GuiProperties gui) {
        return new Approvals(gui.holdApproval());
    }

    @Bean
    GuiAgent guiAgent(ModelGateway gateway, Runs runs, Browsers browsers, MealSite site, Approvals approvals) {
        return new GuiAgent(gateway, runs, browsers, site.url(), new SiteRules(), new SafePress(),
                new Proof(Duration.ofMillis(300)), approvals);
    }
}
