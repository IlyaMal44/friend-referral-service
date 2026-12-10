package org.friendreferral.service;

import org.friendreferral.domain.UserBrief;
import org.friendreferral.persistence.Database;
import org.friendreferral.persistence.FriendshipRepository;
import org.friendreferral.persistence.UserRepository;

import java.util.List;

public final class FriendshipService {
    private final Database database;
    private final UserRepository users;
    private final FriendshipRepository friendships;

    public FriendshipService(Database database, UserRepository users, FriendshipRepository friendships) {
        this.database = database;
        this.users = users;
        this.friendships = friendships;
    }

    public List<UserBrief> list(long userId) {
        return database.inTransaction(connection -> friendships.list(connection, userId));
    }

    /**
     * Удаление идемпотентно и не затрагивает реферальные связи.
     * Повторный вызов тоже завершается успехом, даже если дружбы уже нет.
     */
    public void remove(long userId, long friendId) {
        if (userId == friendId) {
            return;
        }
        database.inTransaction(connection -> {
            if (users.exists(connection, friendId)) {
                users.lockPair(connection, userId, friendId);
                friendships.delete(connection, userId, friendId);
            }
            return null;
        });
    }
}
