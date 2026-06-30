package com.learning.dynamodb.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.NoArgsConstructor;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbAttribute;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbPartitionKey;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSortKey;

/**
 * Represents a User entity in the single-table design.
 *
 * <h3>Why Single-Table Design?</h3>
 * In DynamoDB, relation-like operations (joins) are not supported. In a traditional multi-table design,
 * fetching a User and all of their Tasks would require two separate round-trips to DynamoDB.
 *
 * By using Single-Table Design:
 * <ul>
 *   <li>We co-locate the {@code User} item and all of their {@code Task} items in the same physical partition.</li>
 *   <li>The Partition Key (PK) for both is {@code USER#<userId>}.</li>
 *   <li>A single Query operation on {@code PK = USER#<userId>} can retrieve the User profile
 *       AND all of their Tasks in a single round-trip (pre-joining the data).</li>
 *   <li>This reduces latency, optimizes throughput, and scales efficiently regardless of the volume of data.</li>
 * </ul>
 *
 * <h3>Key Mapping</h3>
 * <ul>
 *   <li>PK: {@code USER#<userId>}</li>
 *   <li>SK: {@code USER#<userId>}</li>
 * </ul>
 */
@DynamoDbBean
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class User {

    private String pk; // USER#<userId>
    private String sk; // USER#<userId>
    private String email;
    private String name;

    @DynamoDbPartitionKey
    @DynamoDbAttribute("pk")
    public String getPk() {
        return pk;
    }

    public void setPk(String pk) {
        this.pk = pk;
    }

    @DynamoDbSortKey
    @DynamoDbAttribute("sk")
    public String getSk() {
        return sk;
    }

    public void setSk(String sk) {
        this.sk = sk;
    }

    @DynamoDbAttribute("email")
    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    @DynamoDbAttribute("name")
    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    /**
     * Helper method to generate the partition and sort key.
     */
    public static String generateKey(String userId) {
        return "USER#" + userId;
    }
}
