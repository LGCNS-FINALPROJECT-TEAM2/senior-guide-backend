package edu.bench.common;

import java.util.List;

/** 서버 → AI 서비스  POST /ai/v1/pick  (API 초안 1-2절 AI-2). AI는 기억이 없어서 필요한 걸 다 넣어 보냄. */
public final class AiPick {
    private AiPick() {}

    public record Request(String sessionId, String snapshotId, String goal, List<Candidate> candidates) {}

    /** 후보 칸 = 번호 + 글자(가린 뒤). 좌표는 보내지 않음(좌표는 폰에만) */
    public record Candidate(int idx, String text) {}

    /** AI 답: 행동 + 후보 번호 pick + 말 + 확신도 (JSON 만) */
    public record Response(String action, int pick, String say, double confidence) {}
}
