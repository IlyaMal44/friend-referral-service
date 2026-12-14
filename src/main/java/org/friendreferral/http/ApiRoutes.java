package org.friendreferral.http;

import io.javalin.Javalin;
import org.friendreferral.domain.ApiException;
import org.friendreferral.service.FriendRequestService;
import org.friendreferral.service.FriendshipService;
import org.friendreferral.service.RegistrationService;

import java.util.List;

public final class ApiRoutes {
    private final RegistrationService registration;
    private final FriendRequestService friendRequests;
    private final FriendshipService friendships;
    private final Auth auth;

    public ApiRoutes(
            RegistrationService registration,
            FriendRequestService friendRequests,
            FriendshipService friendships,
            Auth auth
    ) {
        this.registration = registration;
        this.friendRequests = friendRequests;
        this.friendships = friendships;
        this.auth = auth;
    }

    public void register(Javalin app) {
        app.get("/health", ctx -> Json.write(ctx, 200, new HealthResponse("ok")));
        app.post("/users", this::registerUser);

        app.get("/me/referral-code", ctx -> {
            long userId = auth.authenticate(ctx);
            Json.write(ctx, 200, registration.referralCode(userId));
        });
        app.get("/me/invitees", ctx -> {
            long userId = auth.authenticate(ctx);
            Json.write(ctx, 200, registration.invitees(userId));
        });

        app.post("/friend-requests", this::sendFriendRequest);
        app.get("/friend-requests/incoming", ctx -> {
            long userId = auth.authenticate(ctx);
            List<FriendRequestResponse> body = friendRequests.incoming(userId).stream()
                    .map(FriendRequestResponse::from)
                    .toList();
            Json.write(ctx, 200, body);
        });
        app.get("/friend-requests/outgoing", ctx -> {
            long userId = auth.authenticate(ctx);
            List<FriendRequestResponse> body = friendRequests.outgoing(userId).stream()
                    .map(FriendRequestResponse::from)
                    .toList();
            Json.write(ctx, 200, body);
        });
        app.post("/friend-requests/{id}/accept", ctx -> decide(ctx, true));
        app.post("/friend-requests/{id}/reject", ctx -> decide(ctx, false));
        app.post("/friend-requests/{id}/cancel", ctx -> {
            long actorId = auth.authenticate(ctx);
            long requestId = pathId(ctx.pathParam("id"));
            Json.write(ctx, 200, FriendRequestResponse.from(friendRequests.cancel(actorId, requestId)));
        });

        app.get("/friends", ctx -> {
            long userId = auth.authenticate(ctx);
            Json.write(ctx, 200, friendships.list(userId));
        });
        app.delete("/friends/{friendId}", ctx -> {
            long userId = auth.authenticate(ctx);
            long friendId = pathId(ctx.pathParam("friendId"));
            friendships.remove(userId, friendId);
            ctx.status(204);
        });
    }

    private void registerUser(io.javalin.http.Context ctx) {
        RegisterUserBody body = Json.read(ctx, RegisterUserBody.class);
        Json.write(ctx, 200, registration.register(body.login(), body.referralCode()));
    }

    private void sendFriendRequest(io.javalin.http.Context ctx) {
        long senderId = auth.authenticate(ctx);
        SendFriendRequestBody body = Json.read(ctx, SendFriendRequestBody.class);
        if (body.addresseeId() == null) {
            throw ApiException.badRequest("VALIDATION_ERROR", "Не указан идентификатор получателя");
        }
        Json.write(ctx, 200, FriendRequestResponse.from(friendRequests.send(senderId, body.addresseeId())));
    }

    private void decide(io.javalin.http.Context ctx, boolean accept) {
        long actorId = auth.authenticate(ctx);
        long requestId = pathId(ctx.pathParam("id"));
        var request = accept
                ? friendRequests.accept(actorId, requestId)
                : friendRequests.reject(actorId, requestId);
        Json.write(ctx, 200, FriendRequestResponse.from(request));
    }

    private static long pathId(String raw) {
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException exception) {
            throw ApiException.badRequest("VALIDATION_ERROR", "Некорректный идентификатор");
        }
    }

    public record RegisterUserBody(String login, String referralCode) {
    }

    public record SendFriendRequestBody(Long addresseeId) {
    }

    public record HealthResponse(String status) {
    }
}
