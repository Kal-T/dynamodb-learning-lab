package com.learning.dynamodb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "aws.dynamodb")
@Data
public class DynamoDbProperties {
    private String endpoint;
    private String region;
    private String accessKey;
    private String secretKey;
}
