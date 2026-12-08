package com.bankflow.customer.infrastructure.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class ApplicationConfig {

    @Bean("clock")
    Clock createClock() {
        return Clock.systemUTC();
    }
}
