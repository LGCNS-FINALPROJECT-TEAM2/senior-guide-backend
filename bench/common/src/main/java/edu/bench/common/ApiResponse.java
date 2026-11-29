package edu.bench.common;

/**
 * 공통 응답 봉투 { ok, data | error, traceId } (API 초안 1절 「공통」).
 * 성공이면 data, 실패면 error 하나만 채움.
 */
public record ApiResponse<T>(boolean ok, T data, ApiError error, String traceId) {

    public record ApiError(String code, String message) {}

    public static <T> ApiResponse<T> ok(T data, String traceId) {
        return new ApiResponse<>(true, data, null, traceId);
    }

    public static <T> ApiResponse<T> fail(String code, String message, String traceId) {
        return new ApiResponse<>(false, null, new ApiError(code, message), traceId);
    }
}
