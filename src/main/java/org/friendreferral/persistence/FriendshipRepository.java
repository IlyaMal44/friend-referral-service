package org.friendreferral.persistence;

import org.friendreferral.domain.UserBrief;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public final class FriendshipRepository {
    public boolean exists(Connection connection, long firstUserId, long secondUserId) {
        long low = Math.min(firstUserId, secondUserId);
        long high = Math.max(firstUserId, secondUserId);
        if (low == high) {
            return false;
        }
        String sql = "SELECT 1 FROM friendships WHERE user_low_id = ? AND user_high_id = ?";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, low);
            statement.setLong(2, high);
            try (var rows = statement.executeQuery()) {
                return rows.next();
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public void insert(Connection connection, long firstUserId, long secondUserId) {
        long low = Math.min(firstUserId, secondUserId);
        long high = Math.max(firstUserId, secondUserId);
        String sql = "INSERT INTO friendships(user_low_id, user_high_id) VALUES (?, ?)";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, low);
            statement.setLong(2, high);
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public void delete(Connection connection, long firstUserId, long secondUserId) {
        long low = Math.min(firstUserId, secondUserId);
        long high = Math.max(firstUserId, secondUserId);
        if (low == high) {
            return;
        }
        String sql = "DELETE FROM friendships WHERE user_low_id = ? AND user_high_id = ?";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, low);
            statement.setLong(2, high);
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public List<UserBrief> list(Connection connection, long userId) {
        String sql = """
                SELECT u.id, u.login
                FROM friendships f
                JOIN users u ON u.id = CASE
                    WHEN f.user_low_id = ? THEN f.user_high_id
                    ELSE f.user_low_id
                END
                WHERE f.user_low_id = ? OR f.user_high_id = ?
                ORDER BY u.id
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            statement.setLong(2, userId);
            statement.setLong(3, userId);
            try (var rows = statement.executeQuery()) {
                List<UserBrief> friends = new ArrayList<>();
                while (rows.next()) {
                    friends.add(new UserBrief(rows.getLong(1), rows.getString(2)));
                }
                return friends;
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }
}
