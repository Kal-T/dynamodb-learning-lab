package com.learning.dynamodb.service;

import com.learning.dynamodb.dto.NotificationCreateRequest;
import com.learning.dynamodb.dto.NotificationResponse;
import com.learning.dynamodb.model.Notification;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
public class NotificationService {

    private static final String TABLE_NAME = "AppTable";
    private final DynamoDbTable<Notification> notifTable;
    private final UserService userService;

    public NotificationService(DynamoDbEnhancedClient enhancedClient, UserService userService) {
        this.notifTable = enhancedClient.table(TABLE_NAME, TableSchema.fromBean(Notification.class));
        this.userService = userService;
    }

    public NotificationResponse createNotification(String userId, NotificationCreateRequest request) {
        userService.getUser(userId); // Ensure user exists (will throw UserNotFoundException if missing)

        String notifId = UUID.randomUUID().toString();
        // Expire 24 hours from now
        long ttl = Instant.now().plus(24, ChronoUnit.HOURS).getEpochSecond();

        Notification notification = Notification.builder()
                .pk(Notification.generatePartitionKey(userId))
                .sk(Notification.generateSortKey(notifId))
                .message(request.getMessage())
                .ttl(ttl)
                .build();

        notifTable.putItem(notification);

        return NotificationResponse.builder()
                .id(notifId)
                .message(notification.getMessage())
                .ttl(ttl)
                .build();
    }
}
