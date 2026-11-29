package edu.bench.flux;

import edu.bench.common.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebExchangeBindException;

/** @Valid 실패 → 400 BAD_REQUEST (WebFlux는 예외 이름이 MVC와 다름: WebExchangeBindException) */
@RestControllerAdvice
public class ApiErrorHandler {
    @ExceptionHandler(WebExchangeBindException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiResponse<Void> invalid(WebExchangeBindException e) {
        String field = e.getFieldErrors().isEmpty() ? "?" : e.getFieldErrors().get(0).getField();
        return ApiResponse.fail("BAD_REQUEST", "필드 확인: " + field, null);
    }
}
