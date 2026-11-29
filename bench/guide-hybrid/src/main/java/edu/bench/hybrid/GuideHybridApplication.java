package edu.bench.hybrid;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * (d) 섞은 판(포트 8083): 서버는 그대로 MVC(톰캣, 스레드 200),
 * AI 호출만 WebClient 로 하고 컨트롤러가 Mono 를 그대로 돌려줌.
 * Spring MVC 는 Mono 를 받으면 「비동기 요청」으로 바꿔 톰캣 스레드를 바로 돌려줌(Servlet async).
 * → 「MVC 코드 대부분을 유지하면서 AI 대기만 논블로킹」이 되는지 보려는 것.
 */
@SpringBootApplication
public class GuideHybridApplication {
    public static void main(String[] args) { SpringApplication.run(GuideHybridApplication.class, args); }
}
