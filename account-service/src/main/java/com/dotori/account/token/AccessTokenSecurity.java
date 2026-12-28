package com.dotori.account.token;

import com.dotori.account.api.ApiException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * 계정 서비스의 출입증 확인. 안내 서비스와 같은 규칙(RS256만, 만료 확인)이고, 공개키는 서명 비밀키에서 뽑아 설정이 늘지 않는다.
 * 가입 · 로그인(/v1/auth/**)과 상태 확인만 출입증 없이 열고 나머지는 모두 확인한다.
 */
@Configuration
class AccessTokenSecurity {

    /** 따로 둔 이유: 한 묶음이면 만료된 출입증을 달고 로그인하러 온 앱까지 401로 막힌다. */
    @Bean
    @Order(1)
    SecurityFilterChain openPaths(HttpSecurity http) throws Exception {
        http.securityMatcher("/v1/auth/**", "/actuator/health", "/actuator/health/**")
                .csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain tokenPaths(HttpSecurity http, AuthenticationEntryPoint entryPoint) throws Exception {
        http.csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(j -> { }).authenticationEntryPoint(entryPoint))
                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint));
        return http.build();
    }

    @Bean
    JwtDecoder jwtDecoder(TokenProperties props) throws Exception {
        if (!(JwtTokenIssuer.readPrivateKey(props.privateKey()) instanceof RSAPrivateCrtKey key)) {
            throw new IllegalStateException("ACCOUNT_JWT_PRIVATE_KEY has no public exponent");
        }
        RSAPublicKey publicKey = (RSAPublicKey) KeyFactory.getInstance("RSA")
                .generatePublic(new RSAPublicKeySpec(key.getModulus(), key.getPublicExponent()));
        return NimbusJwtDecoder.withPublicKey(publicKey).signatureAlgorithm(SignatureAlgorithm.RS256).build();
    }

    /** 출입증 없음 · 만료 · 서명 틀림 → 401 AUTH_EXPIRED. 모양은 ApiErrorHandler가 다른 오류와 똑같이 만든다. */
    @Bean
    AuthenticationEntryPoint authExpired(@Qualifier("handlerExceptionResolver") HandlerExceptionResolver errors) {
        return (request, response, ex) -> errors.resolveException(request, response, null,
                new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_EXPIRED", "token missing or invalid", null));
    }
}
