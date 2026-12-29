package com.dotori.account.api;

import com.dotori.account.phone.PhoneProperties;
import com.dotori.account.sms.SmsSendException;
import com.dotori.account.sms.SmsUnknownException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 오류를 계약 C1 ErrorResponse 모양 {error: {code, message}, traceId}로.
 * 로그에는 예외 종류만 남긴다. 검사 실패 메시지에는 보낸 값(휴대폰 번호)이 들어 있어서 남기지 않는다(SER-013).
 */
@RestControllerAdvice
class ApiErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiErrorHandler.class);

    private final PhoneProperties phone;

    ApiErrorHandler(PhoneProperties phone) {
        this.phone = phone;
    }

    record ErrorBody(String code, String message) {}

    record ErrorResponse(ErrorBody error, String traceId) {}

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ErrorResponse> api(ApiException e) {
        var res = ResponseEntity.status(e.status());
        if (e.retryAfterSeconds() != null) {
            res.header("Retry-After", String.valueOf(e.retryAfterSeconds()));
        }
        return res.body(new ErrorResponse(new ErrorBody(e.code(), e.getMessage()), TraceIdFilter.current()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            HttpMediaTypeNotSupportedException.class})
    ResponseEntity<ErrorResponse> badRequest(Exception e) {
        log.info("bad request: {}", e.getClass().getSimpleName());
        return api(new ApiException(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "request shape is wrong", null));
    }

    /**
     * 문자 업체 장애 · 시간 초과 → 503 SERVER_BUSY(C1 /v1/auth/phone/code).
     * 나갔는지 모르면 보낸 것으로 세므로, 다시 받기 간격(60초)을 알려 준다. 더 짧으면 다시 눌러도 429를 만난다.
     */
    @ExceptionHandler(SmsSendException.class)
    ResponseEntity<ErrorResponse> smsDown(SmsSendException e) {
        log.warn("sms send failed: {}", e.getMessage());
        return api(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVER_BUSY", "sms unavailable",
                e instanceof SmsUnknownException ? phone.resendInterval().toSeconds() : 30L));
    }

    /** 연결이 끊긴 채 @Transactional이 시작되면 DataAccessException이 아니라 TransactionException으로 온다. */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ErrorResponse> dbBusy(Exception e) {
        log.warn("db unavailable: {}", e.getClass().getSimpleName());
        return api(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SERVER_BUSY", "db unavailable", 30L));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> serverError(Exception e) {
        // 예외 메시지에 값이 섞일 수 있어 종류만 남김
        log.error("server error: {}", e.getClass().getName());
        return api(new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "SERVER_ERROR", "unexpected", null));
    }
}
