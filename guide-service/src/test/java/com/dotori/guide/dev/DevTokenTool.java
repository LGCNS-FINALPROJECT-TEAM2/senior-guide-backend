package com.dotori.guide.dev;

import com.dotori.guide.TestTokens;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;

/**
 * 개발용 고정 토큰 만들기(결정 12/16). 계정 서비스가 생기기 전 1차 통합용.
 * 열쇠는 저장소 밖(기본 ~/.dotori-dev)에 한 번 만들고 다시 쓴다. 비밀키 · 토큰은 저장소 · 채팅에 올리지 않는다.
 * 실행: ./gradlew :guide-service:devToken  (계정 번호는 환경 변수 DEV_ACCOUNT_ID, 기본 acc_dev_1)
 */
public final class DevTokenTool {

    private DevTokenTool() {
    }

    public static void main(String[] args) throws Exception {
        Path dir = args.length > 0 ? Path.of(args[0]) : Path.of(System.getProperty("user.home"), ".dotori-dev");
        String account = System.getenv().getOrDefault("DEV_ACCOUNT_ID", "acc_dev_1");
        KeyPair keys = loadOrCreate(dir);
        String token = TestTokens.sign(account, keys, Instant.now().plus(30, ChronoUnit.DAYS));
        Files.writeString(dir.resolve("dev-token.txt"), token);

        System.out.println("열쇠 폴더(저장소 밖): " + dir.toAbsolutePath());
        System.out.println();
        System.out.println(".env.spring 에 넣을 줄(공개키, 비밀 아님):");
        System.out.println("GUIDE_JWT_PUBLIC_KEY=" + Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()));
        System.out.println();
        System.out.println("시험 계정 " + account + " 토큰(30일)은 " + dir.resolve("dev-token.txt").toAbsolutePath()
                + " 에 저장함. 앱 담당자에게는 공개 채널 말고 따로 전달");
    }

    private static KeyPair loadOrCreate(Path dir) throws Exception {
        Path priv = dir.resolve("dev-jwt-private.b64");
        Path pub = dir.resolve("dev-jwt-public.b64");
        if (Files.exists(priv) && Files.exists(pub)) {
            return load(dir);
        }
        Files.createDirectories(dir);
        KeyPair keys = TestTokens.generate();
        Files.writeString(priv, Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded()));
        Files.writeString(pub, Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()));
        return keys;
    }

    /** 이미 있는 열쇠만 읽는다. 없으면 새로 만들지 않고 실패한다(새 열쇠로 찍은 토큰은 서버가 안 받음). */
    static KeyPair load(Path dir) throws Exception {
        KeyFactory rsa = KeyFactory.getInstance("RSA");
        PrivateKey p = rsa.generatePrivate(new PKCS8EncodedKeySpec(decode(dir.resolve("dev-jwt-private.b64"))));
        PublicKey q = rsa.generatePublic(new X509EncodedKeySpec(decode(dir.resolve("dev-jwt-public.b64"))));
        return new KeyPair(q, p);
    }

    private static byte[] decode(Path p) throws Exception {
        return Base64.getDecoder().decode(Files.readString(p).strip());
    }
}
