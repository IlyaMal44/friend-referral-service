package org.friendreferral.persistence;

import org.friendreferral.domain.FriendRequest;
import org.friendreferral.domain.RequestStatus;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class FriendRequestRepository {
    public Optional<FriendRequest> find(Connection connection, long requestId) {
        return queryOne(connection, """
                SELECT id, sender_id, addressee_id, status
                FROM friend_requests
                WHERE id = ?
                """, requestId);
    }

    public Optional<FriendRequest> findForUpdate(Connection connection, long requestId) {
        return queryOne(connection, """
                SELECT id, sender_id, addressee_id, status
                FROM friend_requests
                WHERE id = ?
                FOR UPDATE
                """, requestId);
    }

    public Optional<FriendRequest> findPending(Connection connection, long senderId, long addresseeId) {
        String sql = """
                SELECT id, sender_id, addressee_id, status
                FROM friend_requests
                WHERE sender_id = ? AND addressee_id = ? AND status = 'pending'
                ORDER BY id
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, senderId);
            statement.setLong(2, addresseeId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                return Optional.of(map(rows));
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public List<FriendRequest> listIncomingPending(Connection connection, long addresseeId) {
        String sql = """
                SELECT id, sender_id, addressee_id, status
                FROM friend_requests
                WHERE addressee_id = ? AND status = 'pending'
                ORDER BY id
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, addresseeId);
            try (var rows = statement.executeQuery()) {
                List<FriendRequest> requests = new ArrayList<>();
                while (rows.next()) {
                    requests.add(map(rows));
                }
                return requests;
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public List<FriendRequest> listOutgoing(Connection connection, long senderId) {
        String sql = """
                SELECT id, sender_id, addressee_id, status
                FROM friend_requests
                WHERE sender_id = ?
                ORDER BY id
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, senderId);
            try (var rows = statement.executeQuery()) {
                List<FriendRequest> requests = new ArrayList<>();
                while (rows.next()) {
                    requests.add(map(rows));
                }
                return requests;
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public FriendRequest insertPending(Connection connection, long senderId, long addresseeId) {
        String sql = """
                INSERT INTO friend_requests(sender_id, addressee_id, status, active_key)
                VALUES (?, ?, 'pending', ?)
                """;
        try (var statement = connection.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, senderId);
            statement.setLong(2, addresseeId);
            statement.setString(3, pendingKey(senderId, addresseeId));
            statement.executeUpdate();
            try (var keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new IllegalStateException("База не вернула идентификатор заявки");
                }
                return new FriendRequest(keys.getLong(1), senderId, addresseeId, RequestStatus.PENDING);
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public void updateStatus(Connection connection, long requestId, RequestStatus status) {
        String sql = """
                UPDATE friend_requests
                SET status = ?, active_key = ?, decided_at = CURRENT_TIMESTAMP
                WHERE id = ? AND status = 'pending'
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, status.wire());
            statement.setString(2, "closed:" + requestId);
            statement.setLong(3, requestId);
            int updated = statement.executeUpdate();
            if (updated != 1) {
                throw new IllegalStateException("Не удалось обновить заявку " + requestId);
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public static String pendingKey(long senderId, long addresseeId) {
        return senderId + ":" + addresseeId;
    }

    private Optional<FriendRequest> queryOne(Connection connection, String sql, long requestId) {
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, requestId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                return Optional.of(map(rows));
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    private static FriendRequest map(java.sql.ResultSet rows) throws SQLException {
        return new FriendRequest(
                rows.getLong("id"),
                rows.getLong("sender_id"),
                rows.getLong("addressee_id"),
                RequestStatus.fromWire(rows.getString("status"))
        );
    }
}
