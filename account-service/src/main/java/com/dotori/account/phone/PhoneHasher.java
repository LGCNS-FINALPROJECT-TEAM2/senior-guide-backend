package com.dotori.account.phone;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * 번호 · 인증번호 · 표를 DB에 넣기 전에 알아볼 수 없는 값으로 바꾸는 곳은 여기 하나(결정_기록 12/19 C1a ③).
 *
 * 왜 HMAC인가: 휴대폰 번호는 010 뒤 8자리라 경우의 수가 1억 개뿐이다. 그냥 SHA-256이면 DB가 새는 순간
 * 1억 개를 다 해시해 보는 것으로 몇 분 안에 풀린다. 비밀 열쇠를 섞으면 열쇠 없이는 그 계산을 할 수 없다.
 * 같은 번호는 늘 같은 값이 나와서 「이 번호의 한도 줄」을 찾을 수 있다(암호화와 달리 되돌릴 수는 없음).
 *
 * 용도마다 앞에 이름(phone| · code| · token|)을 붙여, 같은 글자라도 용도가 다르면 다른 값이 나오게 한다.
 */
@Component
public class PhoneHasher {

    private static final int MIN_KEY_CHARS = 32;

    private final SecretKeySpec key;

    public PhoneHasher(PhoneProperties props) {
        String k = props.hmacKey();
        if (k == null || k.length() < MIN_KEY_CHARS) {
            // 열쇠 없이 뜨면 번호를 해시할 수 없다 → 아예 시작하지 않는 편이 안전
            throw new IllegalStateException(
                    "dotori.phone.hmac-key (ACCOUNT_PHONE_HMAC_KEY) must be at least " + MIN_KEY_CHARS + " chars");
        }
        this.key = new SecretKeySpec(k.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    /** 휴대폰 번호 → phone_key(64자). 한도 · 막힘 · (C1b) 가입 여부를 이 값으로 찾는다. */
    public String phoneKey(String phoneNumber) {
        return hmac("phone|" + phoneNumber);
    }

    /** 인증번호는 verifyId와 묶어서 해시한다. 다른 verifyId의 해시를 옮겨 와도 맞지 않게. */
    public String codeHash(String verifyId, String code) {
        return hmac("code|" + verifyId + "|" + code);
    }

    public String tokenHash(String token) {
        return hmac("token|" + token);
    }

    /** 새로 받기 표(refreshToken) → refresh_token.token_hash. 번호 확인 표와 접두가 달라 서로 바꿔 쓸 수 없다. */
    public String refreshHash(String refreshToken) {
        return hmac("refresh|" + refreshToken);
    }

    /**
     * 유예 동안 둘 답을 잠글 열쇠(32바이트). 옛 표 원문을 섞으므로 DB만 새도, DB와 서버 열쇠가 같이 새도
     * 그 표를 가진 폰의 요청 없이는 풀 수 없다. 열쇠를 따로 보관하지 않아도 된다.
     */
    public byte[] replyKey(String refreshToken) {
        return HexFormat.of().parseHex(hmac("refresh-reply|" + refreshToken));
    }

    /** 걸리는 시간이 값에 따라 달라지지 않게 비교(맞은 글자 수를 시간으로 알아내지 못하게). */
    public static boolean sameHash(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII), b.getBytes(StandardCharsets.US_ASCII));
    }

    private String hmac(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
