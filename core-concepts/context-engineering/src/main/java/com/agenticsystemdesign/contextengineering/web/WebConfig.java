package com.agenticsystemdesign.contextengineering.web;

import com.agenticsystemdesign.contextengineering.AgentProperties;
import com.agenticsystemdesign.contextengineering.budget.RunBudget;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class WebConfig implements WebMvcConfigurer {

    private final RunBudget budget;
    private final AgentProperties props;

    WebConfig(RunBudget budget, AgentProperties props) {
        this.budget = budget;
        this.props = props;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RunInterceptor(budget, props)).excludePathPatterns("/runs/**");
    }
}
