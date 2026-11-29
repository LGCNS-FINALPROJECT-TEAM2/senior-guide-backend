package edu.bench.common;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/**
 * 폰 → 서버 요청 ①  POST /v1/guide/next  의 몸통(JSON)을 담는 DTO.
 * 필드 이름은 제출문서/5.1.3_API초안_1127.md 1-1절 ① 을 따름(+ v0.3 제안 snapshotId).
 *
 * record = 「값만 담는 상자」. 생성자 · getter · equals 를 자바가 알아서 만들어 줌.
 * @NotBlank 등은 컨트롤러에서 @Valid 를 붙였을 때만 검사됨 → 틀리면 400 BAD_REQUEST.
 */
public record GuideNextRequest(
        @NotBlank String sessionId,          // 어느 어르신의 길잡이 세션인지
        @NotBlank String snapshotId,         // 이 화면 한 장의 번호. 늦게 온 답을 버릴 때 비교하는 값(v0.3 제안)
        @Valid @NotNull AppInfo app,         // 어떤 앱 화면인지
        @Valid @NotNull Screen screen,       // 화면에서 읽은 글자 칸들
        LastStep lastStep,                   // 지난 안내에서 실제로 누른 칸(없으면 null)
        String stuck                         // NONE / USER / TIMEOUT (2절 ⓓ 제안)
) {
    /** "package"는 자바 예약어라 필드 이름을 packageName 으로 두고 JSON 이름만 package 로 맞춤 */
    public record AppInfo(@JsonProperty("package") @NotBlank String packageName, Long versionCode) {}

    public record Screen(String fingerprint, String activity,
                         @NotEmpty @Valid List<Element> elements) {}

    /** 화면 칸 하나. AI는 이 idx(번호)만 골라 돌려줌(2절 ⓐ: 좌표를 지어낼 길을 없앰) */
    public record Element(@NotNull Integer idx, String text, String role, Boolean selected) {}

    public record LastStep(String stepId, String clickedLabel) {}
}
