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
import static org.junit.jupiter.api.Assertions.assertNotEquals;

// Дополнительные операции ТЗ 3.7: просмотр исходящих заявок и отмена отправленной заявки.
class FriendRequestOptionalTest {
    private static final long SENDER = 2;
    private static final long RECIPIENT = 3;
    private static final long OTHER_USER = 4;

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @TempDir
    Path dbDirectory;

    @Test
    void outgoingListsSentRequestsWithStatus() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            long requestId = send(server, SENDER, RECIPIENT).path("id").asLong();

            JsonNode outgoing = outgoing(server, SENDER);
            assertEquals(1, outgoing.size());
            assertEquals(requestId, outgoing.get(0).path("id").asLong());
            assertEquals(RECIPIENT, outgoing.get(0).path("addresseeId").asLong());
            assertEquals("pending", outgoing.get(0).path("status").asText());
            assertEquals(json.createArrayNode(), outgoing(server, RECIPIENT));

            decide(server, RECIPIENT, requestId, "accept", 200);
            assertEquals("accepted", outgoing(server, SENDER).get(0).path("status").asText());
        }
    }

    @Test
    void cancelPendingFreesPairAndAllowsNewRequest() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            long first = send(server, SENDER, RECIPIENT).path("id").asLong();

            JsonNode cancelled = cancel(server, SENDER, first, 200);
            assertEquals("cancelled", cancelled.path("status").asText());
            assertEquals(json.createArrayNode(), incoming(server, RECIPIENT));

            JsonNode repeated = cancel(server, SENDER, first, 200);
            assertEquals("cancelled", repeated.path("status").asText());

            long second = send(server, SENDER, RECIPIENT).path("id").asLong();
            assertNotEquals(first, second);
            assertEquals("pending", outgoing(server, SENDER).get(1).path("status").asText());
            assertEquals(1, incoming(server, RECIPIENT).size());
        }
    }

    @Test
    void cancelOnlySenderAndOnlyPending() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            long requestId = send(server, SENDER, RECIPIENT).path("id").asLong();

            JsonNode forbidden = cancel(server, OTHER_USER, requestId, 403);
            assertEquals("FORBIDDEN", forbidden.path("code").asText());

            decide(server, RECIPIENT, requestId, "accept", 200);
            JsonNode conflict = cancel(server, SENDER, requestId, 409);
            assertEquals("DECISION_ALREADY_FINAL", conflict.path("code").asText());
            assertEquals(1, friends(server, SENDER).size());
        }
    }

    private JsonNode send(App.RunningServer server, long senderId, long addresseeId) throws Exception {
        HttpRequest request = request(server, senderId, "/friend-requests")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"addresseeId\":" + addresseeId + "}"))
                .build();
        return expectStatus(request, 200);
    }

    private JsonNode cancel(App.RunningServer server, long userId, long requestId, int expected) throws Exception {
        HttpRequest request = request(server, userId, "/friend-requests/" + requestId + "/cancel")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return expectStatus(request, expected);
    }

    private JsonNode decide(App.RunningServer server, long userId, long requestId, String action, int expected) throws Exception {
        HttpRequest request = request(server, userId, "/friend-requests/" + requestId + "/" + action)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return expectStatus(request, expected);
    }

    private JsonNode outgoing(App.RunningServer server, long userId) throws Exception {
        return get(server, userId, "/friend-requests/outgoing");
    }

    private JsonNode incoming(App.RunningServer server, long userId) throws Exception {
        return get(server, userId, "/friend-requests/incoming");
    }

    private JsonNode friends(App.RunningServer server, long userId) throws Exception {
        return get(server, userId, "/friends");
    }

    private JsonNode get(App.RunningServer server, long userId, String path) throws Exception {
        return expectStatus(request(server, userId, path).GET().build(), 200);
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
