package com.dotori.ops;

import java.util.Map;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 출입증 확인. 계정 서비스가 비밀키로 찍고 안내는 공개키로 확인만 한다(ADR-11).
 * 12/18은 계정 서비스가 없어 개발용 열쇠로 찍은 고정 토큰을 쓴다(결정 12/16). 검사를 끄는 설정은 두지 않는다.
 */
@Configuration
class SecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, AuthenticationEntryPoint entryPoint) throws Exception {
        http.csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/v1/maps", "/v1/maps/*").authenticated()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(o -> o.jwt(j -> { }).authenticationEntryPoint(entryPoint))
                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint));
        return http.build();
    }

    @Bean
    JwtDecoder jwtDecoder(@Value("${OPS_JWT_PUBLIC_KEY:}") String base64Key) throws Exception {
        if (base64Key == null || base64Key.isBlank()) {
            throw new IllegalStateException(
                    "OPS_JWT_PUBLIC_KEY is empty. Run ./gradlew :guide-service:devToken and put the public key in .env.spring");
        }
        byte[] der = Base64.getDecoder().decode(base64Key.strip());
        RSAPublicKey key = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        return NimbusJwtDecoder.withPublicKey(key).signatureAlgorithm(SignatureAlgorithm.RS256).build();
    }

    /** 출입증 없음 · 만료 · 서명 틀림 → 401 AUTH_EXPIRED(C1). 앱은 refresh 뒤 같은 requestId로 다시. */
    @Bean
    AuthenticationEntryPoint authExpiredEntryPoint(ObjectMapper mapper) {
        return (request, response, ex) -> {
            response.setStatus(401);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            mapper.writeValue(response.getOutputStream(),
                    Map.of("error", Map.of("code", "AUTH_EXPIRED", "message", "token missing or invalid"),
                            "traceId", response.getHeader("X-Trace-Id")));
        };
    }
}
