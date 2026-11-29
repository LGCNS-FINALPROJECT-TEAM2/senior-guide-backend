package edu.bench.fakeai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 가짜 AI 서버(포트 9100). 진짜 Claude 대신 「기다렸다가 번호 하나 돌려주기」만 함. 돈이 안 듦. */
@SpringBootApplication
public class FakeAiApplication {
    public static void main(String[] args) { SpringApplication.run(FakeAiApplication.class, args); }
}
