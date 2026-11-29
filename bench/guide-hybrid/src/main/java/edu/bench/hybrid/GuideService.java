package edu.bench.hybrid;

import edu.bench.common.ApiResponse;
import edu.bench.common.GuideMapper;
import edu.bench.common.GuideNextRequest;
import edu.bench.common.GuideStep;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * WebFlux 판 서비스. 「할 일 순서」를 Mono 사슬로 적어 두면, 실제 실행은 AI 답이 올 때 일어남.
 *
 * 늦은 답(화면이 이미 바뀐 뒤 도착한 옛 안내) 다루기 — policy:
 *   none     : 아무것도 안 함. 늦은 답도 그대로 폰에 감(기준선)
 *   snapshot : (가) AI 답이 왔을 때 이 화면 번호가 아직 「최신」인지 보고, 아니면 버림(409 STALE_SNAPSHOT)
 *   cancel   : (나) 같은 세션에 새 화면 요청이 오면 진행 중이던 AI 호출을 바로 끊음(409 CANCELLED_BY_NEWER)
 *              + (가)의 검사도 같이 함
 */
@Service
public class GuideService {

    private final AiClient ai;
    private final SessionRegistry sessions;

    public GuideService(AiClient ai, SessionRegistry sessions) {
        this.ai = ai;
        this.sessions = sessions;
    }

    public Mono<ResponseEntity<ApiResponse<GuideStep>>> next(GuideNextRequest req, String policy) {
        long t0 = System.currentTimeMillis();
        String traceId = UUID.randomUUID().toString().substring(0, 12);
        String sid = req.sessionId(), snap = req.snapshotId();

        // 1) 이 화면을 세션의 「최신 화면」으로 등록
        SessionRegistry.Slot[] slots = sessions.register(sid, snap);
        SessionRegistry.Slot mine = slots[0], prev = slots[1];

        // 2) (나) 취소: 바로 전 화면의 AI 호출이 아직 돌고 있으면 스위치를 눌러 끊음
        if ("cancel".equals(policy) && prev != null) {
            prev.cancel().tryEmitValue(Boolean.TRUE);
        }

        // 3) AI 부르기(아직 실행 안 됨, 「부를 계획」만 만듦)
        Mono<ApiResponse<GuideStep>> work = ai.pick(GuideMapper.toAi(req))
                .map(answer -> ApiResponse.ok(
                        GuideMapper.toStep(req, answer, System.currentTimeMillis() - t0), traceId));

        if ("cancel".equals(policy)) {
            // 스위치가 눌리면 AI 기다리기를 그만둠 → WebClient가 AI 서버 연결을 끊음 → AI도 생각을 멈춤
            work = work.takeUntilOther(mine.cancel().asMono())
                    .switchIfEmpty(Mono.fromSupplier(() ->
                            ApiResponse.fail("CANCELLED_BY_NEWER", "새 화면이 와서 이 판단은 그만뒀어요", traceId)));
        }

        return work.map(body -> {
                    // 4) (가) 늦은 답 버리기: 답이 왔을 때 이 화면이 아직 최신인지
                    if (body.ok() && !"none".equals(policy) && !sessions.isLatest(sid, snap)) {
                        body = ApiResponse.fail("STALE_SNAPSHOT", "화면이 바뀌어 옛 안내는 버렸어요", traceId);
                    }
                    HttpStatus status = body.ok() ? HttpStatus.OK : HttpStatus.CONFLICT;
                    return ResponseEntity.status(status).body(body);
                })
                .onErrorResume(AiClient.AiTimeoutException.class, e -> Mono.just(
                        ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
                                .body(ApiResponse.fail("AI_TIMEOUT", "AI 응답이 늦어요. 잠시 뒤 다시", traceId))));
    }
}
