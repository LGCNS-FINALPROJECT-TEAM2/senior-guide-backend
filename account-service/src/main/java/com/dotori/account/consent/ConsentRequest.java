package com.dotori.account.consent;

import com.dotori.account.api.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import org.springframework.http.HttpStatus;

/**
 * 계약 C1 ConsentUpdate를 엄격하게 읽는다. 하나라도 틀리면 전체가 400이고 아무것도 저장하지 않는다.
 * 객체로 바로 받으면 빠진 agreed나 "true" · 1이 조용히 참 · 거짓으로 바뀌어, 어르신이 하지 않은 동의 · 철회가 생긴다.
 */
final class ConsentRequest {

    record Choice(ConsentType type, boolean agreed, String termsVersion) {}

    private static final int TERMS_VERSION_MAX = 32;

    private ConsentRequest() {
    }

    static List<Choice> read(JsonNode body) {
        JsonNode items = body.path("consents");
        if (!items.isArray() || items.isEmpty()) {
            throw badRequest();
        }
        List<Choice> choices = new ArrayList<>();
        EnumSet<ConsentType> seen = EnumSet.noneOf(ConsentType.class);
        for (JsonNode item : items) {
            Choice c = new Choice(type(item.path("type")), agreed(item.path("agreed")),
                    termsVersion(item.path("termsVersion")));
            if (!seen.add(c.type())) {
                throw badRequest();
            }
            choices.add(c);
        }
        return choices;
    }

    private static ConsentType type(JsonNode n) {
        for (ConsentType t : ConsentType.values()) {
            if (n.isTextual() && t.name().equals(n.textValue())) {
                return t;
            }
        }
        throw badRequest();
    }

    private static boolean agreed(JsonNode n) {
        if (!n.isBoolean()) {
            throw badRequest();
        }
        return n.booleanValue();
    }

    private static String termsVersion(JsonNode n) {
        String v = n.isTextual() ? n.textValue() : "";
        // 제어 문자(특히 NUL)는 PostgreSQL이 받지 않아 503으로 보이므로 여기서 400
        if (v.isBlank() || v.codePointCount(0, v.length()) > TERMS_VERSION_MAX
                || v.chars().anyMatch(Character::isISOControl)) {
            throw badRequest();
        }
        return v;
    }

    private static ApiException badRequest() {
        return new ApiException(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "request shape is wrong", null);
    }
}
