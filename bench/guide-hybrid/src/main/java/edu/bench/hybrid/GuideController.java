package edu.bench.hybrid;

import edu.bench.common.ApiResponse;
import edu.bench.common.GuideNextRequest;
import edu.bench.common.GuideStep;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * MVC 컨트롤러인데 반환형만 Mono. 서비스(GuideService)는 WebFlux 판과 같은 코드를 그대로 씀
 * → 「늦은 답 버리기 · 새 요청이 오면 취소」가 MVC(톰캣) 위에서도 되는지 확인.
 * 톰캣 스레드는 이 메서드가 Mono 를 돌려주는 순간 풀려나고, AI 답이 오면 다른 스레드가 응답을 씀.
 */
@RestController
public class GuideController {

    private final GuideService service;

    public GuideController(GuideService service) { this.service = service; }

    @PostMapping("/v1/guide/next")
    public Mono<ResponseEntity<ApiResponse<GuideStep>>> next(
            @Valid @RequestBody GuideNextRequest req,
            @RequestHeader(value = "X-Stale-Policy", defaultValue = "none") String policy) {
        return service.next(req, policy);
    }
}
