package com.dotori.guide.dev;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dotori.guide.TestTokens;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** 5.2.2.2 가족 시험용 토큰. 시험마다 새 열쇠를 임시 폴더에 만든다. */
class FamilyTokenToolTest {

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant UNTIL = NOW.plus(Duration.ofDays(2));

    @TempDir Path dir;
    private NimbusJwtDecoder decoder;

    @BeforeEach
    void keys() throws Exception {
        KeyPair keys = TestTokens.generate();
        save("dev-jwt-private.b64", keys.getPrivate().getEncoded());
        save("dev-jwt-public.b64", keys.getPublic().getEncoded());
        decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) keys.getPublic()).build();
    }

    @Test
    void eachFamilyGetsItsOwnTokenAndDevTokenStays() throws Exception {
        Files.writeString(dir.resolve("dev-token.txt"), "keep");

        FamilyTokenTool.write(dir, 3, UNTIL, NOW);

        for (String account : new String[] {"acc_family_01", "acc_family_02", "acc_family_03"}) {
            var jwt = decoder.decode(read(account));
            assertThat(jwt.getSubject()).isEqualTo(account);
            assertThat(jwt.getExpiresAt()).isEqualTo(UNTIL);
        }
        assertThat(dir.resolve("dev-token.txt")).hasContent("keep");
    }

    @Test
    void expiredCheckTokenIsRejected() throws Exception {
        FamilyTokenTool.write(dir, 1, UNTIL, NOW);

        String expired = read("expired-check");
        assertThatThrownBy(() -> decoder.decode(expired)).isInstanceOf(JwtException.class)
                .hasMessageContaining("Jwt expired at");
    }

    @Test
    void fewerFamiliesLeavesNoOldToken() throws Exception {
        FamilyTokenTool.write(dir, 3, UNTIL, NOW);
        String[] others = {"acc_family_notes.txt", "acc_family_00.txt", "acc_family_21.txt", "acc_family_99.txt"};
        for (String other : others) {
            Files.writeString(dir.resolve("family").resolve(other), "keep");
        }
        FamilyTokenTool.write(dir, 1, UNTIL, NOW);

        assertThat(dir.resolve("family").toFile().list()).hasSize(others.length + 2)
                .contains("acc_family_01.txt", "expired-check.txt");
        for (String other : others) {
            assertThat(dir.resolve("family").resolve(other)).hasContent("keep");
        }
    }

    @Test
    void wrongCountOrTooLongLifeMakesNothing() {
        assertThatThrownBy(() -> FamilyTokenTool.write(dir, 0, UNTIL, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FamilyTokenTool.write(dir, 21, UNTIL, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FamilyTokenTool.write(dir, 1, NOW, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FamilyTokenTool.write(dir, 1, NOW.plus(Duration.ofDays(8)), NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(dir.resolve("family")).doesNotExist();
    }

    @Test
    void missingKeyFailsInsteadOfMakingANewOne() throws Exception {
        Files.delete(dir.resolve("dev-jwt-private.b64"));

        assertThatThrownBy(() -> FamilyTokenTool.write(dir, 1, UNTIL, NOW)).isInstanceOf(NoSuchFileException.class);
        assertThat(dir.resolve("dev-jwt-private.b64")).doesNotExist();
        assertThat(dir.resolve("family")).doesNotExist();
    }

    private String read(String name) throws Exception {
        return Files.readString(dir.resolve("family").resolve(name + ".txt"));
    }

    private void save(String name, byte[] der) throws Exception {
        Files.writeString(dir.resolve(name), Base64.getEncoder().encodeToString(der));
    }
}
