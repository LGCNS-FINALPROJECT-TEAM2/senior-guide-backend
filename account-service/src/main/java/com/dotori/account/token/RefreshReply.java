package com.dotori.account.token;

import com.dotori.account.phone.PhoneHasher;
import com.dotori.account.token.TokenIssuer.Issued;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * 유예 동안 DB에 둘 답(새 표 쌍)을 잠그고 푼다. AES-256-GCM, 앞 12바이트는 매번 새로 뽑는 값.
 * 열쇠는 옛 표 원문에서 만들어({@link PhoneHasher#replyKey}) 어느 계정 서버가 받아도 풀 수 있다.
 */
@Component
class RefreshReply {

    private static final int IV = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final PhoneHasher hasher;

    RefreshReply(PhoneHasher hasher) {
        this.hasher = hasher;
    }

    byte[] lock(String oldToken, Issued reply) {
        byte[] iv = new byte[IV];
        RANDOM.nextBytes(iv);
        String text = reply.expiresInSeconds() + "\n" + reply.refreshToken() + "\n" + reply.accessToken();
        byte[] body = run(Cipher.ENCRYPT_MODE, oldToken, iv, text.getBytes(StandardCharsets.UTF_8));
        return ByteBuffer.allocate(IV + body.length).put(iv).put(body).array();
    }

    Issued open(String oldToken, byte[] locked) {
        ByteBuffer b = ByteBuffer.wrap(locked);
        byte[] iv = new byte[IV];
        b.get(iv);
        byte[] body = new byte[b.remaining()];
        b.get(body);
        String[] p = new String(run(Cipher.DECRYPT_MODE, oldToken, iv, body), StandardCharsets.UTF_8).split("\n", 3);
        return new Issued(p[2], p[1], Long.parseLong(p[0]));
    }

    private byte[] run(int mode, String oldToken, byte[] iv, byte[] in) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, new SecretKeySpec(hasher.replyKey(oldToken), "AES"), new GCMParameterSpec(128, iv));
            return c.doFinal(in);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("refresh reply cipher failed", null);
        }
    }
}
