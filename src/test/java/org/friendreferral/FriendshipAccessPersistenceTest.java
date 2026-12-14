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

// Третья пачка из синка (друзья, доступ, перезапуск) плюс пара проверок сверх списка:
// список друзей, удаление, повторное принятие, 401, сохранность после рестарта.
class FriendshipAccessPersistenceTest {
    private static final long INVITER = 1;
    private static final long SENDER = 2;
    private static final long RECIPIENT = 3;
    private static final long OTHER_USER = 4;

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @TempDir
    Path dbDirectory;

    @Test
    void friendsListShowsEachFriendOnce() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            long requestId = send(server, SENDER, RECIPIENT).path("id").asLong();
            decide(server, RECIPIENT, requestId, "accept", 200);

            JsonNode fromSender = friends(server, SENDER);
            JsonNode fromRecipient = friends(server, RECIPIENT);
            assertEquals(1, fromSender.size());
            assertEquals(1, fromRecipient.size());
            assertEquals(RECIPIENT, fromSender.get(0).path("id").asLong());
            assertEquals("user3", fromSender.get(0).path("login").asText());
            assertEquals(SENDER, fromRecipient.get(0).path("id").asLong());
            assertEquals("user2", fromRecipient.get(0).path("login").asText());

            assertEquals(fromSender, friends(server, SENDER));
            assertEquals(fromRecipient, friends(server, RECIPIENT));
        }
    }

    @Test
    void removeFriendTwiceIs204AndKeepsReferral() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            long invitee = register(server, "user6", "DEMO0001", 200).path("id").asLong();
            long requestId = send(server, INVITER, invitee).path("id").asLong();
            decide(server, invitee, requestId, "accept", 200);

            assertEquals(204, remove(server, INVITER, invitee));
            assertEquals(204, remove(server, invitee, INVITER));
            assertEquals(json.createArrayNode(), friends(server, INVITER));
            assertEquals(json.createArrayNode(), friends(server, invitee));

            assertEquals(1, invitees(server, INVITER).path("count").asInt());
            assertEquals(invitee, invitees(server, INVITER).path("invitees").get(0).path("id").asLong());
        }
    }

    @Test
    void reacceptAfterRemoveDoesNotRestoreFriendship() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            long requestId = send(server, SENDER, RECIPIENT).path("id").asLong();
            decide(server, RECIPIENT, requestId, "accept", 200);
            assertEquals(204, remove(server, SENDER, RECIPIENT));

            JsonNode repeated = decide(server, RECIPIENT, requestId, "accept", 200);
            assertEquals("accepted", repeated.path("status").asText());
            assertEquals(json.createArrayNode(), friends(server, SENDER));
            assertEquals(json.createArrayNode(), friends(server, RECIPIENT));
        }
    }

    @Test
    void missingOrUnknownUserIdIsUnauthorized() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            expectStatus(request(server, null, "/friends").GET().build(), 401);
            expectStatus(request(server, 999L, "/friends").GET().build(), 401);
            expectStatus(request(server, null, "/me/referral-code").GET().build(), 401);
            expectStatus(request(server, null, "/friend-requests/incoming").GET().build(), 401);
        }
    }

    @Test
    void dataSurvivesRestart() throws Exception {
        String dbPath = dbDirectory.resolve("db").toString();
        String inviteeCode;
        long invitee;
        long pendingId;
        try (App.RunningServer first = App.start(0, dbPath)) {
            invitee = register(first, "user6", "DEMO0001", 200).path("id").asLong();
            inviteeCode = referralCode(first, invitee);
            long requestId = send(first, INVITER, invitee).path("id").asLong();
            decide(first, invitee, requestId, "accept", 200);
            pendingId = send(first, invitee, OTHER_USER).path("id").asLong();
        }
        try (App.RunningServer second = App.start(0, dbPath)) {
            assertEquals(inviteeCode, referralCode(second, invitee));
            assertEquals("DEMO0001", referralCode(second, INVITER));
            assertEquals(1, invitees(second, INVITER).path("count").asInt());
            assertEquals(1, friends(second, INVITER).size());
            assertEquals(invitee, friends(second, INVITER).get(0).path("id").asLong());

            JsonNode pending = incoming(second, OTHER_USER);
            assertEquals(1, pending.size());
            assertEquals(pendingId, pending.get(0).path("id").asLong());
            assertEquals("pending", pending.get(0).path("status").asText());
        }
    }

    @Test
    void removingOneFriendshipKeepsOthers() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            long first = send(server, SENDER, RECIPIENT).path("id").asLong();
            decide(server, RECIPIENT, first, "accept", 200);
            long second = send(server, SENDER, OTHER_USER).path("id").asLong();
            decide(server, OTHER_USER, second, "accept", 200);

            assertEquals(204, remove(server, SENDER, RECIPIENT));
            assertEquals(1, friends(server, SENDER).size());
            assertEquals(OTHER_USER, friends(server, SENDER).get(0).path("id").asLong());
            assertEquals(json.createArrayNode(), friends(server, RECIPIENT));
            assertEquals(1, friends(server, OTHER_USER).size());
        }
    }

    private JsonNode register(App.RunningServer server, String login, String code, int expected) throws Exception {
        var body = json.createObjectNode();
        body.put("login", login);
        if (code != null) {
            body.put("referralCode", code);
        }
        HttpRequest request = request(server, null, "/users")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        return expectStatus(request, expected);
    }

    private JsonNode send(App.RunningServer server, long senderId, long addresseeId) throws Exception {
        HttpRequest request = request(server, senderId, "/friend-requests")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"addresseeId\":" + addresseeId + "}"))
                .build();
        return expectStatus(request, 200);
    }

    private JsonNode decide(App.RunningServer server, long userId, long requestId, String action, int expected) throws Exception {
        HttpRequest request = request(server, userId, "/friend-requests/" + requestId + "/" + action)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return expectStatus(request, expected);
    }

    private int remove(App.RunningServer server, long userId, long friendId) throws Exception {
        HttpRequest request = request(server, userId, "/friends/" + friendId).DELETE().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(204, response.statusCode(), response::body);
        return response.statusCode();
    }

    private JsonNode friends(App.RunningServer server, long userId) throws Exception {
        return get(server, userId, "/friends");
    }

    private JsonNode incoming(App.RunningServer server, long userId) throws Exception {
        return get(server, userId, "/friend-requests/incoming");
    }

    private JsonNode invitees(App.RunningServer server, long userId) throws Exception {
        return get(server, userId, "/me/invitees");
    }

    private String referralCode(App.RunningServer server, long userId) throws Exception {
        return get(server, userId, "/me/referral-code").path("referralCode").asText();
    }

    private JsonNode get(App.RunningServer server, long userId, String path) throws Exception {
        return expectStatus(request(server, userId, path).GET().build(), 200);
    }

    private HttpRequest.Builder request(App.RunningServer server, Long userId, String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(server.baseUrl() + path))
                .timeout(Duration.ofSeconds(10));
        if (userId != null) {
            builder.header("X-User-Id", Long.toString(userId));
        }
        return builder;
    }

    private JsonNode expectStatus(HttpRequest request, int expectedStatus) throws Exception {
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(expectedStatus, response.statusCode(), response::body);
        return json.readTree(response.body());
    }
}
