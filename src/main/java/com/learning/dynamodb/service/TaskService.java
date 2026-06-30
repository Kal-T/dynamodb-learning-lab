package com.learning.dynamodb.service;

import com.learning.dynamodb.dto.TaskCreateRequest;
import com.learning.dynamodb.dto.TaskResponse;
import com.learning.dynamodb.dto.TaskUpdateRequest;
import com.learning.dynamodb.exception.TaskNotFoundException;
import com.learning.dynamodb.model.Task;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbIndex;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Expression;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.enhanced.dynamodb.model.DeleteItemEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryConditional;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class TaskService {

    private static final String TABLE_NAME = "AppTable";
    private final DynamoDbTable<Task> taskTable;
    private final DynamoDbClient dynamoDbClient;
    private final UserService userService;

    public TaskService(DynamoDbEnhancedClient enhancedClient, DynamoDbClient dynamoDbClient, UserService userService) {
        this.taskTable = enhancedClient.table(TABLE_NAME, TableSchema.fromBean(Task.class));
        this.dynamoDbClient = dynamoDbClient;
        this.userService = userService;
    }

    public TaskResponse createTask(String userId, TaskCreateRequest request) {
        // Ensure the user exists first (will throw UserNotFoundException if missing)
        userService.getUser(userId);

        String taskId = UUID.randomUUID().toString();
        String createdAt = Instant.now().toString();

        Task task = Task.builder()
                .pk(Task.generatePartitionKey(userId))
                .sk(Task.generateSortKey(taskId))
                .title(request.getTitle())
                .description(request.getDescription())
                .status(request.getStatus())
                .createdAt(createdAt)
                .dueDate(request.getDueDate())
                .gsi1pk(Task.generateGsi1PartitionKey(request.getStatus()))
                .gsi1sk(Task.generateGsi1SortKey(createdAt))
                .build();

        taskTable.putItem(task);

        return mapToResponse(task, taskId);
    }

    public TaskResponse getTask(String userId, String taskId) {
        userService.getUser(userId);

        String taskPk = Task.generatePartitionKey(userId);
        String taskSk = Task.generateSortKey(taskId);

        Key key = Key.builder()
                .partitionValue(taskPk)
                .sortValue(taskSk)
                .build();

        Task task = taskTable.getItem(key);
        if (task == null) {
            throw new TaskNotFoundException("Task not found with ID: " + taskId + " for user: " + userId);
        }

        return mapToResponse(task, taskId);
    }

    /**
     * Queries all tasks for a user, optionally filtered by status.
     *
     * <p><b>Difference between FilterExpression and GSI-based Query:</b></p>
     *
     * <p>Both approaches achieve the goal of filtering tasks by status, but they have different cost and performance characteristics:</p>
     *
     * <ol>
     *   <li><b>Query with FilterExpression (Used Here):</b>
     *     <ul>
     *       <li><b>How it works:</b> DynamoDB first performs a Query operation to retrieve all items matching the Partition Key (and any Sort Key condition).
     *           Then, before returning the results to the client, DynamoDB applies the {@code FilterExpression} on the server-side to discard non-matching items.</li>
     *       <li><b>Cost (RCUs):</b> You are charged for the Read Capacity Units (RCUs) required to read <i>all</i> items matching the key condition
     *           (i.e., all tasks for the user), <i>before</i> the filter is applied. If a user has 10,000 tasks and only 1 is "IN_PROGRESS",
     *           you still pay to read all 10,000 tasks.</li>
     *       <li><b>When to use:</b> Best when the number of items per partition is small, or when you are already querying within a single partition
     *           and want to avoid the write amplification/storage cost of maintaining a GSI.</li>
     *     </ul>
     *   </li>
     *   <li><b>GSI-Based Query:</b>
     *     <ul>
     *       <li><b>How it works:</b> You query the Global Secondary Index directly (e.g., querying {@code GSI1} where {@code GSI1PK = STATUS#IN_PROGRESS}
     *           and {@code GSI1SK} starts with {@code TASK#}).</li>
     *       <li><b>Cost (RCUs):</b> You only pay for the RCUs of the items that actually match the filter (no wasted reads).</li>
     *       <li><b>When to use:</b> Best for querying across the entire table (across all users), or when a single user's partition has
     *           tens of thousands of items, making client-side or server-side filtering on the primary table highly inefficient.</li>
     *     </ul>
     *   </li>
     * </ol>
     */
    public List<TaskResponse> listTasks(String userId, String status) {
        userService.getUser(userId);

        QueryEnhancedRequest.Builder requestBuilder = QueryEnhancedRequest.builder()
                .queryConditional(QueryConditional.sortBeginsWith(
                        Key.builder()
                                .partitionValue(Task.generatePartitionKey(userId))
                                .sortValue("TASK#")
                                .build()
                ));

        if (status != null) {
            // Apply a FilterExpression to filter results on the server-side
            Expression filterExpression = Expression.builder()
                    .expression("#s = :statusVal")
                    .expressionNames(Map.of("#s", "status"))
                    .expressionValues(Map.of(":statusVal", AttributeValue.builder().s(status).build()))
                    .build();
            requestBuilder.filterExpression(filterExpression);
        }

        return taskTable.query(requestBuilder.build())
                .items()
                .stream()
                .map(task -> {
                    String taskId = task.getSk().substring(5); // Remove "TASK#" prefix
                    return mapToResponse(task, taskId);
                })
                .collect(Collectors.toList());
    }

    /**
     * Why does this require a GSI rather than a base-table Query?
     *
     * <p>1. Base-table Query Limitation: A Query on the base table requires a specific Partition Key (PK).
     * In our Single-Table Design, the base table's PK is {@code USER#<userId>}. Therefore, we cannot query across
     * multiple users at once. To find all "IN_PROGRESS" tasks, we would have to either perform a full table Scan
     * (extremely slow and expensive) or query every user's partition individually and merge the results in application code.</p>
     *
     * <p>2. GSI Solution: By creating a Global Secondary Index (GSI1) with a Partition Key of {@code gsi1pk} and Sort Key of {@code gsi1sk},
     * we can re-partition our data. This allows us to query by status ({@code STATUS#<status>}) across all users in a single operation.</p>
     *
     * <p>What GSI1PK/GSI1SK values are written when a Task is created?</p>
     * <ul>
     *   <li><b>GSI1PK</b> (Partition Key): {@code STATUS#<status>} (e.g., {@code STATUS#IN_PROGRESS})</li>
     *   <li><b>GSI1SK</b> (Sort Key): {@code TASK#<createdAt>} (e.g., {@code TASK#2026-06-30T14:15:30Z})</li>
     * </ul>
     */
    public List<TaskResponse> getTasksByStatus(String status) {
        DynamoDbIndex<Task> gsi1 = taskTable.index("GSI1");

        QueryConditional queryConditional = QueryConditional.keyEqualTo(
                Key.builder()
                        .partitionValue(Task.generateGsi1PartitionKey(status))
                        .build()
        );

        QueryEnhancedRequest queryRequest = QueryEnhancedRequest.builder()
                .queryConditional(queryConditional)
                .scanIndexForward(false) // Sort descending by GSI1 Sort Key (TASK#<createdAt>)
                .build();

        return gsi1.query(queryRequest)
                .pages()
                .stream()
                .flatMap(page -> page.items().stream())
                .map(task -> {
                    String taskId = task.getSk().substring(5); // Remove "TASK#" prefix
                    return mapToResponse(task, taskId);
                })
                .collect(Collectors.toList());
    }

    /**
     * Performs a true partial update of a Task using an UpdateExpression.
     * Note: If the status is updated, we also update the GSI1 Partition Key (gsi1pk)
     * to keep the index synchronized.
     */
    public TaskResponse updateTask(String userId, String taskId, TaskUpdateRequest request) {
        userService.getUser(userId);

        String taskPk = Task.generatePartitionKey(userId);
        String taskSk = Task.generateSortKey(taskId);

        Map<String, AttributeValue> keyMap = Map.of(
                "pk", AttributeValue.builder().s(taskPk).build(),
                "sk", AttributeValue.builder().s(taskSk).build()
        );

        StringBuilder updateExpression = new StringBuilder("SET");
        Map<String, String> expressionAttributeNames = new HashMap<>();
        Map<String, AttributeValue> expressionAttributeValues = new HashMap<>();

        if (request.getTitle() != null) {
            updateExpression.append(" #t = :title,");
            expressionAttributeNames.put("#t", "title");
            expressionAttributeValues.put(":title", AttributeValue.builder().s(request.getTitle()).build());
        }

        if (request.getStatus() != null) {
            updateExpression.append(" #s = :status, #g1pk = :gsi1pk,");
            expressionAttributeNames.put("#s", "status");
            expressionAttributeNames.put("#g1pk", "gsi1pk");
            expressionAttributeValues.put(":status", AttributeValue.builder().s(request.getStatus()).build());
            expressionAttributeValues.put(":gsi1pk", AttributeValue.builder().s(Task.generateGsi1PartitionKey(request.getStatus())).build());
        }

        if (request.getDueDate() != null) {
            updateExpression.append(" #d = :dueDate,");
            expressionAttributeNames.put("#d", "dueDate");
            expressionAttributeValues.put(":dueDate", AttributeValue.builder().s(request.getDueDate()).build());
        }

        // If no fields are provided, return the existing task
        if (expressionAttributeValues.isEmpty()) {
            return getTask(userId, taskId);
        }

        // Remove trailing comma
        updateExpression.setLength(updateExpression.length() - 1);

        UpdateItemRequest updateItemRequest = UpdateItemRequest.builder()
                .tableName(TABLE_NAME)
                .key(keyMap)
                .updateExpression(updateExpression.toString())
                .expressionAttributeNames(expressionAttributeNames)
                .expressionAttributeValues(expressionAttributeValues)
                .conditionExpression("attribute_exists(pk)") // Ensure the task exists
                .returnValues(ReturnValue.ALL_NEW)
                .build();

        try {
            UpdateItemResponse response = dynamoDbClient.updateItem(updateItemRequest);
            Map<String, AttributeValue> attributes = response.attributes();

            return TaskResponse.builder()
                    .id(taskId)
                    .title(attributes.get("title") != null ? attributes.get("title").s() : null)
                    .description(attributes.get("description") != null ? attributes.get("description").s() : null)
                    .status(attributes.get("status") != null ? attributes.get("status").s() : null)
                    .createdAt(attributes.get("createdAt") != null ? attributes.get("createdAt").s() : null)
                    .dueDate(attributes.get("dueDate") != null ? attributes.get("dueDate").s() : null)
                    .build();
        } catch (ConditionalCheckFailedException e) {
            throw new TaskNotFoundException("Task not found with ID: " + taskId + " for user: " + userId);
        }
    }

    public void deleteTask(String userId, String taskId) {
        userService.getUser(userId);

        String taskPk = Task.generatePartitionKey(userId);
        String taskSk = Task.generateSortKey(taskId);

        Expression condition = Expression.builder()
                .expression("attribute_exists(pk)")
                .build();

        DeleteItemEnhancedRequest deleteRequest = DeleteItemEnhancedRequest.builder()
                .key(Key.builder().partitionValue(taskPk).sortValue(taskSk).build())
                .conditionExpression(condition)
                .build();

        try {
            taskTable.deleteItem(deleteRequest);
        } catch (ConditionalCheckFailedException e) {
            throw new TaskNotFoundException("Task not found with ID: " + taskId + " for user: " + userId);
        }
    }

    private TaskResponse mapToResponse(Task task, String taskId) {
        return TaskResponse.builder()
                .id(taskId)
                .title(task.getTitle())
                .description(task.getDescription())
                .status(task.getStatus())
                .createdAt(task.getCreatedAt())
                .dueDate(task.getDueDate())
                .build();
    }
}
