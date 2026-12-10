package org.friendreferral.persistence;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public final class Database implements AutoCloseable {
    private final String url;

    public Database(String dbPath) {
        Path path = Path.of(dbPath).toAbsolutePath().normalize();
        Path parent = path.getParent();
        if (parent != null) {
            try {
                Files.createDirectories(parent);
            } catch (IOException exception) {
                throw new IllegalStateException("Не удалось создать каталог базы: " + parent, exception);
            }
        }
        String file = path.toString().replace('\\', '/');
        this.url = "jdbc:h2:file:" + file + ";DB_CLOSE_ON_EXIT=FALSE;DB_CLOSE_DELAY=-1";
    }

    public void migrateAndSeed() {
        applySchema();
        boolean seeded = inTransaction(connection -> {
            if (countUsers(connection) > 0) {
                return false;
            }
            insertSeed(connection);
            return true;
        });
        if (seeded) {
            restartUserIdentity();
        }
    }

    public <T> T inTransaction(Work<T> work) {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                T value = work.apply(connection);
                connection.commit();
                return value;
            } catch (RuntimeException exception) {
                rollback(connection);
                throw exception;
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    @Override
    public void close() {
        try (Connection connection = open(); Statement statement = connection.createStatement()) {
            statement.execute("SHUTDOWN");
        } catch (RuntimeException | SQLException ignored) {
            // Повторное закрытие или уже остановленная база.
        }
    }

    private Connection open() {
        try {
            Connection connection = DriverManager.getConnection(url, "sa", "");
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET LOCK_TIMEOUT 5000");
            }
            return connection;
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    private void applySchema() {
        String sql = readSchema();
        try (Connection connection = open(); Statement statement = connection.createStatement()) {
            for (String command : splitStatements(sql)) {
                statement.execute(command);
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    private static String readSchema() {
        try (var input = Database.class.getResourceAsStream("/schema.sql")) {
            if (input == null) {
                throw new IllegalStateException("Не найден schema.sql");
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("Не удалось прочитать schema.sql", exception);
        }
    }

    static List<String> splitStatements(String sql) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : sql.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("--")) {
                continue;
            }
            current.append(line).append('\n');
            if (trimmed.endsWith(";")) {
                String statement = current.toString().trim();
                if (statement.endsWith(";")) {
                    statement = statement.substring(0, statement.length() - 1).trim();
                }
                if (!statement.isEmpty()) {
                    statements.add(statement);
                }
                current.setLength(0);
            }
        }
        String tail = current.toString().trim();
        if (!tail.isEmpty()) {
            statements.add(tail);
        }
        return statements;
    }

    private static long countUsers(Connection connection) {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT COUNT(*) FROM users")) {
            rows.next();
            return rows.getLong(1);
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    private static void insertSeed(Connection connection) {
        String insert = "INSERT INTO users(id, login, referral_code) VALUES (?, ?, ?)";
        try (var statement = connection.prepareStatement(insert)) {
            for (int index = 1; index <= 5; index++) {
                statement.setLong(1, index);
                statement.setString(2, "user" + index);
                statement.setString(3, "DEMO000" + index);
                statement.addBatch();
            }
            statement.executeBatch();
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    private void restartUserIdentity() {
        try (Connection connection = open(); Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE users ALTER COLUMN id RESTART WITH 6");
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    @FunctionalInterface
    public interface Work<T> {
        T apply(Connection connection);
    }

    private static void rollback(Connection connection) {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // Исходная ошибка важнее ошибки отката.
        }
    }
}
