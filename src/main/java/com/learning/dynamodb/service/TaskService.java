package com.learning.dynamodb.service;

import com.learning.dynamodb.dto.TaskCreateRequest;
import com.learning.dynamodb.dto.TaskResponse;
import com.learning.dynamodb.dto.TaskUpdateRequest;
import com.learning.dynamodb.exception.TaskNotFoundException;
import com.learning.dynamodb.exception.TaskVersionMismatchException;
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
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;
import software.amazon.awssdk.enhanced.dynamodb.model.TransactWriteItemsEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.TransactUpdateItemEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.TransactPutItemEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.BatchWriteItemEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.WriteBatch;
import software.amazon.awssdk.enhanced.dynamodb.model.BatchWriteResult;
import software.amazon.awssdk.enhanced.dynamodb.model.BatchGetItemEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.ReadBatch;
import software.amazon.awssdk.enhanced.dynamodb.model.BatchGetResultPageIterable;

import com.learning.dynamodb.dto.PaginatedResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import software.amazon.awssdk.enhanced.dynamodb.model.Page;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.ArrayList;

@Service
public class TaskService {

    private static final String TABLE_NAME = "AppTable";
    private final DynamoDbEnhancedClient enhancedClient;
    private final DynamoDbTable<Task> taskTable;
    private final DynamoDbClient dynamoDbClient;
    private final UserService userService;
    private final ObjectMapper objectMapper;

    public TaskService(DynamoDbEnhancedClient enhancedClient, DynamoDbClient dynamoDbClient, UserService userService, ObjectMapper objectMapper) {
        this.enhancedClient = enhancedClient;
        this.taskTable = enhancedClient.table(TABLE_NAME, TableSchema.fromBean(Task.class));
        this.dynamoDbClient = dynamoDbClient;
        this.userService = userService;
        this.objectMapper = objectMapper;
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
                .version(1L) // Initialize version to 1 for optimistic locking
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
    public PaginatedResponse<TaskResponse> listTasks(String userId, String status, Integer limit, String nextToken) {
        userService.getUser(userId);

        QueryEnhancedRequest.Builder requestBuilder = QueryEnhancedRequest.builder()
                .queryConditional(QueryConditional.sortBeginsWith(
                        Key.builder()
                                .partitionValue(Task.generatePartitionKey(userId))
                                .sortValue("TASK#")
                                .build()
                ));

        if (limit != null) {
            requestBuilder.limit(limit);
        }

        Map<String, AttributeValue> startKey = decodeNextToken(nextToken);
        if (startKey != null) {
            requestBuilder.exclusiveStartKey(startKey);
        }

        if (status != null) {
            // Apply a FilterExpression to filter results on the server-side
            Expression filterExpression = Expression.builder()
                    .expression("#s = :statusVal")
                    .expressionNames(Map.of("#s", "status"))
                    .expressionValues(Map.of(":statusVal", AttributeValue.builder().s(status).build()))
                    .build();
            requestBuilder.filterExpression(filterExpression);
        }

        var iterator = taskTable.query(requestBuilder.build()).pages().iterator();
        if (!iterator.hasNext()) {
            return new PaginatedResponse<>(List.of(), null);
        }

        Page<Task> page = iterator.next();
        List<TaskResponse> taskResponses = page.items().stream()
                .map(task -> {
                    String taskId = task.getSk().substring(5); // Remove "TASK#" prefix
                    return mapToResponse(task, taskId);
                })
                .collect(Collectors.toList());

        String token = encodeNextToken(page.lastEvaluatedKey());
        return new PaginatedResponse<>(taskResponses, token);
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
    public PaginatedResponse<TaskResponse> getTasksByStatus(String status, Integer limit, String nextToken) {
        DynamoDbIndex<Task> gsi1 = taskTable.index("GSI1");

        QueryConditional queryConditional = QueryConditional.keyEqualTo(
                Key.builder()
                        .partitionValue(Task.generateGsi1PartitionKey(status))
                        .build()
        );

        QueryEnhancedRequest.Builder queryRequestBuilder = QueryEnhancedRequest.builder()
                .queryConditional(queryConditional)
                .scanIndexForward(false); // Sort descending by GSI1 Sort Key (TASK#<createdAt>)

        if (limit != null) {
            queryRequestBuilder.limit(limit);
        }

        Map<String, AttributeValue> startKey = decodeNextToken(nextToken);
        if (startKey != null) {
            queryRequestBuilder.exclusiveStartKey(startKey);
        }

        var iterator = gsi1.query(queryRequestBuilder.build()).pages().iterator();
        if (!iterator.hasNext()) {
            return new PaginatedResponse<>(List.of(), null);
        }

        Page<Task> page = iterator.next();
        List<TaskResponse> taskResponses = page.items().stream()
                .map(task -> {
                    String taskId = task.getSk().substring(5); // Remove "TASK#" prefix
                    return mapToResponse(task, taskId);
                })
                .collect(Collectors.toList());

        String token = encodeNextToken(page.lastEvaluatedKey());
        return new PaginatedResponse<>(taskResponses, token);
    }

    /**
     * Performs a true partial update of a Task using an UpdateExpression.
     * Note: If the status is updated, we also update the GSI1 Partition Key (gsi1pk)
     * to keep the index synchronized.
     */
    public TaskResponse updateTask(String userId, String taskId, TaskUpdateRequest request) {
        userService.getUser(userId);

        if (request.getVersion() == null) {
            throw new IllegalArgumentException("Version is required for optimistic locking");
        }

        String taskPk = Task.generatePartitionKey(userId);
        String taskSk = Task.generateSortKey(taskId);

        Map<String, AttributeValue> keyMap = Map.of(
                "pk", AttributeValue.builder().s(taskPk).build(),
                "sk", AttributeValue.builder().s(taskSk).build()
        );

        StringBuilder updateExpression = new StringBuilder("SET");
        Map<String, String> expressionAttributeNames = new HashMap<>();
        Map<String, AttributeValue> expressionAttributeValues = new HashMap<>();

        // Always increment version for optimistic locking
        updateExpression.append(" #v = #v + :one,");
        expressionAttributeNames.put("#v", "version");
        expressionAttributeValues.put(":one", AttributeValue.builder().n("1").build());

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
        if (expressionAttributeValues.size() <= 1) { // only has version :one
            return getTask(userId, taskId);
        }

        // Remove trailing comma
        updateExpression.setLength(updateExpression.length() - 1);

        // Optimistic locking condition: task exists and version matches
        String condition = "attribute_exists(pk) AND #v = :expectedVersion";
        expressionAttributeValues.put(":expectedVersion", AttributeValue.builder().n(String.valueOf(request.getVersion())).build());

        UpdateItemRequest updateItemRequest = UpdateItemRequest.builder()
                .tableName(TABLE_NAME)
                .key(keyMap)
                .updateExpression(updateExpression.toString())
                .expressionAttributeNames(expressionAttributeNames)
                .expressionAttributeValues(expressionAttributeValues)
                .conditionExpression(condition)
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
                    .version(attributes.get("version") != null ? Long.valueOf(attributes.get("version").n()) : null)
                    .build();
        } catch (ConditionalCheckFailedException e) {
            // Differentiate between TaskNotFound and VersionMismatch
            try {
                getTask(userId, taskId); // throws TaskNotFoundException if missing
                throw new TaskVersionMismatchException("Task version mismatch. The task was updated by another process. Please reload and try again.");
            } catch (TaskNotFoundException notFound) {
                throw notFound;
            }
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

    private String encodeNextToken(Map<String, AttributeValue> lastEvaluatedKey) {
        if (lastEvaluatedKey == null || lastEvaluatedKey.isEmpty()) {
            return null;
        }
        try {
            Map<String, String> simpleMap = lastEvaluatedKey.entrySet().stream()
                    .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().s()));
            String json = objectMapper.writeValueAsString(simpleMap);
            return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new RuntimeException("Failed to encode pagination token", e);
        }
    }

    private Map<String, AttributeValue> decodeNextToken(String nextToken) {
        if (nextToken == null || nextToken.trim().isEmpty()) {
            return null;
        }
        try {
            byte[] decodedBytes = Base64.getDecoder().decode(nextToken);
            String json = new String(decodedBytes, StandardCharsets.UTF_8);
            @SuppressWarnings("unchecked")
            Map<String, String> simpleMap = objectMapper.readValue(json, Map.class);
            return simpleMap.entrySet().stream()
                    .collect(Collectors.toMap(Map.Entry::getKey, e -> AttributeValue.builder().s(e.getValue()).build()));
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid pagination token", e);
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
                .version(task.getVersion())
                .build();
    }

    /**
     * Why can DynamoDB batch operations partially fail (UnprocessedItems)?
     *
     * <p>In traditional relational databases, a batch operation runs inside a transaction:
     * if any statement fails, the entire transaction is rolled back. In contrast, DynamoDB's
     * {@code BatchWriteItem} and {@code BatchGetItem} are non-transactional: they execute each write or read
     * request in the batch independently.</p>
     *
     * <p>A batch operation can partially succeed and return "unprocessed" items due to:</p>
     * <ol>
     *   <li><b>Provisioned Throughput Exceeded (Throttling):</b> If a partition has high traffic and there
     *       are not enough Read/Write Capacity Units (RCUs/WCUs) allocated, DynamoDB will throttle some
     *       of the requests in the batch and return them as {@code UnprocessedItems}.</li>
     *   <li><b>Request Size Limits:</b> A batch write request is limited to 25 items or 16MB. If processing the
     *       entire batch takes too long or exceeds storage partition internal limits, the remaining keys/items
     *       are returned unprocessed.</li>
     *   <li><b>Temporary Storage Node Latency:</b> If a storage node goes cold or is under heavy load, requests
     *       sent to that node might time out, causing them to be returned unprocessed.</li>
     * </ol>
     *
     * <p><b>Client Retry Strategy:</b></p>
     * <p>By returning unprocessed items instead of throwing a hard error, DynamoDB delegates the retry
     * responsibility to the application layer. The client should wait briefly (typically using exponential backoff)
     * and retry only the unprocessed items. This allows target partitions time to recover from spikes.</p>
     */
    public List<TaskResponse> batchCreateTasks(String userId, List<TaskCreateRequest> requests) {
        userService.getUser(userId);

        if (requests.size() > 25) {
            throw new IllegalArgumentException("Batch write size cannot exceed 25 items");
        }

        List<Task> tasks = requests.stream().map(req -> {
            String taskId = UUID.randomUUID().toString();
            String createdAt = Instant.now().toString();
            return Task.builder()
                    .pk(Task.generatePartitionKey(userId))
                    .sk(Task.generateSortKey(taskId))
                    .title(req.getTitle())
                    .description(req.getDescription())
                    .status(req.getStatus())
                    .createdAt(createdAt)
                    .dueDate(req.getDueDate())
                    .gsi1pk(Task.generateGsi1PartitionKey(req.getStatus()))
                    .gsi1sk(Task.generateGsi1SortKey(createdAt))
                    .version(1L)
                    .build();
        }).collect(Collectors.toList());

        List<Task> itemsToWrite = new ArrayList<>(tasks);
        int maxRetries = 3;
        int attempt = 0;
        long delayMs = 100;

        while (!itemsToWrite.isEmpty() && attempt < maxRetries) {
            BatchWriteResult result = executeBatchWrite(itemsToWrite);
            List<Task> unprocessed = result.unprocessedPutItemsForTable(taskTable);
            itemsToWrite = unprocessed;

            if (!itemsToWrite.isEmpty()) {
                attempt++;
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException("Batch write retry interrupted", e);
                }
                delayMs *= 2; // Exponential backoff
            }
        }

        if (!itemsToWrite.isEmpty()) {
            throw new RuntimeException("Failed to write all tasks in batch after retries. Unprocessed count: " + itemsToWrite.size());
        }

        return tasks.stream()
                .map(task -> mapToResponse(task, task.getSk().substring(5)))
                .collect(Collectors.toList());
    }

    private BatchWriteResult executeBatchWrite(List<Task> tasks) {
        BatchWriteItemEnhancedRequest.Builder requestBuilder = BatchWriteItemEnhancedRequest.builder();
        WriteBatch.Builder<Task> writeBatchBuilder = WriteBatch.builder(Task.class)
                .mappedTableResource(taskTable);

        for (Task task : tasks) {
            writeBatchBuilder.addPutItem(task);
        }

        requestBuilder.addWriteBatch(writeBatchBuilder.build());
        return enhancedClient.batchWriteItem(requestBuilder.build());
    }

    public List<TaskResponse> batchGetTasks(String userId, List<String> taskIds) {
        userService.getUser(userId);

        if (taskIds.isEmpty()) {
            return List.of();
        }

        if (taskIds.size() > 100) {
            throw new IllegalArgumentException("Batch get size cannot exceed 100 items");
        }

        BatchGetItemEnhancedRequest.Builder requestBuilder = BatchGetItemEnhancedRequest.builder();
        ReadBatch.Builder<Task> readBatchBuilder = ReadBatch.builder(Task.class)
                .mappedTableResource(taskTable);

        for (String taskId : taskIds) {
            readBatchBuilder.addGetItem(Key.builder()
                    .partitionValue(Task.generatePartitionKey(userId))
                    .sortValue(Task.generateSortKey(taskId))
                    .build());
        }

        requestBuilder.addReadBatch(readBatchBuilder.build());
        BatchGetResultPageIterable results = enhancedClient.batchGetItem(requestBuilder.build());

        List<Task> foundTasks = new ArrayList<>();
        results.resultsForTable(taskTable).forEach(foundTasks::add);

        return foundTasks.stream()
                .map(task -> mapToResponse(task, task.getSk().substring(5)))
                .collect(Collectors.toList());
    }

    /**
     * Completes and archives a task atomically using DynamoDB Transactions (TransactWriteItems).
     *
     * <p><b>Difference between TransactWriteItems and BatchWriteItem:</b></p>
     *
     * <ol>
     *   <li><b>Atomicity (All-or-Nothing):</b>
     *     <ul>
     *       <li><b>TransactWriteItems (Used Here):</b> Executes multiple write operations (up to 100)
     *           atomically. If any of the operations fail (e.g. version check mismatch, condition check fail,
     *           throughput exceeded), the entire transaction is rolled back and no changes are committed.</li>
     *       <li><b>BatchWriteItem:</b> Does NOT provide atomicity. It runs up to 25 writes independently.
     *           Some can succeed while others fail, leaving the application to handle partial success states.</li>
     *     </ul>
     *   </li>
     *   <li><b>Cost & Performance:</b>
     *     <ul>
     *       <li><b>TransactWriteItems:</b> Consumes DOUBLE the Write Capacity Units (WCUs) of a standard write
     *           (2 WCUs per KB). It also exhibits slightly higher latency due to a coordinated two-phase commit protocol.</li>
     *       <li><b>BatchWriteItem:</b> Consumes standard WCU rates (1 WCU per KB) and is optimized for maximum
     *           throughput and speed.</li>
     *     </ul>
     *   </li>
     *   <li><b>Isolation & Consistency:</b>
     *     <ul>
     *       <li><b>TransactWriteItems:</b> Provides full ACID transaction isolation. Readers will never see partial
     *           writes (dirty reads) of the transaction.</li>
     *       <li><b>BatchWriteItem:</b> Writes are eventually visible individually. There is no isolation boundary.</li>
     *     </ul>
     *   </li>
     * </ol>
     */
    public TaskResponse completeAndArchiveTask(String userId, String taskId) {
        userService.getUser(userId);

        // Fetch task to get current properties and version for optimistic lock check
        TaskResponse existingTask = getTask(userId, taskId);

        String taskPk = Task.generatePartitionKey(userId);
        String taskSk = Task.generateSortKey(taskId);

        // 1. Prepare completed task item
        Task updatedTask = Task.builder()
                .pk(taskPk)
                .sk(taskSk)
                .title(existingTask.getTitle())
                .description(existingTask.getDescription())
                .status("COMPLETED")
                .createdAt(existingTask.getCreatedAt())
                .dueDate(existingTask.getDueDate())
                .gsi1pk(Task.generateGsi1PartitionKey("COMPLETED"))
                .gsi1sk(Task.generateGsi1SortKey(existingTask.getCreatedAt()))
                .version(existingTask.getVersion() + 1) // Increment version
                .build();

        // 2. Prepare archive copy item
        Task archiveTask = Task.builder()
                .pk("ARCHIVE#" + userId)
                .sk(taskSk)
                .title(existingTask.getTitle())
                .description(existingTask.getDescription())
                .status("COMPLETED")
                .createdAt(existingTask.getCreatedAt())
                .dueDate(existingTask.getDueDate())
                .gsi1pk(null) // Do not project archived item to task status GSI
                .gsi1sk(null)
                .version(1L)
                .build();

        // Ensure task version matches the version we read (Optimistic Lock)
        Expression condition = Expression.builder()
                .expression("version = :expectedVersion")
                .expressionValues(Map.of(":expectedVersion", AttributeValue.builder().n(String.valueOf(existingTask.getVersion())).build()))
                .build();

        TransactWriteItemsEnhancedRequest transactRequest = TransactWriteItemsEnhancedRequest.builder()
                .addUpdateItem(taskTable, TransactUpdateItemEnhancedRequest.builder(Task.class)
                        .item(updatedTask)
                        .conditionExpression(condition)
                        .build())
                .addPutItem(taskTable, TransactPutItemEnhancedRequest.builder(Task.class)
                        .item(archiveTask)
                        .build())
                .build();

        try {
            enhancedClient.transactWriteItems(transactRequest);
        } catch (TransactionCanceledException e) {
            throw new TaskVersionMismatchException("Could not complete and archive task. The task version has changed or the task does not exist.");
        }

        return mapToResponse(updatedTask, taskId);
    }
}
