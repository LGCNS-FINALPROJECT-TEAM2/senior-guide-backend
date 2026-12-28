package com.dotori.guide.dev;

import com.dotori.guide.TestTokens;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 가족 시험(12/31)용 토큰을 가족 수만큼 만든다(WBS 5.2.2.2).
 * 서버가 공개키를 하나만 받으므로 개발용 토큰(DevTokenTool)과 같은 열쇠로 서명하고, 대신 유효 기간을 짧게 한다.
 * 결과는 열쇠 폴더 아래 family/에만 쓴다. 토큰은 화면에 찍지 않고, 개발용 토큰 파일은 건드리지 않는다.
 * 실행: ./gradlew :guide-service:familyTokens -PfamilyCount=5 -PfamilyUntil=2026-12-31T23:59:00+09:00
 */
public final class FamilyTokenTool {

    static final int MAX_COUNT = 20;
    /** 날짜를 잘못 넣어 오래 쓰는 토큰이 나가는 것을 막는다. 토큰 하나만 따로 취소하는 기능은 아직 없다. */
    static final Duration MAX_LIFE = Duration.ofDays(7);

    private FamilyTokenTool() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("need: <key dir> <count> <until, e.g. 2026-12-31T23:59:00+09:00>");
        }
        Path dir = Path.of(args[0]);
        Instant until = OffsetDateTime.parse(args[2]).toInstant();
        List<Path> files = write(dir, Integer.parseInt(args[1]), until, Instant.now());
        System.out.println("가족 토큰 " + (files.size() - 1) + "개, " + args[2] + "까지. 저장한 곳: "
                + dir.resolve("family").toAbsolutePath());
        System.out.println("expired-check.txt는 이미 만료된 토큰입니다. 서버가 401을 주는지 확인할 때만 씁니다");
        System.out.println("토큰은 저장소와 공개 채널에 올리지 않고 받는 사람에게 따로 전합니다");
    }

    static List<Path> write(Path dir, int count, Instant until, Instant now) throws Exception {
        if (count < 1 || count > MAX_COUNT) {
            throw new IllegalArgumentException("count must be 1 to " + MAX_COUNT);
        }
        if (!until.isAfter(now) || until.isAfter(now.plus(MAX_LIFE))) {
            throw new IllegalArgumentException("until must be in the future and within " + MAX_LIFE.toDays() + " days");
        }
        KeyPair keys = DevTokenTool.load(dir);
        Path out = Files.createDirectories(dir.resolve("family"));
        clear(out);
        List<Path> files = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            String account = accountId(i);
            files.add(Files.writeString(out.resolve(account + ".txt"), TestTokens.sign(account, keys, until)));
        }
        files.add(Files.writeString(out.resolve("expired-check.txt"),
                TestTokens.sign(accountId(1), keys, now.minus(Duration.ofHours(2)), now.minus(Duration.ofHours(1)))));
        return files;
    }

    /** dev/spring/seed-family.sh가 만드는 계정 번호와 같아야 한다. */
    static String accountId(int number) {
        return "acc_family_%02d".formatted(number);
    }

    /** 가족 수를 줄여 다시 만들 때 앞서 만든 토큰이 남지 않게 한다. 이 도구가 만든 이름만 지운다. */
    private static void clear(Path out) throws IOException {
        try (var old = Files.newDirectoryStream(out, "acc_family_*.txt")) {
            for (Path file : old) {
                // 이 도구가 만든 이름(acc_family_ + 두 자리 번호)만. 같은 폴더의 메모는 남김
                if (file.getFileName().toString().matches("acc_family_\\d{2}\\.txt")) {
                    Files.delete(file);
                }
            }
        }
    }
}
