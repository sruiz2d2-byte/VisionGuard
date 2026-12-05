package com.visionguard.backend.notification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AlertProperties.class)
public class AlertConfiguration {
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "visionguard.alerts.enabled", havingValue = "true")
    @EnableScheduling
    static class EnabledAlerts {
        @Bean
        ThreadPoolTaskScheduler notificationTaskScheduler() {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.setPoolSize(1);
            scheduler.setThreadNamePrefix("visionguard-mail-");
            scheduler.setRemoveOnCancelPolicy(true);
            return scheduler;
        }

        @Bean
        JavaMailSender alertMailSender(AlertProperties alerts) {
            var smtp = alerts.smtp();
            var sender = new JavaMailSenderImpl();
            sender.setHost(smtp.host());
            sender.setPort(smtp.port());
            sender.setUsername(smtp.username());
            sender.setPassword(smtp.password());
            sender.setDefaultEncoding("UTF-8");
            var properties = sender.getJavaMailProperties();
            properties.setProperty("mail.smtp.auth", Boolean.toString(smtp.auth()));
            properties.setProperty("mail.smtp.starttls.enable", Boolean.toString(smtp.starttls()));
            properties.setProperty("mail.smtp.starttls.required", Boolean.toString(smtp.starttls()));
            properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
            properties.setProperty("mail.smtp.connectiontimeout", Integer.toString(smtp.connectionTimeoutMs()));
            properties.setProperty("mail.smtp.timeout", Integer.toString(smtp.readTimeoutMs()));
            properties.setProperty("mail.smtp.writetimeout", Integer.toString(smtp.writeTimeoutMs()));
            properties.setProperty("mail.smtp.sendpartial", "false");
            properties.setProperty("mail.debug", "false");
            return sender;
        }
    }
}
