package com.dotori.guide.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 계약 C1 0.11.0의 intent · next · end 요청 · 응답(이번에 쓰는 칸만).
 * 모르는 칸은 무시한다(C4 compat). 응답은 값이 없는 칸을 보내지 않는다.
 */
public final class GuideDtos {

    /** C3 package 모양(C1 installedApps 항목과 같음). */
    public static final String PACKAGE = "^[a-zA-Z][\\w.]*$";

    /** C1 end · TraceBatch endType(0.16.0 USER_REPORTED_DONE 포함). */
    public static final String END_TYPE = "COMPLETED|USER_REPORTED_DONE|USER_STOP|LEFT_APP|OUT_OF_SCOPE";

    private GuideDtos() {
    }

    // ---------- intent ----------
    public record IntentRequest(
            @Size(max = 64) String sessionId,
            @NotBlank @Size(max = 64) String requestId,
            @NotBlank @Size(max = 64) String utteranceId,
            String stuck,
            @Valid IntentInput input,
            // C1 0.16.1: 50개까지 · 항목은 C3 package 모양(null 항목 · 잘못된 이름은 400, 우진님 #31 12/21)
            @Size(max = 50) List<@NotNull @Size(min = 1, max = 200) @Pattern(regexp = PACKAGE) String> installedApps,
            Map<String, Object> userContext) {

        public boolean waiting() {
            return "WAITING".equals(stuck);
        }
    }

    public record IntentInput(@NotBlank String type, @Size(max = 500) String text, String value) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record IntentResponse(
            String sessionId,
            String requestId,
            String utteranceId,
            String status,
            List<Notice> notices,
            Long retryAfterMs,
            Ask ask,
            AppRef app,
            Goal goal,
            String say,
            String reason) {

        /** 같은 답을 다른 요청 번호로(WAIT 재조회 재전송). */
        public IntentResponse withRequestId(String id) {
            return new IntentResponse(sessionId, id, utteranceId, status, notices, retryAfterMs, ask, app, goal, say,
                    reason);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Notice(String reason, String text) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Ask(String type, String text, List<String> options) {
    }

    /** intent의 OPEN_APP은 deeplink를 null로도 보낸다(C1 예시와 같게). */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AppRef(@JsonProperty("package") String packageName, String deeplink) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Goal(
            @JsonProperty("package") String packageName,
            String task,
            Map<String, Object> slots) {
    }

    // ---------- next ----------
    public record NextRequest(
            @NotBlank @Size(max = 64) String sessionId,
            @NotBlank @Size(max = 64) String requestId,
            @NotBlank @Size(max = 64) String snapshotId,
            @NotNull @Valid AppInfo app,
            @NotNull @Valid Screen screen,
            @NotBlank String stuck,
            Map<String, Object> goal,
            @Valid Confirmation confirmation) {

        public boolean waiting() {
            return "WAITING".equals(stuck);
        }

        /** 넘겼는데 목록이 그대로(목록 끝, C1 0.18.0). 화면 번호는 앞의 scroll 답과 같다. */
        public boolean noMove() {
            return "NO_MOVE".equals(stuck);
        }
    }

    /** CONFIRM에 대한 「네 / 아니요」(C1 next.confirmation). */
    public record Confirmation(
            @NotBlank @Size(max = 64) String confirmId,
            @NotNull @Pattern(regexp = "YES|NO") String answer) {

        public boolean yes() {
            return "YES".equals(answer);
        }
    }

    /** CONFIRM에 대한 「네 / 아니요」(C1 next.confirmation). */
    public record Confirmation(
            @NotBlank @Size(max = 64) String confirmId,
            @NotNull @Pattern(regexp = "YES|NO") String answer) {

        public boolean yes() {
            return "YES".equals(answer);
        }
    }

    public record AppInfo(
            @NotBlank @JsonProperty("package") String packageName,
            String versionName,
            Integer versionCode) {
    }

    public record Screen(String activity, @NotEmpty @Size(max = 300) List<@NotNull @Valid Element> elements) {

        /** 같은 번호가 둘이면 AI가 고른 칸이 어느 것인지 알 수 없어 400(C1 「이 화면 안 번호」). */
        @AssertTrue
        public boolean isIdxUnique() {
            if (elements == null) {
                return true;
            }
            List<Integer> all = elements.stream().filter(Objects::nonNull).map(Element::idx).toList();
            return all.stream().distinct().count() == all.size();
        }
    }

    public record Element(
            @NotNull @PositiveOrZero Integer idx,
            String rid,
            String cls,
            @Size(max = 300) String text,
            @Size(max = 300) String desc,
            @NotBlank String role,
            @NotNull Boolean clickable,
            Boolean selected,
            Boolean editable,
            Boolean password,
            Boolean filled,
            List<Integer> bounds,
            @NotBlank String src,
            Boolean enabled,
            Boolean checked,
            Boolean scrollable,
            Integer parentIdx) {

        /**
         * AI · 응답 · 기록에 써도 되는 글자. 앱이 값을 가려야 하는 칸(filled가 오거나 비밀번호)인데
         * 값이 함께 오면 없는 것으로 본다(C1 Element.filled: 이 칸을 보내면 text는 null).
         */
        public String safeText() {
            return filled != null || Boolean.TRUE.equals(password) ? null : text;
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record NextResponse(
            String requestId,
            String snapshotId,
            String sessionId,
            String status,
            Target target,
            Scroll scroll,
            String say,
            String source,
            Double confidence,
            String expectNext,
            String reason,
            Long retryAfterMs,
            Ask ask,
            NextApp app,
            Blocked blocked,
            Timing timing,
            String sensitiveKind,
            String sub,
            Confirm confirm,
            String tapPolicy,
            String confirmedId) {

        /** 민감 화면이 아닌 답. sensitiveKind는 STOP + SENSITIVE_SCREEN일 때만 나감(C1 0.14.0). */
        public NextResponse(String requestId, String snapshotId, String sessionId, String status, Target target,
                            Scroll scroll, String say, String source, Double confidence, String expectNext,
                            String reason, Long retryAfterMs, Ask ask, NextApp app, Blocked blocked, Timing timing) {
            this(requestId, snapshotId, sessionId, status, target, scroll, say, source, confidence, expectNext,
                    reason, retryAfterMs, ask, app, blocked, timing, null);
        }

        public NextResponse(String requestId, String snapshotId, String sessionId, String status, Target target,
                            Scroll scroll, String say, String source, Double confidence, String expectNext,
                            String reason, Long retryAfterMs, Ask ask, NextApp app, Blocked blocked, Timing timing,
                            String sensitiveKind) {
            this(requestId, snapshotId, sessionId, status, target, scroll, say, source, confidence, expectNext,
                    reason, retryAfterMs, ask, app, blocked, timing, sensitiveKind, null, null, null, null);
        }

        /** CONFIRM: 물을 말을 붙임. */
        public NextResponse asking(Confirm confirm, String sub) {
            return new NextResponse(requestId, snapshotId, sessionId, status, target, scroll, say, source, confidence,
                    expectNext, reason, retryAfterMs, ask, app, blocked, timing, sensitiveKind, sub, confirm, null,
                    null);
        }

        /** 「네」를 듣고 짚는 GUIDE. */
        public NextResponse confirmed(String confirmId) {
            return new NextResponse(requestId, snapshotId, sessionId, status, target, scroll, say, source, confidence,
                    expectNext, reason, retryAfterMs, ask, app, blocked, timing, sensitiveKind, sub, null,
                    "CONFIRM_THEN_GUIDE", confirmId);
        }

        /** 앞서 준 답을 이 요청 번호로 다시. sessionId는 새 세션을 연 답에만 나가므로 뺌(C1 NextResponse.sessionId). */
        public NextResponse replayed(String id) {
            return new NextResponse(id, snapshotId, null, status, target, scroll, say, source, confidence,
                    expectNext, reason, retryAfterMs, ask, app, blocked, timing, sensitiveKind, sub, confirm,
                    tapPolicy, confirmedId);
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Target(int idx, String text) {
    }

    public record Scroll(String dir, String mode) {
    }

    /** CONFIRM일 때 물을 것(C1 Confirm). amount는 못 읽으면 안 나감. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Confirm(String confirmId, String say, String kind, String amount, long expiresInMs) {
    }

    public record NextApp(@JsonProperty("package") String packageName) {
    }

    public record Blocked(String reason, String message) {
    }

    public record Timing(long serverMs, long aiMs) {
    }

    // ---------- end ----------
    public record EndRequest(
            @NotBlank @Size(max = 64) String sessionId,
            @NotBlank @Size(max = 64) String requestId,
            @NotBlank @Pattern(regexp = END_TYPE) String endType,
            String snapshotId,
            @PositiveOrZero Integer localSteps) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record EndResponse(String sessionId, String status, String say, boolean alreadyEnded) {
    }

    // ---------- error ----------
    public record ErrorResponse(ErrorBody error, String traceId) {
    }

    public record ErrorBody(String code, String message) {
    }
}
