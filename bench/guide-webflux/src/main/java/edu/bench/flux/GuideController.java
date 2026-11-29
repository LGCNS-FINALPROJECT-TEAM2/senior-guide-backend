package edu.bench.flux;

import edu.bench.common.ApiResponse;
import edu.bench.common.GuideNextRequest;
import edu.bench.common.GuideStep;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 입구는 MVC 판과 거의 같음(@RestController · @PostMapping · @Valid @RequestBody).
 * 다른 점 하나: 돌려주는 게 「답」이 아니라 「답이 나중에 올 약속」 Mono<...>.
 *   → 이 메서드는 1밀리초 안에 끝나고 스레드를 바로 돌려줌. 실제 응답은 AI 답이 왔을 때 Netty가 보냄.
 *
 * X-Stale-Policy 헤더(실험용): none | snapshot | cancel — 늦은 답을 어떻게 다룰지 (GuideService 참고)
 */
@RestController
public class GuideController {

    private final GuideService service;

    public GuideController(GuideService service) { this.service = service; }

    /** 보통 HTTP: 요청 하나 → 응답 하나(AI 답이 올 때까지 연결을 열어 둠) */
    @PostMapping("/v1/guide/next")
    public Mono<ResponseEntity<ApiResponse<GuideStep>>> next(
            @Valid @RequestBody GuideNextRequest req,
            @RequestHeader(value = "X-Stale-Policy", defaultValue = "none") String policy) {
        return service.next(req, policy);
    }

    /**
     * SSE(Server-Sent Events) 판: 같은 요청인데 응답을 두 번에 나눠 밀어 줌.
     *  1) 받자마자 event:thinking → 폰이 바로 「생각 중」 띠를 띄움
     *  2) AI 답이 오면 event:result
     * 폰이 연결을 끊으면(화면이 바뀜) Flux가 취소되고 → AI 호출도 같이 취소됨.
     */
    @PostMapping(value = "/v1/guide/next/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Object>> stream(
            @Valid @RequestBody GuideNextRequest req,
            @RequestHeader(value = "X-Stale-Policy", defaultValue = "none") String policy) {
        ServerSentEvent<Object> thinking = ServerSentEvent.builder((Object) Map.of(
                "state", "THINKING", "snapshotId", req.snapshotId())).event("thinking").build();
        return Flux.concat(
                Mono.just(thinking),
                service.next(req, policy).map(r ->
                        ServerSentEvent.builder((Object) r.getBody()).event("result").build()));
    }
}
