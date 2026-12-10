package org.friendreferral.service;

import org.friendreferral.domain.ApiException;
import org.friendreferral.domain.Invitees;
import org.friendreferral.domain.ReferralCode;
import org.friendreferral.domain.Registration;
import org.friendreferral.persistence.Database;
import org.friendreferral.persistence.ReferralRepository;
import org.friendreferral.persistence.Sql;
import org.friendreferral.persistence.UserRepository;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Пользователь и реферальная связь создаются одной транзакцией.
 * Ошибка регистрации не оставляет ни пользователя, ни приглашения.
 */
public final class RegistrationService {
    private static final Pattern CODE = Pattern.compile("^[A-Z0-9]{8}$");
    private static final int CODE_ATTEMPTS = 32;

    private final Database database;
    private final UserRepository users;
    private final ReferralRepository referrals;
    private final ReferralCodeGenerator codes;

    public RegistrationService(
            Database database,
            UserRepository users,
            ReferralRepository referrals,
            ReferralCodeGenerator codes
    ) {
        this.database = database;
        this.users = users;
        this.referrals = referrals;
        this.codes = codes;
    }

    public Registration register(String login, String referralCode) {
        if (login == null || login.isBlank()) {
            throw ApiException.badRequest("VALIDATION_ERROR", "Логин обязателен и не должен быть пустым");
        }
        if (login.length() > 64) {
            throw ApiException.badRequest("VALIDATION_ERROR", "Логин не должен быть длиннее 64 символов");
        }
        return database.inTransaction(connection -> {
            if (users.loginExists(connection, login)) {
                throw ApiException.conflict(
                        "LOGIN_ALREADY_EXISTS",
                        "Пользователь с таким логином уже существует"
                );
            }
            Long inviterId = resolveInviter(connection, referralCode);
            String code = unusedCode(connection);
            long userId;
            try {
                userId = users.insert(connection, login, code);
            } catch (RuntimeException exception) {
                if (Sql.isUniqueViolation(exception) && users.loginExists(connection, login)) {
                    throw ApiException.conflict(
                            "LOGIN_ALREADY_EXISTS",
                            "Пользователь с таким логином уже существует"
                    );
                }
                throw exception;
            }
            if (inviterId != null) {
                referrals.insert(connection, inviterId, userId);
            }
            return new Registration(userId, login, code, inviterId);
        });
    }

    public ReferralCode referralCode(long userId) {
        return database.inTransaction(connection -> {
            String code = users.findReferralCode(connection, userId).orElseThrow(
                    () -> ApiException.notFound("USER_NOT_FOUND", "Пользователь не найден")
            );
            return new ReferralCode(code);
        });
    }

    public Invitees invitees(long userId) {
        return database.inTransaction(connection -> {
            var invitees = referrals.listInvitees(connection, userId);
            return new Invitees(invitees.size(), invitees);
        });
    }

    private Long resolveInviter(java.sql.Connection connection, String referralCode) {
        if (referralCode == null) {
            return null;
        }
        String normalized = referralCode.trim().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(normalized).matches()) {
            throw ApiException.badRequest("VALIDATION_ERROR", "Некорректный реферальный код");
        }
        return users.findIdByCode(connection, normalized).orElseThrow(
                () -> ApiException.badRequest("UNKNOWN_REFERRAL_CODE", "Неизвестный реферальный код")
        );
    }

    private String unusedCode(java.sql.Connection connection) {
        for (int attempt = 0; attempt < CODE_ATTEMPTS; attempt++) {
            String candidate = codes.next();
            if (!users.codeExists(connection, candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Не удалось сгенерировать уникальный реферальный код");
    }
}
