package com.learning.dynamodb.controller;

import com.learning.dynamodb.dto.NotificationCreateRequest;
import com.learning.dynamodb.dto.NotificationResponse;
import com.learning.dynamodb.service.NotificationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @PostMapping("/users/{userId}/notifications")
    public ResponseEntity<NotificationResponse> createNotification(
            @PathVariable String userId,
            @Valid @RequestBody NotificationCreateRequest request) {
        NotificationResponse response = notificationService.createNotification(userId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}
