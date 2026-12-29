package com.dotori.account.sms;

/**
 * 문자가 나갔는지 모르는 실패(요청은 보냈는데 답을 못 받음 · 업체 5xx). 이미 나가서 요금이 붙었을 수 있으므로
 * 「보낸 수」는 되돌리지 않는다(PhoneCodeService.sendCode). 메시지에 휴대폰 번호 · 문자 내용을 넣지 않는다.
 */
public class SmsUnknownException extends SmsSendException {
    public SmsUnknownException(String message) {
        super(message);
    }
}
