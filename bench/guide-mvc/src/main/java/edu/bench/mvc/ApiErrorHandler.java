package edu.bench.mvc;

import edu.bench.common.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 예외 → 약속된 오류 모양 { ok:false, error:{code,message} } 로 바꿈. 모든 컨트롤러에 공통 적용. */
@RestControllerAdvice
public class ApiErrorHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)   // @Valid 실패
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiResponse<Void> invalid(MethodArgumentNotValidException e) {
        String field = e.getBindingResult().getFieldErrors().isEmpty() ? "?"
                : e.getBindingResult().getFieldErrors().get(0).getField();
        return ApiResponse.fail("BAD_REQUEST", "필드 확인: " + field, null);
    }

    @ExceptionHandler(AiClient.AiTimeoutException.class)
    @ResponseStatus(HttpStatus.GATEWAY_TIMEOUT)
    public ApiResponse<Void> timeout() {
        return ApiResponse.fail("AI_TIMEOUT", "AI 응답이 늦어요. 잠시 뒤 다시", null);
    }
}
