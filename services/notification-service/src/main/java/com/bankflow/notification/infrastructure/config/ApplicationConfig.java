package com.bankflow.notification.infrastructure.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class ApplicationConfig {

    @Bean("systemClock")
    Clock createClock() {
        return Clock.systemUTC();
    }
}
