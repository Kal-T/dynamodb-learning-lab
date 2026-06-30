package com.learning.dynamodb;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("local")
class DynamodbLearningLabApplicationTests {

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    void contextLoads() {
        assertThat(applicationContext).isNotNull();
    }

    @Test
    void dynamoDbBeansAreRegistered() {
        assertThat(applicationContext.containsBean("dynamoDbClient")).isTrue();
        assertThat(applicationContext.containsBean("dynamoDbEnhancedClient")).isTrue();

        DynamoDbClient dynamoDbClient = applicationContext.getBean(DynamoDbClient.class);
        DynamoDbEnhancedClient dynamoDbEnhancedClient = applicationContext.getBean(DynamoDbEnhancedClient.class);

        assertThat(dynamoDbClient).isNotNull();
        assertThat(dynamoDbEnhancedClient).isNotNull();
    }
}
