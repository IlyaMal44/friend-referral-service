package org.friendreferral;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class FriendRequestApiTest {
    private static final long SENDER = 2;
    private static final long RECIPIENT = 3;
    private static final long OTHER_USER = 4;
    private static final String REQUESTS = "/friend-requests";

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @TempDir
    Path dbDirectory;

    @Test
    void sendsPendingRequestVisibleOnlyToRecipient() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode sent = send(server, SENDER, RECIPIENT);

            assertTrue(sent.path("id").isIntegralNumber());
            assertTrue(sent.path("id").asLong() > 0);
            assertEquals(SENDER, sent.path("senderId").asLong());
            assertEquals(RECIPIENT, sent.path("addresseeId").asLong());
            assertEquals("pending", sent.path("status").asText());

            assertEquals(json.createArrayNode().add(sent), incoming(server, RECIPIENT));
            assertEquals(json.createArrayNode(), incoming(server, SENDER));
            assertEquals(json.createArrayNode(), incoming(server, OTHER_USER));
        }
    }

    @Test
    void repeatedSendReturnsSameRequestId() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode first = send(server, SENDER, RECIPIENT);
            JsonNode repeated = send(server, SENDER, RECIPIENT);

            assertEquals(first.get("id"), repeated.get("id"));
            assertEquals("pending", repeated.path("status").asText());
            assertEquals(json.createArrayNode().add(first), incoming(server, RECIPIENT));
        }
    }

    @Test
    void oppositeRequestReturnsConflictAndKeepsOriginalRequest() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode first = send(server, SENDER, RECIPIENT);

            HttpRequest oppositeRequest = postFriendRequest(server, RECIPIENT, SENDER);
            JsonNode error = expectStatus(oppositeRequest, 409);

            assertEquals("OPPOSITE_REQUEST_PENDING", error.path("code").asText());
            assertEquals(json.createArrayNode().add(first), incoming(server, RECIPIENT));
            assertEquals(json.createArrayNode(), incoming(server, SENDER));
        }
    }

    @Test
    void recipientAcceptsRequestAndBothUsersBecomeFriends() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode pending = send(server, SENDER, RECIPIENT);
            long requestId = pending.path("id").asLong();

            JsonNode accepted = decide(server, RECIPIENT, requestId, "accept", 200);

            assertEquals(requestId, accepted.path("id").asLong());
            assertEquals("accepted", accepted.path("status").asText());
            assertEquals(json.createArrayNode(), incoming(server, RECIPIENT));
            assertEquals(json.readTree("[{\"id\":3,\"login\":\"user3\"}]"), friends(server, SENDER));
            assertEquals(json.readTree("[{\"id\":2,\"login\":\"user2\"}]"), friends(server, RECIPIENT));
        }
    }

    @Test
    void recipientRejectsRequestAndSenderCanSendAgain() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode pending = send(server, SENDER, RECIPIENT);
            long requestId = pending.path("id").asLong();

            JsonNode rejected = decide(server, RECIPIENT, requestId, "reject", 200);

            assertEquals(requestId, rejected.path("id").asLong());
            assertEquals("rejected", rejected.path("status").asText());
            assertEquals(json.createArrayNode(), incoming(server, RECIPIENT));
            assertEquals(json.createArrayNode(), friends(server, SENDER));
            assertEquals(json.createArrayNode(), friends(server, RECIPIENT));

            JsonNode newRequest = send(server, SENDER, RECIPIENT);
            assertNotEquals(pending.get("id"), newRequest.get("id"));
            assertEquals("pending", newRequest.path("status").asText());
            assertEquals(json.createArrayNode().add(newRequest), incoming(server, RECIPIENT));
        }
    }

    @Test
    void otherUserCannotAcceptOrRejectRequest() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode pending = send(server, SENDER, RECIPIENT);
            long requestId = pending.path("id").asLong();

            JsonNode acceptError = decide(server, OTHER_USER, requestId, "accept", 403);
            JsonNode rejectError = decide(server, OTHER_USER, requestId, "reject", 403);

            assertEquals("FORBIDDEN", acceptError.path("code").asText());
            assertEquals("FORBIDDEN", rejectError.path("code").asText());
            assertEquals(json.createArrayNode().add(pending), incoming(server, RECIPIENT));
            assertEquals(json.createArrayNode(), friends(server, SENDER));
            assertEquals(json.createArrayNode(), friends(server, RECIPIENT));
        }
    }

    @Test
    void repeatedAcceptanceSucceedsAndRejectionReturnsConflict() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            long requestId = send(server, SENDER, RECIPIENT).path("id").asLong();
            JsonNode accepted = decide(server, RECIPIENT, requestId, "accept", 200);

            JsonNode repeated = decide(server, RECIPIENT, requestId, "accept", 200);
            JsonNode error = decide(server, RECIPIENT, requestId, "reject", 409);

            assertEquals("accepted", repeated.path("status").asText());
            assertEquals(accepted, repeated);
            assertEquals("DECISION_ALREADY_FINAL", error.path("code").asText());
            assertEquals(json.readTree("[{\"id\":3,\"login\":\"user3\"}]"), friends(server, SENDER));
            assertEquals(json.readTree("[{\"id\":2,\"login\":\"user2\"}]"), friends(server, RECIPIENT));
        }
    }

    @Test
    void repeatedRejectionSucceedsAndAcceptanceReturnsConflict() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            long requestId = send(server, SENDER, RECIPIENT).path("id").asLong();
            JsonNode rejected = decide(server, RECIPIENT, requestId, "reject", 200);

            JsonNode repeated = decide(server, RECIPIENT, requestId, "reject", 200);
            JsonNode error = decide(server, RECIPIENT, requestId, "accept", 409);

            assertEquals("rejected", repeated.path("status").asText());
            assertEquals(rejected, repeated);
            assertEquals("DECISION_ALREADY_FINAL", error.path("code").asText());
            assertEquals(json.createArrayNode(), friends(server, SENDER));
            assertEquals(json.createArrayNode(), friends(server, RECIPIENT));
        }
    }

    private JsonNode decide(App.RunningServer server, long userId, long requestId,
                            String action, int expectedStatus) throws Exception {
        HttpRequest decisionRequest = request(server, userId, REQUESTS + "/" + requestId + "/" + action)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        return expectStatus(decisionRequest, expectedStatus);
    }

    private JsonNode friends(App.RunningServer server, long userId) throws Exception {
        HttpRequest friendsRequest = request(server, userId, "/friends").GET().build();
        return expectStatus(friendsRequest, 200);
    }

    private JsonNode send(App.RunningServer server, long senderId, long recipientId) throws Exception {
        return expectStatus(postFriendRequest(server, senderId, recipientId), 200);
    }

    private HttpRequest postFriendRequest(App.RunningServer server, long senderId, long recipientId) {
        return request(server, senderId, REQUESTS)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"addresseeId\":" + recipientId + "}"
                ))
                .build();
    }

    private JsonNode incoming(App.RunningServer server, long userId) throws Exception {
        HttpRequest incomingRequest = request(server, userId, REQUESTS + "/incoming")
                .GET()
                .build();

        return expectStatus(incomingRequest, 200);
    }

    private HttpRequest.Builder request(App.RunningServer server, long userId, String path) {
        return HttpRequest.newBuilder(URI.create(server.baseUrl() + path))
                .header("X-User-Id", Long.toString(userId))
                .timeout(Duration.ofSeconds(10));
    }

    private JsonNode expectStatus(HttpRequest request, int expectedStatus) throws Exception {
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(expectedStatus, response.statusCode(), response::body);
        return json.readTree(response.body());
    }
}