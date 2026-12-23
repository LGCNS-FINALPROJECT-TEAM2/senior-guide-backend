package com.dotori.guide.session;

import static org.assertj.core.api.Assertions.assertThat;

import com.dotori.guide.api.GuideDtos.IntentResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class MemoryRequestLedgerTest {

    private Instant now = Instant.parse("2026-12-23T00:00:00Z");
    private final MemoryRequestLedger ledger = new MemoryRequestLedger(new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId z) { return this; }
        @Override public Instant instant() { return now; }
    });

    private static IntentResponse res(String requestId, String utteranceId, String status) {
        return new IntentResponse("gs_1", requestId, utteranceId, status, null, null, null, null, null, "말", null);
    }

    @Test
    void replaysSameRequestAndWaitedUtterance() {
        var t = ledger.of("gs_1");
        assertThat(t.replay("r1", "u1", false)).isNull();
        t.record(res("r1", "u1", "WAIT"));
        assertThat(t.replay("r1", "u1", false)).isNull();
        t.record(res("r2", "u1", "ASK"));
        // WAIT를 받았던 요청이 늦게 다시 와도 그 발언의 답을 이번 번호로
        assertThat(t.replay("r1", "u1", false)).isEqualTo(res("r1", "u1", "ASK"));
        assertThat(t.replay("r2", "u1", false)).isEqualTo(res("r2", "u1", "ASK"));
        assertThat(t.replay("r3", "u1", true)).isEqualTo(res("r3", "u1", "ASK"));
        assertThat(t.replay("r2", "u2", false)).isNull();
    }

    @Test
    void forgetsEndedAndIdleSessions() {
        ledger.of("gs_1").record(res("r1", "u1", "ASK"));
        ledger.clear("gs_1");
        assertThat(ledger.size()).isZero();

        ledger.of("gs_1").record(res("r1", "u1", "ASK"));
        now = now.plus(Duration.ofMinutes(31));
        ledger.of("gs_2");
        assertThat(ledger.size()).isEqualTo(1);
        assertThat(ledger.of("gs_1").replay("r1", "u1", false)).isNull();
    }
}
