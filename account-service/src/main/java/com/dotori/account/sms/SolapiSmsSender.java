package com.dotori.account.sms;

import com.dotori.account.phone.PhoneProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 솔라피로 문자를 실제로 보낸다. dotori.sms.provider=solapi일 때만 켜진다(평소는 MockSmsSender).
 *
 * 다시 보내지 않는다: 답을 못 받은 요청은 이미 나갔을 수 있어, 다시 보내면 문자 두 통과 요금 두 번이 된다.
 * 로그 · 예외에는 HTTP 상태와 업체 오류 코드만 남긴다. 업체 오류 문장에는 번호가 섞일 수 있어 안 남긴다(SER-013).
 */
@Component
@ConditionalOnProperty(name = "dotori.sms.provider", havingValue = "solapi")
public class SolapiSmsSender implements SmsSender {

    private static final Logger log = LoggerFactory.getLogger(SolapiSmsSender.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    /** 단문 한 통의 한도(C4 sms_bytes_max). 솔라피는 완성형 한글(EUC-KR) 바이트로 센다. */
    private static final int SMS_BYTES_MAX = 90;
    private static final Charset EUC_KR = Charset.forName("EUC-KR");

    private final SolapiProperties props;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final URI sendUri;
    private final HttpClient http;

    public SolapiSmsSender(SolapiProperties props, PhoneProperties phone, ObjectMapper mapper, Clock clock) {
        require(filled(props.apiKey()), "ACCOUNT_SOLAPI_API_KEY is required");
        require(filled(props.apiSecret()), "ACCOUNT_SOLAPI_API_SECRET is required");
        require(props.from() != null && props.from().matches("[0-9]{8,12}"), "ACCOUNT_SOLAPI_FROM must be digits only");
        // 고정 인증번호와 진짜 문자를 같이 켜면, 누구나 아는 번호를 돈 내고 보내게 된다
        require(!filled(phone.devFixedCode()), "ACCOUNT_DEV_FIXED_CODE cannot be used with a real sms provider");
        URI base = URI.create(props.baseUrl());
        require("https".equals(base.getScheme()) || "localhost".equals(base.getHost()), "solapi base-url must be https");
        this.props = props;
        this.mapper = mapper;
        this.clock = clock;
        this.sendUri = base.resolve("/messages/v4/send-many/detail");
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(props.connectTimeout()).build();
    }

    @Override
    public void send(String phoneNumber, String text) {
        if (text.getBytes(EUC_KR).length > SMS_BYTES_MAX) {
            throw new SmsSendException("solapi not called: text over " + SMS_BYTES_MAX + " bytes");
        }
        HttpResponse<String> res = call(HttpRequest.newBuilder(sendUri)
                .header("Authorization", authorization())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body(phoneNumber, text)))
                .build());
        check(res);
        log.info("solapi sms accepted chars={}", text.length());
    }

    /** 본문까지 다 받는 시간을 timeout 하나로 묶는다. HttpRequest.timeout은 머리줄까지만 재서 본문이 멈추면 안 끝난다. */
    private HttpResponse<String> call(HttpRequest req) {
        CompletableFuture<HttpResponse<String>> f = http.sendAsync(req, HttpResponse.BodyHandlers.ofString());
        try {
            return f.get(props.timeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            f.cancel(true);
            throw new SmsUnknownException("solapi timeout");
        } catch (InterruptedException e) {
            f.cancel(true);
            Thread.currentThread().interrupt();
            throw new SmsUnknownException("solapi interrupted");
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            String kind = c.getClass().getSimpleName();
            // 연결도 못 했으면 확실히 안 나감. 그 밖(보내다 끊김)은 모름
            if (c instanceof ConnectException || c instanceof HttpConnectTimeoutException) {
                throw new SmsSendException("solapi not reachable: " + kind);
            }
            throw new SmsUnknownException("solapi connection lost: " + kind);
        }
    }

    private void check(HttpResponse<String> res) {
        int status = res.statusCode();
        JsonNode json = parse(res.body());
        if (status >= 500) {
            throw new SmsUnknownException("solapi http=" + status + " code=" + code(json.path("errorCode")));
        }
        if (status < 200 || status >= 300) {
            // 키 오류 · 잔액 부족 · 미등록 발신 번호 등: 접수되지 않음
            throw new SmsSendException("solapi http=" + status + " code=" + code(json.path("errorCode")));
        }
        // 200이어도 그 문자만 접수에 실패할 수 있다. 접수된 수를 직접 본다
        JsonNode failed = json.path("failedMessageList");
        if (failed.size() > 0) {
            throw new SmsSendException("solapi rejected code=" + code(failed.path(0).path("statusCode")));
        }
        if (json.path("groupInfo").path("count").path("registeredSuccess").asInt(0) < 1) {
            throw new SmsUnknownException("solapi http=" + status + " unexpected body");
        }
    }

    private JsonNode parse(String body) {
        try {
            JsonNode n = mapper.readTree(body == null ? "" : body);
            return n == null ? mapper.missingNode() : n;
        } catch (JsonProcessingException e) {
            return mapper.missingNode();
        }
    }

    /** 업체가 준 코드가 코드처럼 생겼을 때만 로그에. 숫자만 긴 값은 번호일 수 있어 뺀다. */
    private static String code(JsonNode n) {
        String s = n.asText("");
        return s.matches("[A-Za-z][A-Za-z0-9_]{0,39}|[0-9]{4}") ? s : "unknown";
    }

    private String body(String to, String text) {
        // SMS로 못 박고 자동 바꾸기를 끔: 글이 길어져도 더 비싼 장문(LMS)으로 나가지 않게
        Map<String, Object> message = Map.of(
                "to", to, "from", props.from(), "text", text, "type", "SMS", "autoTypeDetect", false);
        try {
            return mapper.writeValueAsString(Map.of("messages", List.of(message)));
        } catch (JsonProcessingException e) {
            throw new SmsSendException("solapi request not built");
        }
    }

    /** 솔라피 API Key 인증: signature = HMAC-SHA256(secret, date + salt)의 16진수. 공식 Node SDK authenticator.ts와 같음. */
    private String authorization() {
        String date = clock.instant().truncatedTo(ChronoUnit.SECONDS).toString();
        byte[] raw = new byte[16];
        RANDOM.nextBytes(raw);
        String salt = HexFormat.of().formatHex(raw);
        return "HMAC-SHA256 apiKey=" + props.apiKey() + ", date=" + date + ", salt=" + salt
                + ", signature=" + sign(props.apiSecret(), date + salt);
    }

    static String sign(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable");
        }
    }

    private static boolean filled(String s) {
        return s != null && !s.isBlank();
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new IllegalStateException(message);
        }
    }
}
