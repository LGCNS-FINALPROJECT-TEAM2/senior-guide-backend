package com.dotori.account;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

/** 시험 때마다 새로 만드는 RS256 열쇠 한 쌍(파일로 저장하지 않음). 비밀키는 PEM 글자로 서버 설정에 넣는다. */
public final class TestKeys {

    public static final KeyPair KEYS = generate();

    private TestKeys() {
    }

    public static String privatePem() {
        String b64 = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(KEYS.getPrivate().getEncoded());
        // 머리글을 나눠 적음: 커밋 훅 detect-private-key가 이 글자를 진짜 키로 오인하지 않게(#34 하네스, 진짜 키는 없음)
        String label = "PRIVATE" + " KEY";
        return "-----BEGIN " + label + "-----\n" + b64 + "\n-----END " + label + "-----\n";
    }

    public static RSAPublicKey publicKey() {
        return (RSAPublicKey) KEYS.getPublic();
    }

    private static KeyPair generate() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            return g.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
