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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Тесты регистрации и реферальных приглашений: сценарии 1, 2, 3, 10, 11 из ТЗ.
// Каждый тест поднимает сервис на свободном порту с отдельной временной базой.
class RegistrationReferralTest {
    private static final long INVITER = 1;
    private static final long OTHER_USER = 2;
    private static final String CODE_FORMAT = "^[A-Z0-9]{8}$";

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @TempDir
    Path dbDirectory;

    @Test
    void referralCodeIsPermanent() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode first = get(server, INVITER, "/me/referral-code");
            JsonNode second = get(server, INVITER, "/me/referral-code");

            assertEquals("DEMO0001", first.path("referralCode").asText());
            assertEquals(first, second);
        }
    }

    @Test
    void generatedCodesAreUniqueAndPermanent() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            Set<String> seen = new HashSet<>(Set.of(
                    "DEMO0001", "DEMO0002", "DEMO0003", "DEMO0004", "DEMO0005"));

            for (String login : new String[]{"alice", "bob", "carol"}) {
                JsonNode registered = register(server, login, null, 200);
                String code = registered.path("referralCode").asText();
                assertTrue(code.matches(CODE_FORMAT));
                assertTrue(seen.add(code));

                long id = registered.path("id").asLong();
                assertEquals(code, referralCode(server, id));
                assertEquals(code, referralCode(server, id));
            }
        }
    }

    @Test
    void registrationWithCodeStoresInviterButNotFriendship() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode registered = register(server, "user6", "DEMO0001", 200);

            assertEquals(6, registered.path("id").asLong());
            assertEquals("user6", registered.path("login").asText());
            assertEquals(INVITER, registered.path("inviterId").asLong());
            String ownCode = registered.path("referralCode").asText();
            assertTrue(ownCode.matches(CODE_FORMAT));
            assertNotEquals("DEMO0001", ownCode);

            JsonNode list = invitees(server, INVITER);
            assertEquals(1, list.path("count").asInt());
            assertEquals(6, list.path("invitees").get(0).path("id").asLong());
            assertEquals("user6", list.path("invitees").get(0).path("login").asText());

            assertEquals(json.createArrayNode(), friends(server, 6));
            assertEquals(json.createArrayNode(), friends(server, INVITER));
            assertEquals("DEMO0001", referralCode(server, INVITER));
            assertEquals(ownCode, referralCode(server, 6));
        }
    }

    @Test
    void referralCodeIsCaseInsensitive() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode registered = register(server, "user6", "demo0001", 200);

            assertEquals(INVITER, registered.path("inviterId").asLong());
            assertEquals(1, invitees(server, INVITER).path("count").asInt());
        }
    }

    @Test
    void unknownReferralCodeRejectsRegistration() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode rejected = register(server, "ghost", "ZZZZ9999", 400);
            assertEquals("UNKNOWN_REFERRAL_CODE", rejected.path("code").asText());
            assertFalse(rejected.path("message").asText().isBlank());

            JsonNode lowercase = register(server, "ghost", "zzzz9999", 400);
            assertEquals("UNKNOWN_REFERRAL_CODE", lowercase.path("code").asText());
            assertEquals(0, invitees(server, INVITER).path("count").asInt());

            JsonNode retry = register(server, "ghost", null, 200);
            assertTrue(retry.path("inviterId").isNull());
            assertEquals(0, invitees(server, INVITER).path("count").asInt());
        }
    }

    @Test
    void malformedReferralCodeIsValidationError() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            for (String badCode : new String[]{"SHORT1", "TOOLONGCODE9", "ABCD12!4"}) {
                JsonNode rejected = register(server, "ghost", badCode, 400);
                assertEquals("VALIDATION_ERROR", rejected.path("code").asText());
            }
            register(server, "ghost", null, 200);
        }
    }

    @Test
    void registrationWithoutCode() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode registered = register(server, "alice", null, 200);

            assertEquals(6, registered.path("id").asLong());
            assertEquals("alice", registered.path("login").asText());
            assertTrue(registered.path("referralCode").asText().matches(CODE_FORMAT));
            assertTrue(registered.path("inviterId").isNull());
            assertEquals(0, invitees(server, 6).path("count").asInt());
        }
    }

    @Test
    void duplicateLoginIsRejected() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            register(server, "alice", null, 200);

            JsonNode duplicate = register(server, "alice", null, 409);
            assertEquals("LOGIN_ALREADY_EXISTS", duplicate.path("code").asText());
            assertFalse(duplicate.path("message").asText().isBlank());

            register(server, "alice", "ZZZZ9999", 409);
            register(server, "alice", "bad", 409);
            register(server, "user1", "DEMO0001", 409);

            assertEquals(0, invitees(server, INVITER).path("count").asInt());
            JsonNode next = register(server, "bob", null, 200);
            assertEquals(7, next.path("id").asLong());
        }
    }

    @Test
    void loginValidation() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            String[] badBodies = {
                    "{\"login\":\"\"}",
                    "{\"login\":\"   \"}",
                    "{}",
                    "{\"login\":\"" + "a".repeat(65) + "\"}",
                    "{\"login\":",
                    ""
            };
            for (String body : badBodies) {
                HttpRequest request = request(server, null, "/users")
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build();
                assertEquals("VALIDATION_ERROR", expectStatus(request, 400).path("code").asText());
            }

            register(server, "x", null, 200);
            register(server, "a".repeat(64), null, 200);
        }
    }

    @Test
    void loginIsCaseSensitive() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode lower = register(server, "alice", null, 200);
            JsonNode upper = register(server, "Alice", null, 200);
            assertNotEquals(lower.path("id").asLong(), upper.path("id").asLong());

            register(server, "alice", null, 409);
            register(server, "Alice", null, 409);
        }
    }

    @Test
    void inviteesListContainsIdsLoginsAndCount() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            JsonNode empty = invitees(server, OTHER_USER);
            assertEquals(0, empty.path("count").asInt());
            assertEquals(0, empty.path("invitees").size());

            long u6 = register(server, "user6", "DEMO0001", 200).path("id").asLong();
            long carol = register(server, "carol", "DEMO0001", 200).path("id").asLong();
            long dave = register(server, "dave", "DEMO0002", 200).path("id").asLong();

            JsonNode list = invitees(server, INVITER);
            assertEquals(2, list.path("count").asInt());
            JsonNode items = list.path("invitees");
            assertEquals(2, items.size());
            assertEquals(u6, items.get(0).path("id").asLong());
            assertEquals("user6", items.get(0).path("login").asText());
            assertEquals(carol, items.get(1).path("id").asLong());
            assertEquals("carol", items.get(1).path("login").asText());
            assertEquals(2, items.get(0).size());

            JsonNode other = invitees(server, OTHER_USER);
            assertEquals(1, other.path("count").asInt());
            assertEquals(dave, other.path("invitees").get(0).path("id").asLong());
            assertEquals("dave", other.path("invitees").get(0).path("login").asText());
            assertEquals(0, invitees(server, u6).path("count").asInt());

            assertEquals(list, invitees(server, INVITER));
        }
    }

    // Конкурентность: параллельные регистрации не создают дублей и не теряют приглашения.
    @Test
    void parallelRegistrationOfSameLoginCreatesExactlyOneUser() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            List<Integer> statuses = raceRegistrations(server, "race", "race", null);
            statuses.sort(Integer::compareTo);
            assertEquals(List.of(200, 409), statuses);
        }
    }

    @Test
    void parallelRegistrationBySameCodeKeepsBothInvitees() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            List<Integer> statuses = raceRegistrations(server, "raceA", "raceB", "DEMO0001");
            statuses.sort(Integer::compareTo);
            assertEquals(List.of(200, 200), statuses);
            assertEquals(2, invitees(server, INVITER).path("count").asInt());
        }
    }

    private JsonNode register(App.RunningServer server, String login, String referralCode,
                              int expectedStatus) throws Exception {
        var body = json.createObjectNode();
        body.put("login", login);
        if (referralCode != null) {
            body.put("referralCode", referralCode);
        }
        HttpRequest request = request(server, null, "/users")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        return expectStatus(request, expectedStatus);
    }

    private String referralCode(App.RunningServer server, long userId) throws Exception {
        return get(server, userId, "/me/referral-code").path("referralCode").asText();
    }

    private JsonNode invitees(App.RunningServer server, long userId) throws Exception {
        return get(server, userId, "/me/invitees");
    }

    private JsonNode friends(App.RunningServer server, long userId) throws Exception {
        return get(server, userId, "/friends");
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

    private List<Integer> raceRegistrations(App.RunningServer server, String firstLogin,
                                            String secondLogin, String referralCode) throws Exception {
        var start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> tasks = new ArrayList<>();
            for (String login : new String[]{firstLogin, secondLogin}) {
                tasks.add(pool.submit(() -> {
                    start.await();
                    return postStatus(server, login, referralCode);
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> task : tasks) {
                statuses.add(task.get(10, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    private int postStatus(App.RunningServer server, String login, String referralCode) throws Exception {
        var body = json.createObjectNode();
        body.put("login", login);
        if (referralCode != null) {
            body.put("referralCode", referralCode);
        }
        HttpRequest request = request(server, null, "/users")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }
}
