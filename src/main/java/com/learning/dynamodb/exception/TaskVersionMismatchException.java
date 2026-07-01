package com.learning.dynamodb.exception;

public class TaskVersionMismatchException extends RuntimeException {
    public TaskVersionMismatchException(String message) {
        super(message);
    }
}
