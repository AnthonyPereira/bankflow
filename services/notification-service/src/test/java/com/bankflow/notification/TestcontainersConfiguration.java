package com.bankflow.notification;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final int MAILPIT_SMTP_PORT = 1025;
    public static final int MAILPIT_HTTP_PORT = 8025;

    @Bean("kafkaContainer")
    @ServiceConnection
    KafkaContainer createKafkaContainer() {
        return new KafkaContainer(DockerImageName.parse("apache/kafka-native:4.4.0"));
    }

    @Bean("postgresContainer")
    @ServiceConnection
    PostgreSQLContainer createPostgresContainer() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));
    }

    /** Topics d'origine et Dead Letter Topics, créés avant le démarrage des consommateurs. */
    @Bean
    org.springframework.kafka.core.KafkaAdmin.NewTopics createTopics() {
        return new org.springframework.kafka.core.KafkaAdmin.NewTopics(
                org.springframework.kafka.config.TopicBuilder.name("bank.customers").build(),
                org.springframework.kafka.config.TopicBuilder.name("bank.transactions").build(),
                org.springframework.kafka.config.TopicBuilder.name("bank.transfers").build(),
                org.springframework.kafka.config.TopicBuilder.name("bank.fraud-alerts").build(),
                org.springframework.kafka.config.TopicBuilder.name("bank.transactions.DLT").build(),
                org.springframework.kafka.config.TopicBuilder.name("bank.transfers.DLT").build(),
                org.springframework.kafka.config.TopicBuilder.name("bank.fraud-alerts.DLT")
                        .build());
    }

    @Bean("mailpitContainer")
    GenericContainer<?> createMailpitContainer() {
        return new GenericContainer<>(DockerImageName.parse("axllent/mailpit:v1.34.1"))
                .withExposedPorts(MAILPIT_SMTP_PORT, MAILPIT_HTTP_PORT)
                .waitingFor(Wait.forHttp("/livez").forPort(MAILPIT_HTTP_PORT));
    }

    /** Dirige l'envoi des emails vers le conteneur Mailpit. */
    @Bean("mailpitProperties")
    DynamicPropertyRegistrar createMailpitProperties(
            @org.springframework.beans.factory.annotation.Qualifier("mailpitContainer")
                    GenericContainer<?> mailpit) {
        return registry -> {
            registry.add("spring.mail.host", mailpit::getHost);
            registry.add("spring.mail.port", () -> mailpit.getMappedPort(MAILPIT_SMTP_PORT));
        };
    }
}
