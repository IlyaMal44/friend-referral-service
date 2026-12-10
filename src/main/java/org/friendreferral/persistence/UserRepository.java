package org.friendreferral.persistence;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;

public final class UserRepository {
    public boolean exists(Connection connection, long userId) {
        String sql = "SELECT 1 FROM users WHERE id = ?";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            try (var rows = statement.executeQuery()) {
                return rows.next();
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public boolean loginExists(Connection connection, String login) {
        String sql = "SELECT 1 FROM users WHERE login = ?";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, login);
            try (var rows = statement.executeQuery()) {
                return rows.next();
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public boolean codeExists(Connection connection, String referralCode) {
        return findIdByCode(connection, referralCode).isPresent();
    }

    public Optional<Long> findIdByCode(Connection connection, String referralCode) {
        String sql = "SELECT id FROM users WHERE referral_code = ?";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, referralCode);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                return Optional.of(rows.getLong(1));
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public Optional<String> findReferralCode(Connection connection, long userId) {
        String sql = "SELECT referral_code FROM users WHERE id = ?";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                return Optional.of(rows.getString(1));
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public long insert(Connection connection, String login, String referralCode) {
        String sql = "INSERT INTO users(login, referral_code) VALUES (?, ?)";
        try (var statement = connection.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, login);
            statement.setString(2, referralCode);
            statement.executeUpdate();
            try (var keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new IllegalStateException("База не вернула идентификатор пользователя");
                }
                return keys.getLong(1);
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public void lockPair(Connection connection, long firstUserId, long secondUserId) {
        long low = Math.min(firstUserId, secondUserId);
        long high = Math.max(firstUserId, secondUserId);
        String sql = "SELECT id FROM users WHERE id IN (?, ?) ORDER BY id FOR UPDATE";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, low);
            statement.setLong(2, high);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    rows.getLong(1);
                }
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }
}
