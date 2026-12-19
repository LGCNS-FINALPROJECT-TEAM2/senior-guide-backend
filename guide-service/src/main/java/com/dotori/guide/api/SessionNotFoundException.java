package com.dotori.guide.api;

/** 세션이 정말 없음(end 뒤 · 다른 계정 · 처음 보는 번호) → 404 SESSION_NOT_FOUND. */
public class SessionNotFoundException extends RuntimeException {
    public SessionNotFoundException() {
        super("session not found");
    }
}
