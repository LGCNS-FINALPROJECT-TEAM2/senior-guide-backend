package com.dotori.guide.api;

import com.dotori.guide.api.GuideDtos.ErrorBody;
import com.dotori.guide.api.GuideDtos.ErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 오류를 계약 C1 ErrorResponse 모양으로. AI 문제는 오류가 아니라 200 + status로 나간다. */
@RestControllerAdvice
class ApiErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiErrorHandler.class);

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            BadRequestException.class})
    ResponseEntity<ErrorResponse> badRequest(Exception e) {
        log.info("bad request: {}", e.getClass().getSimpleName());
        return body(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "request shape or meaning is wrong");
    }

    @ExceptionHandler(SessionNotFoundException.class)
    ResponseEntity<ErrorResponse> notFound() {
        return body(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "start again with intent");
    }

    /** DB를 읽지 못한 것은 404가 아니라 503(C1 SessionNotFound 설명). */
    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ErrorResponse> dbBusy(DataAccessException e) {
        log.warn("db unavailable: {}", e.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "30")
                .body(new ErrorResponse(new ErrorBody("SERVER_BUSY", "db unavailable"), TraceIdFilter.current()));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> serverError(Exception e) {
        log.error("server error", e);
        return body(HttpStatus.INTERNAL_SERVER_ERROR, "SERVER_ERROR", "unexpected");
    }

    private static ResponseEntity<ErrorResponse> body(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status)
                .body(new ErrorResponse(new ErrorBody(code, message), TraceIdFilter.current()));
    }
}
