package org.friendreferral.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.http.Context;
import org.friendreferral.domain.ApiException;

public final class Json {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true);

    private Json() {
    }

    public static <T> T read(Context ctx, Class<T> type) {
        String body = ctx.body();
        if (body == null || body.isBlank()) {
            throw ApiException.badRequest("VALIDATION_ERROR", "Некорректное тело запроса");
        }
        try {
            return MAPPER.readValue(body, type);
        } catch (JsonProcessingException exception) {
            throw ApiException.badRequest("VALIDATION_ERROR", "Некорректное тело запроса");
        }
    }

    public static void write(Context ctx, int status, Object body) {
        ctx.status(status);
        ctx.contentType("application/json; charset=utf-8");
        try {
            ctx.result(MAPPER.writeValueAsString(body));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Не удалось записать ответ", exception);
        }
    }
}
