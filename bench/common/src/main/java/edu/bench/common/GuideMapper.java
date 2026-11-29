package edu.bench.common;

import java.util.List;
import java.util.UUID;

/**
 * MVC · WebFlux 둘 다 쓰는 「모양 바꾸기」 도우미. 판단 로직은 없음(그건 AI 몫).
 *  - toAi   : 폰 요청 → AI 요청 (후보 번호 + 글자만 추림)
 *  - toStep : AI 답의 pick(번호) → 화면 칸의 진짜 글자로 바꿔 폰 응답 만들기(2절 ⓐ)
 */
public final class GuideMapper {
    private GuideMapper() {}

    public static AiPick.Request toAi(GuideNextRequest req) {
        List<AiPick.Candidate> cands = req.screen().elements().stream()
                .map(e -> new AiPick.Candidate(e.idx(), e.text() == null ? "" : e.text()))
                .toList();
        return new AiPick.Request(req.sessionId(), req.snapshotId(), "배민에서 짜장면 주문", cands);
    }

    public static GuideStep toStep(GuideNextRequest req, AiPick.Response ai, long elapsedMs) {
        // AI가 고른 번호가 진짜 있는 칸인지 확인 → 없는 번호면 첫 칸(실제 서버라면 GIVE_UP/재판단)
        GuideNextRequest.Element el = req.screen().elements().stream()
                .filter(e -> e.idx() == ai.pick()).findFirst()
                .orElse(req.screen().elements().get(0));
        return new GuideStep(
                "st_" + UUID.randomUUID().toString().substring(0, 8),
                req.snapshotId(), ai.action(),
                new GuideStep.Target(el.idx(), el.text()),
                ai.say(), "AI_TEXT", elapsedMs);
    }
}
