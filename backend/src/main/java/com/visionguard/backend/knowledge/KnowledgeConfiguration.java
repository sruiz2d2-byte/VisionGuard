package com.visionguard.backend.knowledge;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RagSettings.class)
@PropertySource("classpath:rag-defaults.properties")
public class KnowledgeConfiguration { }
