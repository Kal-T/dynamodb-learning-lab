package com.learning.dynamodb;

import com.learning.dynamodb.config.DynamoDbProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@Slf4j
public class DynamodbLearningLabApplication {

    public static void main(String[] args) {
        SpringApplication.run(DynamodbLearningLabApplication.class, args);
    }

    @Bean
    public ApplicationRunner logDynamoDbConfiguration(DynamoDbProperties properties) {
        return args -> {
            log.info("=========================================================");
            log.info("DynamoDB Local configuration active:");
            log.info("Endpoint: {}", properties.getEndpoint());
            log.info("Region:   {}", properties.getRegion());
            log.info("=========================================================");
        };
    }
}
