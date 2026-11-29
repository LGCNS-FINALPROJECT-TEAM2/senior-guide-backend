package edu.bench.flux;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * (c) WebFlux 판 길잡이 서버(포트 8082). 톰캣 대신 Netty를 쓰고, 스레드는 CPU 수만큼(이벤트 루프)만 씀.
 * 요청이 AI를 기다리는 동안 스레드를 붙잡지 않고 「AI 답이 오면 이어서 해 줘」라고 걸어 두기만 함.
 */
@SpringBootApplication
public class GuideFluxApplication {
    public static void main(String[] args) { SpringApplication.run(GuideFluxApplication.class, args); }
}
