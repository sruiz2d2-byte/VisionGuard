package com.visionguard.backend.decision;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(DecisionProcessingProperties.class)
public class DecisionSchedulingConfiguration {
    @Bean
    ThreadPoolTaskScheduler decisionTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("visionguard-decisions-");
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
