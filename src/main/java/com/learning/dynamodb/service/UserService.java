package com.learning.dynamodb.service;

import com.learning.dynamodb.dto.UserCreateRequest;
import com.learning.dynamodb.dto.UserResponse;
import com.learning.dynamodb.dto.UserUpdateRequest;
import com.learning.dynamodb.exception.UserAlreadyExistsException;
import com.learning.dynamodb.exception.UserNotFoundException;
import com.learning.dynamodb.model.User;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Expression;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.model.DeleteItemEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.PutItemEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.ScanEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class UserService {

    private static final String TABLE_NAME = "AppTable";
    private final DynamoDbTable<User> userTable;
    private final DynamoDbClient dynamoDbClient;

    public UserService(DynamoDbEnhancedClient enhancedClient, DynamoDbClient dynamoDbClient) {
        this.userTable = enhancedClient.table(TABLE_NAME, TableSchema.fromBean(User.class));
        this.dynamoDbClient = dynamoDbClient;
    }

    public UserResponse createUser(UserCreateRequest request) {
        String userId = UUID.randomUUID().toString();
        String userKey = User.generateKey(userId);

        User user = User.builder()
                .pk(userKey)
                .sk(userKey)
                .name(request.getName())
                .email(request.getEmail())
                .build();

        // Prevent overwriting if the user key already exists
        Expression condition = Expression.builder()
                .expression("attribute_not_exists(pk)")
                .build();

        PutItemEnhancedRequest<User> putRequest = PutItemEnhancedRequest.builder(User.class)
                .item(user)
                .conditionExpression(condition)
                .build();

        try {
            userTable.putItem(putRequest);
        } catch (ConditionalCheckFailedException e) {
            throw new UserAlreadyExistsException("User already exists with ID: " + userId);
        }

        return mapToResponse(user, userId);
    }

    public UserResponse getUser(String id) {
        String userKey = User.generateKey(id);
        Key key = Key.builder()
                .partitionValue(userKey)
                .sortValue(userKey)
                .build();

        User user = userTable.getItem(key);
        if (user == null) {
            throw new UserNotFoundException("User not found with ID: " + id);
        }

        return mapToResponse(user, id);
    }

    /**
     * Performs a true partial update using low-level DynamoDB UpdateItem with an UpdateExpression,
     * ensuring we do not overwrite other fields with null or perform a full PutItem.
     */
    public UserResponse updateUser(String id, UserUpdateRequest request) {
        String userKey = User.generateKey(id);

        Map<String, AttributeValue> keyMap = Map.of(
                "pk", AttributeValue.builder().s(userKey).build(),
                "sk", AttributeValue.builder().s(userKey).build()
        );

        StringBuilder updateExpression = new StringBuilder("SET");
        Map<String, String> expressionAttributeNames = new HashMap<>();
        Map<String, AttributeValue> expressionAttributeValues = new HashMap<>();

        if (request.getName() != null) {
            updateExpression.append(" #n = :name,");
            expressionAttributeNames.put("#n", "name");
            expressionAttributeValues.put(":name", AttributeValue.builder().s(request.getName()).build());
        }

        if (request.getEmail() != null) {
            updateExpression.append(" #e = :email,");
            expressionAttributeNames.put("#e", "email");
            expressionAttributeValues.put(":email", AttributeValue.builder().s(request.getEmail()).build());
        }

        // If no fields are provided to update, just return the existing user
        if (expressionAttributeValues.isEmpty()) {
            return getUser(id);
        }

        // Remove the trailing comma from the SET clause
        updateExpression.setLength(updateExpression.length() - 1);

        UpdateItemRequest updateItemRequest = UpdateItemRequest.builder()
                .tableName(TABLE_NAME)
                .key(keyMap)
                .updateExpression(updateExpression.toString())
                .expressionAttributeNames(expressionAttributeNames)
                .expressionAttributeValues(expressionAttributeValues)
                .conditionExpression("attribute_exists(pk)") // Ensure the user exists
                .returnValues(ReturnValue.ALL_NEW) // Return the updated attributes
                .build();

        try {
            UpdateItemResponse response = dynamoDbClient.updateItem(updateItemRequest);
            Map<String, AttributeValue> attributes = response.attributes();
            
            return UserResponse.builder()
                    .id(id)
                    .name(attributes.get("name") != null ? attributes.get("name").s() : null)
                    .email(attributes.get("email") != null ? attributes.get("email").s() : null)
                    .build();
        } catch (ConditionalCheckFailedException e) {
            throw new UserNotFoundException("User not found with ID: " + id);
        }
    }

    public void deleteUser(String id) {
        String userKey = User.generateKey(id);

        // Ensure the user exists before deleting (condition check)
        Expression condition = Expression.builder()
                .expression("attribute_exists(pk)")
                .build();

        DeleteItemEnhancedRequest deleteRequest = DeleteItemEnhancedRequest.builder()
                .key(Key.builder().partitionValue(userKey).sortValue(userKey).build())
                .conditionExpression(condition)
                .build();

        try {
            userTable.deleteItem(deleteRequest);
        } catch (ConditionalCheckFailedException e) {
            throw new UserNotFoundException("User not found with ID: " + id);
        }
    }

    /**
     * Lists all users in the table using a Scan operation.
     *
     * <p><b>CRITICAL WARNING: Why Scan should be avoided in production</b></p>
     * <ul>
     *   <li><b>Reads entire dataset</b>: Scan reads every single item in the table, regardless of the filter.
     *       In our Single-Table Design, this means DynamoDB scans all User items AND all Task items.</li>
     *   <li><b>Throughput consumption (RCUs)</b>: It consumes Read Capacity Units (RCUs) proportional to the
     *       size of the entire table, not just the filtered results. This can cause severe throttling and massive AWS bills.</li>
     *   <li><b>Performance degrades linearly</b>: The performance of Scan is O(N), where N is the total number of items
     *       in the table. As your dataset grows, queries become slower and more expensive.</li>
     *   <li><b>1MB limit</b>: A single Scan request can only return up to 1MB of data. If the table is larger,
     *       multiple paginated requests are required, creating additional latency.</li>
     * </ul>
     *
     * <i>Recommendation:</i> Use {@code Query} operations on GSIs, or query by specific partition keys.
     */
    public List<UserResponse> listUsers() {
        // Filter out other entity types (like Task) in the single-table design
        Expression filterExpression = Expression.builder()
                .expression("begins_with(sk, :userPrefix)")
                .expressionValues(Map.of(":userPrefix", AttributeValue.builder().s("USER#").build()))
                .build();

        ScanEnhancedRequest scanRequest = ScanEnhancedRequest.builder()
                .filterExpression(filterExpression)
                .build();

        return userTable.scan(scanRequest)
                .items()
                .stream()
                .map(user -> {
                    String userId = user.getPk().substring(5); // Remove "USER#" prefix
                    return mapToResponse(user, userId);
                })
                .collect(Collectors.toList());
    }

    private UserResponse mapToResponse(User user, String userId) {
        return UserResponse.builder()
                .id(userId)
                .name(user.getName())
                .email(user.getEmail())
                .build();
    }
}
