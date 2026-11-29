package edu.bench.mvc;

import edu.bench.common.ApiResponse;
import edu.bench.common.GuideNextRequest;
import edu.bench.common.GuideStep;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 입구(컨트롤러). 하는 일은 딱 세 가지:
 *  1) @PostMapping  : POST /v1/guide/next 요청을 이 메서드로 연결
 *  2) @RequestBody  : 몸통 JSON → GuideNextRequest 객체로 바꿈(Jackson)
 *  3) @Valid        : DTO 의 @NotBlank 등을 검사, 틀리면 이 메서드에 들어오기 전에 400 (ApiErrorHandler)
 * 판단은 서비스에 넘김. 컨트롤러에 로직을 두지 않는 게 Spring 관례.
 *
 * ⚠ MVC 에서는 이 메서드가 「톰캣 스레드 하나」 위에서 끝까지 돎.
 *    서비스가 AI를 2.6초 기다리면 그 스레드도 2.6초 동안 아무것도 못 함(= 막힘, blocking).
 */
@RestController
public class GuideController {

    private final GuideService service;   // 생성자 주입: Spring 이 GuideService 를 만들어 넣어 줌

    public GuideController(GuideService service) { this.service = service; }

    @PostMapping("/v1/guide/next")
    public ApiResponse<GuideStep> next(@Valid @RequestBody GuideNextRequest req) {
        return service.next(req);
    }
}
