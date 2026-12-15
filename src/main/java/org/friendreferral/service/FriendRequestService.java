package org.friendreferral.service;

import org.friendreferral.domain.ApiException;
import org.friendreferral.domain.FriendRequest;
import org.friendreferral.domain.FriendRequestPolicy;
import org.friendreferral.domain.RequestStatus;
import org.friendreferral.persistence.Database;
import org.friendreferral.persistence.FriendRequestRepository;
import org.friendreferral.persistence.FriendshipRepository;
import org.friendreferral.persistence.Sql;
import org.friendreferral.persistence.UserRepository;

import java.util.List;

public final class FriendRequestService {
    private final Database database;
    private final UserRepository users;
    private final FriendRequestRepository requests;
    private final FriendshipRepository friendships;

    public FriendRequestService(
            Database database,
            UserRepository users,
            FriendRequestRepository requests,
            FriendshipRepository friendships
    ) {
        this.database = database;
        this.users = users;
        this.requests = requests;
        this.friendships = friendships;
    }

    public FriendRequest send(long senderId, long addresseeId) {
        if (senderId == addresseeId) {
            throw ApiException.badRequest("SELF_REQUEST", "Нельзя отправить заявку самому себе");
        }
        return database.inTransaction(connection -> {
            if (!users.exists(connection, addresseeId)) {
                throw ApiException.notFound("USER_NOT_FOUND", "Пользователь не найден");
            }
            users.lockPair(connection, senderId, addresseeId);
            if (friendships.exists(connection, senderId, addresseeId)) {
                throw ApiException.conflict("ALREADY_FRIENDS", "Пользователи уже являются друзьями");
            }
            var sameDirection = requests.findPending(connection, senderId, addresseeId);
            if (sameDirection.isPresent()) {
                return sameDirection.get();
            }
            if (requests.findPending(connection, addresseeId, senderId).isPresent()) {
                throw ApiException.conflict("OPPOSITE_REQUEST_PENDING", "Открыта встречная заявка");
            }
            try {
                return requests.insertPending(connection, senderId, addresseeId);
            } catch (RuntimeException exception) {
                if (!Sql.isUniqueViolation(exception)) {
                    throw exception;
                }
                return requests.findPending(connection, senderId, addresseeId).orElseThrow(() -> exception);
            }
        });
    }

    public List<FriendRequest> incoming(long userId) {
        return database.inTransaction(connection -> requests.listIncomingPending(connection, userId));
    }

    public FriendRequest accept(long actorId, long requestId) {
        return decide(actorId, requestId, FriendRequestPolicy.Action.ACCEPT);
    }

    public FriendRequest reject(long actorId, long requestId) {
        return decide(actorId, requestId, FriendRequestPolicy.Action.REJECT);
    }

    public List<FriendRequest> outgoing(long userId) {
        return database.inTransaction(connection -> requests.listOutgoing(connection, userId));
    }

    public FriendRequest cancel(long actorId, long requestId) {
        return database.inTransaction(connection -> {
            FriendRequest existing = requests.find(connection, requestId).orElseThrow(
                    () -> ApiException.notFound("REQUEST_NOT_FOUND", "Заявка не найдена")
            );
            users.lockPair(connection, existing.senderId(), existing.addresseeId());
            FriendRequest request = requests.findForUpdate(connection, requestId).orElseThrow(
                    () -> ApiException.notFound("REQUEST_NOT_FOUND", "Заявка не найдена")
            );
            if (request.senderId() != actorId) {
                throw ApiException.forbidden("Отменить заявку может только отправитель");
            }
            FriendRequestPolicy.Effect effect = FriendRequestPolicy.effect(request.status(), FriendRequestPolicy.Action.CANCEL);
            return switch (effect) {
                case NO_OP -> request;
                case CONFLICT -> throw ApiException.conflict(
                        "DECISION_ALREADY_FINAL",
                        "Нельзя отменить уже решённую заявку"
                );
                case APPLY -> {
                    requests.updateStatus(connection, request.id(), RequestStatus.CANCELLED);
                    yield request.withStatus(RequestStatus.CANCELLED);
                }
            };
        });
    }

    private FriendRequest decide(long actorId, long requestId, FriendRequestPolicy.Action action) {
        return database.inTransaction(connection -> {
            FriendRequest existing = requests.find(connection, requestId).orElseThrow(
                    () -> ApiException.notFound("REQUEST_NOT_FOUND", "Заявка не найдена")
            );
            users.lockPair(connection, existing.senderId(), existing.addresseeId());
            FriendRequest request = requests.findForUpdate(connection, requestId).orElseThrow(
                    () -> ApiException.notFound("REQUEST_NOT_FOUND", "Заявка не найдена")
            );
            if (request.addresseeId() != actorId) {
                throw ApiException.forbidden("Принять или отклонить заявку может только получатель");
            }
            FriendRequestPolicy.Effect effect = FriendRequestPolicy.effect(request.status(), action);
            return switch (effect) {
                // Повтор того же решения не создаёт дружбу и не восстанавливает её после удаления.
                case NO_OP -> request;
                case CONFLICT -> throw ApiException.conflict(
                        "DECISION_ALREADY_FINAL",
                        "Нельзя изменить уже принятое решение"
                );
                case APPLY -> apply(connection, request, action);
            };
        });
    }

    private FriendRequest apply(java.sql.Connection connection, FriendRequest request, FriendRequestPolicy.Action action) {
        RequestStatus target = action == FriendRequestPolicy.Action.ACCEPT
                ? RequestStatus.ACCEPTED
                : RequestStatus.REJECTED;
        requests.updateStatus(connection, request.id(), target);
        if (action == FriendRequestPolicy.Action.ACCEPT) {
            friendships.insert(connection, request.senderId(), request.addresseeId());
        }
        return request.withStatus(target);
    }
}
