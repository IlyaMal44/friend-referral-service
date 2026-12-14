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
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Необязательное задание про одновременные запросы (ТЗ 6.3): встречные заявки,
// параллельный повтор в ту же сторону и параллельное принятие одной заявки.
class FriendRequestConcurrencyTest {
    private static final long SENDER = 2;
    private static final long RECIPIENT = 3;

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @TempDir
    Path dbDirectory;

    @Test
    void parallelOppositeRequestsKeepSingleOpenRequest() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            List<Integer> statuses = race(
                    () -> postStatus(server, SENDER, RECIPIENT),
                    () -> postStatus(server, RECIPIENT, SENDER));
            statuses.sort(Integer::compareTo);
            assertEquals(List.of(200, 409), statuses);
            assertEquals(1, incoming(server, SENDER).size() + incoming(server, RECIPIENT).size());
        }
    }

    @Test
    void parallelSameDirectionRepeatReturnsSameRequest() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            List<JsonNode> bodies = race(
                    () -> postBody(server, SENDER, RECIPIENT),
                    () -> postBody(server, SENDER, RECIPIENT));
            assertEquals(2, bodies.size());
            assertEquals("pending", bodies.get(0).path("status").asText());
            assertEquals("pending", bodies.get(1).path("status").asText());
            assertEquals(bodies.get(0).path("id"), bodies.get(1).path("id"));
            assertEquals(1, incoming(server, RECIPIENT).size());
        }
    }

    @Test
    void parallelAcceptanceCreatesSingleFriendship() throws Exception {
        try (App.RunningServer server = App.start(0, dbDirectory.resolve("db").toString())) {
            long requestId = postBody(server, SENDER, RECIPIENT).path("id").asLong();
            List<Integer> statuses = race(
                    () -> decideStatus(server, RECIPIENT, requestId),
                    () -> decideStatus(server, RECIPIENT, requestId));
            statuses.sort(Integer::compareTo);
            assertEquals(List.of(200, 200), statuses);
            assertEquals(1, friends(server, SENDER).size());
            assertEquals(1, friends(server, RECIPIENT).size());
        }
    }

    private int postStatus(App.RunningServer server, long senderId, long addresseeId) throws Exception {
        return client.send(postRequest(server, senderId, addresseeId),
                HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private JsonNode postBody(App.RunningServer server, long senderId, long addresseeId) throws Exception {
        HttpResponse<String> response = client.send(postRequest(server, senderId, addresseeId),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response::body);
        return json.readTree(response.body());
    }

    private int decideStatus(App.RunningServer server, long userId, long requestId) throws Exception {
        HttpRequest request = request(server, userId, "/friend-requests/" + requestId + "/accept")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private HttpRequest postRequest(App.RunningServer server, long senderId, long addresseeId) {
        return request(server, senderId, "/friend-requests")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"addresseeId\":" + addresseeId + "}"))
                .build();
    }

    private JsonNode incoming(App.RunningServer server, long userId) throws Exception {
        return get(server, userId, "/friend-requests/incoming");
    }

    private JsonNode friends(App.RunningServer server, long userId) throws Exception {
        return get(server, userId, "/friends");
    }

    private JsonNode get(App.RunningServer server, long userId, String path) throws Exception {
        HttpRequest request = request(server, userId, path).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response::body);
        return json.readTree(response.body());
    }

    private HttpRequest.Builder request(App.RunningServer server, long userId, String path) {
        return HttpRequest.newBuilder(URI.create(server.baseUrl() + path))
                .header("X-User-Id", Long.toString(userId))
                .timeout(Duration.ofSeconds(10));
    }

    private <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        var start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<T>> tasks = new ArrayList<>();
            for (Callable<T> task : List.of(first, second)) {
                tasks.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> task : tasks) {
                results.add(task.get(10, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
