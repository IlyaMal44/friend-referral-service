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

// Края правил заявок из ТЗ 3.1, которых нет в списке синка и в PR #1:
// заявка себе, несуществующий получатель, повторная заявка уже друзьям.
class FriendRequestRulesTest {
    private static final long SENDER = 2;
    private static final long RECIPIENT = 3;

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @TempDir
    Path dbDirectory;

    @Test
    void selfRequestIsBadRequest() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode error = sendExpect(server, SENDER, SENDER, 400);
            assertEquals("SELF_REQUEST", error.path("code").asText());
        }
    }

    @Test
    void unknownAddresseeIsNotFound() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode error = sendExpect(server, SENDER, 999L, 404);
            assertEquals("USER_NOT_FOUND", error.path("code").asText());
        }
    }

    @Test
    void alreadyFriendsIsConflict() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            long requestId = send(server, SENDER, RECIPIENT).path("id").asLong();
            decide(server, RECIPIENT, requestId, "accept", 200);

            JsonNode error = sendExpect(server, SENDER, RECIPIENT, 409);
            assertEquals("ALREADY_FRIENDS", error.path("code").asText());
            assertEquals(1, friends(server, SENDER).size());
        }
    }

    private JsonNode send(App.RunningServer server, long senderId, long addresseeId) throws Exception {
        return sendExpect(server, senderId, addresseeId, 200);
    }

    private JsonNode sendExpect(App.RunningServer server, long senderId, long addresseeId, int expected) throws Exception {
        HttpRequest request = request(server, senderId, "/friend-requests")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"addresseeId\":" + addresseeId + "}"))
                .build();
        return expectStatus(request, expected);
    }

    private JsonNode decide(App.RunningServer server, long userId, long requestId, String action, int expected) throws Exception {
        HttpRequest request = request(server, userId, "/friend-requests/" + requestId + "/" + action)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return expectStatus(request, expected);
    }

    private JsonNode friends(App.RunningServer server, long userId) throws Exception {
        HttpRequest request = request(server, userId, "/friends").GET().build();
        return expectStatus(request, 200);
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
