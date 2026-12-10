package org.friendreferral;

import io.javalin.Javalin;
import org.friendreferral.domain.ApiException;
import org.friendreferral.http.ApiRoutes;
import org.friendreferral.http.Auth;
import org.friendreferral.http.ErrorBody;
import org.friendreferral.http.Json;
import org.friendreferral.persistence.Database;
import org.friendreferral.persistence.FriendRequestRepository;
import org.friendreferral.persistence.FriendshipRepository;
import org.friendreferral.persistence.ReferralRepository;
import org.friendreferral.persistence.UserRepository;
import org.friendreferral.service.FriendRequestService;
import org.friendreferral.service.FriendshipService;
import org.friendreferral.service.ReferralCodeGenerator;
import org.friendreferral.service.RegistrationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class App {
    private static final Logger log = LoggerFactory.getLogger(App.class);

    private App() {
    }

    public static void main(String[] args) {
        int port = portFromEnv();
        String dbPath = System.getenv().getOrDefault("DB_PATH", "data/friend-referral");
        RunningServer server = start(port, dbPath);
        Runtime.getRuntime().addShutdownHook(new Thread(server::close, "friend-referral-shutdown"));
        log.info("Сервис запущен: {}. Стартовые пользователи 1-5, коды DEMO0001-DEMO0005. База: {}", server.baseUrl(), dbPath);
    }

    public static RunningServer start(int port, String dbPath) {
        Database database = new Database(dbPath);
        database.migrateAndSeed();
        UserRepository users = new UserRepository();
        ReferralRepository referrals = new ReferralRepository();
        FriendRequestRepository requests = new FriendRequestRepository();
        FriendshipRepository friendships = new FriendshipRepository();
        RegistrationService registration = new RegistrationService(
                database,
                users,
                referrals,
                new ReferralCodeGenerator()
        );
        FriendRequestService friendRequests = new FriendRequestService(database, users, requests, friendships);
        FriendshipService friendshipService = new FriendshipService(database, users, friendships);
        Auth auth = new Auth(database, users);

        Javalin javalin = Javalin.create(config -> config.http.defaultContentType = "application/json; charset=utf-8");
        javalin.exception(ApiException.class, (exception, ctx) -> {
            ctx.attribute("apiError", Boolean.TRUE);
            Json.write(ctx, exception.status(), new ErrorBody(exception.code(), exception.getMessage()));
        });
        javalin.exception(Exception.class, (exception, ctx) -> {
            if (Boolean.TRUE.equals(ctx.attribute("apiError"))) {
                return;
            }
            ctx.attribute("apiError", Boolean.TRUE);
            log.error("Необработанная ошибка {} {}", ctx.method(), ctx.path(), exception);
            Json.write(ctx, 500, new ErrorBody("INTERNAL_ERROR", "Внутренняя ошибка сервера"));
        });
        javalin.error(404, ctx -> {
            if (Boolean.TRUE.equals(ctx.attribute("apiError"))) {
                return;
            }
            Json.write(ctx, 404, new ErrorBody("NOT_FOUND", "Ресурс не найден"));
        });
        new ApiRoutes(registration, friendRequests, friendshipService, auth).register(javalin);
        javalin.start(port);
        return new RunningServer(javalin, database);
    }

    private static int portFromEnv() {
        String raw = System.getenv("PORT");
        if (raw == null || raw.isBlank()) {
            return 8080;
        }
        try {
            int port = Integer.parseInt(raw.trim());
            if (port < 0 || port > 65535) {
                throw new IllegalArgumentException("PORT вне диапазона: " + raw);
            }
            return port;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("PORT должен быть числом: " + raw, exception);
        }
    }

    public static final class RunningServer implements AutoCloseable {
        private final Javalin javalin;
        private final Database database;

        RunningServer(Javalin javalin, Database database) {
            this.javalin = javalin;
            this.database = database;
        }

        public int port() {
            return javalin.port();
        }

        public String baseUrl() {
            return "http://localhost:" + port();
        }

        @Override
        public void close() {
            try {
                javalin.stop();
            } finally {
                database.close();
            }
        }
    }
}
