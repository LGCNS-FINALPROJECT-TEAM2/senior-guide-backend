package edu.bench.hybrid;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Sinks;

/**
 * 세션마다 「가장 최근 화면 번호(snapshotId)」와 「진행 중 AI 호출을 끊을 스위치」를 기억.
 * 진짜 서버에선 Redis 세션 Hash 에 latestSnapshotId 를 두고, 스위치는 그 요청을 받은 서버 메모리에 둠
 * (서버가 여러 대면 Redis Pub/Sub 으로 「끊어」 신호를 돌려야 함 → 결과.md 한계 참고).
 */
@Component
public class SessionRegistry {

    /** 요청 한 건의 자리: 화면 번호 + 끊기 스위치(값이 하나 들어오면 「그만」) */
    public record Slot(String snapshotId, Sinks.One<Boolean> cancel) {}

    private final Map<String, Slot> latest = new ConcurrentHashMap<>();

    /** 새 화면 요청이 왔다 → 이걸 최신으로 등록하고 [내 자리, 바로 전 자리]를 돌려줌 */
    public Slot[] register(String sessionId, String snapshotId) {
        Slot mine = new Slot(snapshotId, Sinks.one());
        Slot prev = latest.put(sessionId, mine);
        return new Slot[]{mine, prev};
    }

    public boolean isLatest(String sessionId, String snapshotId) {
        Slot s = latest.get(sessionId);
        return s != null && s.snapshotId().equals(snapshotId);
    }
}
