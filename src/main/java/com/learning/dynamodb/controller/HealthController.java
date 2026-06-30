package com.learning.dynamodb.controller;

import lombok.Builder;
import lombok.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ListTablesResponse;
import com.learning.dynamodb.config.DynamoDbProperties;

import java.util.List;

@RestController
public class HealthController {

    private final DynamoDbClient dynamoDbClient;
    private final DynamoDbProperties dynamoDbProperties;

    public HealthController(DynamoDbClient dynamoDbClient, DynamoDbProperties dynamoDbProperties) {
        this.dynamoDbClient = dynamoDbClient;
        this.dynamoDbProperties = dynamoDbProperties;
    }

    @GetMapping("/health/dynamodb")
    public ResponseEntity<DynamoDbHealthResponse> getDynamoDbHealth() {
        try {
            ListTablesResponse listTablesResponse = dynamoDbClient.listTables();
            List<String> tableNames = listTablesResponse.tableNames();
            return ResponseEntity.ok(DynamoDbHealthResponse.builder()
                    .status("UP")
                    .endpoint(dynamoDbProperties.getEndpoint())
                    .region(dynamoDbProperties.getRegion())
                    .tables(tableNames)
                    .build());
        } catch (Exception e) {
            return ResponseEntity.status(500).body(DynamoDbHealthResponse.builder()
                    .status("DOWN")
                    .error(e.getMessage())
                    .endpoint(dynamoDbProperties.getEndpoint())
                    .region(dynamoDbProperties.getRegion())
                    .build());
        }
    }

    @Value
    @Builder
    public static class DynamoDbHealthResponse {
        String status;
        String endpoint;
        String region;
        List<String> tables;
        String error;
    }
}
