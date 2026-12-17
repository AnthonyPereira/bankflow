package com.bankflow.analytics.infrastructure.config;

import com.bankflow.analytics.application.fraud.config.FraudProperties;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(FraudProperties.class)
class ApplicationConfig {

    @Bean("systemClock")
    Clock createClock() {
        return Clock.systemUTC();
    }
}
