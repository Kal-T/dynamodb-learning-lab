package com.learning.dynamodb.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.NoArgsConstructor;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbAttribute;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbPartitionKey;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSecondaryPartitionKey;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSecondarySortKey;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSortKey;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbVersionAttribute;

/**
 * Represents a Task entity in the single-table design.
 *
 * <h3>Why Single-Table Design?</h3>
 * By co-locating the {@code Task} items under the same partition key as their owning {@code User} ({@code USER#<userId>}),
 * we can retrieve both the user details and all of their tasks in a single query.
 *
 * <h3>GSI1 (Global Secondary Index)</h3>
 * While the primary access pattern is querying tasks by user (via PK {@code USER#<userId>}), we also have a secondary
 * access pattern: querying tasks by their status (e.g., "PENDING") across all users, sorted by creation date.
 *
 * To support this without doing a costly Table Scan, we define:
 * <ul>
 *   <li>{@code GSI1}: A Global Secondary Index.</li>
 *   <li>{@code gsi1pk} (Partition Key): {@code STATUS#<status>}.</li>
 *   <li>{@code gsi1sk} (Sort Key): {@code TASK#<createdAt>}.</li>
 * </ul>
 *
 * <h3>Key Mapping</h3>
 * <ul>
 *   <li>PK: {@code USER#<userId>}</li>
 *   <li>SK: {@code TASK#<taskId>}</li>
 *   <li>GSI1PK: {@code STATUS#<status>}</li>
 *   <li>GSI1SK: {@code TASK#<createdAt>}</li>
 * </ul>
 */
@DynamoDbBean
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Task {

    private String pk; // USER#<userId>
    private String sk; // TASK#<taskId>
    private String title;
    private String description;
    private String status;
    private String createdAt;
    private String dueDate;
    private Long version;

    // GSI1 Attributes
    private String gsi1pk; // STATUS#<status>
    private String gsi1sk; // TASK#<createdAt>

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

    @DynamoDbAttribute("title")
    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    @DynamoDbAttribute("description")
    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    @DynamoDbAttribute("status")
    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    @DynamoDbAttribute("createdAt")
    public String getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(String createdAt) {
        this.createdAt = createdAt;
    }

    @DynamoDbAttribute("dueDate")
    public String getDueDate() {
        return dueDate;
    }

    public void setDueDate(String dueDate) {
        this.dueDate = dueDate;
    }

    @DynamoDbVersionAttribute
    @DynamoDbAttribute("version")
    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    @DynamoDbSecondaryPartitionKey(indexNames = "GSI1")
    @DynamoDbAttribute("gsi1pk")
    public String getGsi1pk() {
        return gsi1pk;
    }

    public void setGsi1pk(String gsi1pk) {
        this.gsi1pk = gsi1pk;
    }

    @DynamoDbSecondarySortKey(indexNames = "GSI1")
    @DynamoDbAttribute("gsi1sk")
    public String getGsi1sk() {
        return gsi1sk;
    }

    public void setGsi1sk(String gsi1sk) {
        this.gsi1sk = gsi1sk;
    }

    // Helper methods for key generation
    public static String generatePartitionKey(String userId) {
        return "USER#" + userId;
    }

    public static String generateSortKey(String taskId) {
        return "TASK#" + taskId;
    }

    public static String generateGsi1PartitionKey(String status) {
        return "STATUS#" + status;
    }

    public static String generateGsi1SortKey(String createdAt) {
        return "TASK#" + createdAt;
    }
}
