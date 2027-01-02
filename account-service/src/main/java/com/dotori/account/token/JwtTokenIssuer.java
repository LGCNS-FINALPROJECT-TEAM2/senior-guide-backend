package com.dotori.account.token;

import com.dotori.account.phone.PhoneHasher;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 출입증 = RS256 JWT(sub = 계정 번호 · iss · iat · exp). 안내 서비스는 공개키로 서명과 exp를 확인하고 sub만 읽는다(ADR-11).
 * 새로 받기 표 = 무작위 32바이트, DB에는 HMAC만(refresh_token, 30일). 가입 · 로그인과 같은 트랜잭션에서 저장된다.
 *
 * <p>비밀키는 ACCOUNT_JWT_PRIVATE_KEY(PKCS#8 PEM, 또는 머리줄 없는 base64 = devToken의 dev-jwt-private.b64).
 * 비어 있으면 어느 프로필에서도 서버가 시작하지 않는다(고정 인증번호와 달리 개발 예외 없음).
 */
@Component
public class JwtTokenIssuer implements TokenIssuer {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final TokenProperties props;
    private final RSASSASigner signer;
    private final PhoneHasher hasher;
    private final JdbcClient db;
    private final Clock clock;

    public JwtTokenIssuer(TokenProperties props, PhoneHasher hasher, JdbcClient db, Clock clock) {
        this.props = props;
        this.signer = new RSASSASigner(readPrivateKey(props.privateKey()));
        this.hasher = hasher;
        this.db = db;
        this.clock = clock;
    }

    @Override
    public Issued issue(String accountId) {
        return renew(accountId, UUID.randomUUID());
    }

    @Override
    public Issued renew(String accountId, UUID sessionId) {
        Instant now = clock.instant();
        String access = sign(accountId, now);
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        db.sql("""
                INSERT INTO refresh_token (account_id, session_id, token_hash, created_at, expires_at)
                VALUES (:a, :s, :h, :now, :exp)""")
                .param("a", accountId).param("s", sessionId).param("h", hasher.refreshHash(refresh))
                .param("now", now.atOffset(ZoneOffset.UTC))
                .param("exp", now.plus(props.refreshTtl()).atOffset(ZoneOffset.UTC))
                .update();
        return new Issued(access, refresh, props.accessTtl().toSeconds());
    }

    private String sign(String accountId, Instant now) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(accountId)
                .issuer(props.issuer())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(props.accessTtl())))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        try {
            jwt.sign(signer);
        } catch (JOSEException e) {
            throw new IllegalStateException("jwt signing failed", e);
        }
        return jwt.serialize();
    }

    /** PEM 머리줄 · 줄바꿈 · 띄어쓰기를 걷어 내고 base64 PKCS#8로 읽는다. 비었거나 못 읽으면 시작하지 않음. */
    static PrivateKey readPrivateKey(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalStateException("dotori.token.private-key (ACCOUNT_JWT_PRIVATE_KEY) is empty");
        }
        String body = text.replaceAll("-----(BEGIN|END) [A-Z ]+-----", "").replaceAll("\\s", "");
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
        } catch (Exception e) {
            // 열쇠 값은 메시지에 넣지 않음
            throw new IllegalStateException("ACCOUNT_JWT_PRIVATE_KEY is not an RSA PKCS#8 key", null);
        }
    }
}
