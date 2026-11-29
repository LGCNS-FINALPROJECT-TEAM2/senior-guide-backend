package edu.bench.mvc;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * (a) Spring MVC 판 길잡이 서버(포트 8081).
 * (b) 가상 스레드 판은 「코드는 똑같고」 설정 한 줄만 다름:
 *     --spring.profiles.active=vt  →  spring.threads.virtual.enabled=true (application-vt.yml)
 */
@SpringBootApplication
public class GuideMvcApplication {
    public static void main(String[] args) { SpringApplication.run(GuideMvcApplication.class, args); }
}
