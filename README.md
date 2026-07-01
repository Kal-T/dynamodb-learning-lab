# DynamoDB Learning Lab

A Spring Boot 4 + Java 21 laboratory project demonstrating Amazon DynamoDB Single-Table Design, GSI queries, true partial updates via low-level expressions, cursor-based pagination, and optimistic locking.

---

## 1. Local Setup

### Start DynamoDB Local
Ensure DynamoDB Local is running on port `8000`. You can start it via Docker:
```bash
docker run -p 8000:8000 amazon/dynamodb-local
```

### Create the Table
Run the following command to create `AppTable` with `GSI1` enabled:
```bash
aws dynamodb create-table \
    --table-name AppTable \
    --attribute-definitions \
        AttributeName=pk,AttributeType=S \
        AttributeName=sk,AttributeType=S \
        AttributeName=gsi1pk,AttributeType=S \
        AttributeName=gsi1sk,AttributeType=S \
    --key-schema \
        AttributeName=pk,KeyType=HASH \
        AttributeName=sk,KeyType=RANGE \
    --global-secondary-indexes \
        "[
            {
                \"IndexName\": \"GSI1\",
                \"KeySchema\": [
                    {\"AttributeName\": \"gsi1pk\", \"KeyType\": \"HASH\"},
                    {\"AttributeName\": \"gsi1sk\", \"KeyType\": \"RANGE\"}
                ],
                \"Projection\": {
                    \"ProjectionType\": \"ALL\"
                },
                \"ProvisionedThroughput\": {
                    \"ReadCapacityUnits\": 5,
                    \"WriteCapacityUnits\": 5
                }
            }
        ]" \
    --billing-mode PROVISIONED \
    --provisioned-throughput ReadCapacityUnits=5,WriteCapacityUnits=5 \
    --endpoint-url http://localhost:8000
```

---

## 2. Run the Application
Start the Spring Boot server with the `local` profile:
```bash
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

---

## 3. Testing Optimistic Locking (Concurrent Updates)

Follow these steps using `curl` to demonstrate that a concurrent update fails with `409 Conflict` if the version does not match.

### Step 3.1: Create a User
```bash
curl -X POST http://localhost:8080/users \
  -H "Content-Type: application/json" \
  -d '{"name": "Alice", "email": "alice@example.com"}'
```
**Response Example:**
```json
{
  "id": "1c7a8b65-e92c-49a7-8f55-12a83bd83017",
  "name": "Alice",
  "email": "alice@example.com"
}
```
*(Copy the user's `id` from the response; we'll call it `<userId>`)*

### Step 3.2: Create a Task
```bash
curl -X POST http://localhost:8080/users/<userId>/tasks \
  -H "Content-Type: application/json" \
  -d '{"title": "Initial Task", "description": "Optimistic lock test", "status": "PENDING"}'
```
**Response Example:**
```json
{
  "id": "76fa78bd-991f-4efc-8b89-a2a4773cbb7b",
  "title": "Initial Task",
  "description": "Optimistic lock test",
  "status": "PENDING",
  "createdAt": "2026-07-01T04:23:12Z",
  "dueDate": null,
  "version": 1
}
```
*(Copy the task `id` and the current `version`, which is `1`)*

### Step 3.3: First Update (Succeeds)
Simulate user A updating the task title using version `1`:
```bash
curl -X PUT http://localhost:8080/users/<userId>/tasks/<taskId> \
  -H "Content-Type: application/json" \
  -d '{"title": "Updated Title by A", "version": 1}'
```
**Response Example:**
```json
{
  "id": "76fa78bd-991f-4efc-8b89-a2a4773cbb7b",
  "title": "Updated Title by A",
  "description": "Optimistic lock test",
  "status": "PENDING",
  "createdAt": "2026-07-01T04:23:12Z",
  "dueDate": null,
  "version": 2
}
```
*Note that the version has now incremented to `2`.*

### Step 3.4: Concurrent Second Update (Fails)
Simulate user B, who read version `1` earlier, trying to update the status of the task using the stale version `1`:
```bash
curl -X PUT http://localhost:8080/users/<userId>/tasks/<taskId> \
  -H "Content-Type: application/json" \
  -d '{"status": "IN_PROGRESS", "version": 1}'
```
**Response Example (HTTP 409 Conflict):**
```json
{
  "timestamp": "2026-07-01T13:20:14.123",
  "status": 409,
  "error": "Conflict",
  "message": "Task version mismatch. The task was updated by another process. Please reload and try again."
}
```
*The update failed as expected because the database version (`2`) is ahead of the client's submitted version (`1`).*

---

## 4. Enabling Time-To-Live (TTL)

### CLI Command to Enable TTL
Run this command to tell DynamoDB to watch the `ttl` attribute for item expiration:
```bash
aws dynamodb update-time-to-live \
    --table-name AppTable \
    --time-to-live-specification Enabled=true,AttributeName=ttl \
    --endpoint-url http://localhost:8000
```

### DynamoDB Local Limitation
> [!IMPORTANT]
> **DynamoDB Local does NOT automatically delete expired TTL items.** 
> While the real DynamoDB service runs a background scanner that typically deletes expired items within 48 hours of expiration, this background deletion process is **not simulated in DynamoDB Local**. 
> Therefore, expired items will remain in your local database unless you delete them manually. This is a known limitation of the local testing environment.
