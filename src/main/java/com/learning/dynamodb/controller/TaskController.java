package com.learning.dynamodb.controller;

import com.learning.dynamodb.dto.TaskCreateRequest;
import com.learning.dynamodb.dto.TaskResponse;
import com.learning.dynamodb.dto.TaskUpdateRequest;
import com.learning.dynamodb.service.TaskService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class TaskController {

    private final TaskService taskService;

    public TaskController(TaskService taskService) {
        this.taskService = taskService;
    }

    @PostMapping("/users/{userId}/tasks")
    public ResponseEntity<TaskResponse> createTask(
            @PathVariable String userId,
            @Valid @RequestBody TaskCreateRequest request) {
        TaskResponse response = taskService.createTask(userId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/users/{userId}/tasks")
    public ResponseEntity<List<TaskResponse>> listTasks(
            @PathVariable String userId,
            @RequestParam(required = false) String status) {
        List<TaskResponse> response = taskService.listTasks(userId, status);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/users/{userId}/tasks/{taskId}")
    public ResponseEntity<TaskResponse> getTask(
            @PathVariable String userId,
            @PathVariable String taskId) {
        TaskResponse response = taskService.getTask(userId, taskId);
        return ResponseEntity.ok(response);
    }

    @PutMapping("/users/{userId}/tasks/{taskId}")
    public ResponseEntity<TaskResponse> updateTask(
            @PathVariable String userId,
            @PathVariable String taskId,
            @Valid @RequestBody TaskUpdateRequest request) {
        TaskResponse response = taskService.updateTask(userId, taskId, request);
        return ResponseEntity.ok(response);
    }

    @DeleteMapping("/users/{userId}/tasks/{taskId}")
    public ResponseEntity<Void> deleteTask(
            @PathVariable String userId,
            @PathVariable String taskId) {
        taskService.deleteTask(userId, taskId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/tasks/by-status/{status}")
    public ResponseEntity<List<TaskResponse>> getTasksByStatus(@PathVariable String status) {
        List<TaskResponse> response = taskService.getTasksByStatus(status);
        return ResponseEntity.ok(response);
    }
}
