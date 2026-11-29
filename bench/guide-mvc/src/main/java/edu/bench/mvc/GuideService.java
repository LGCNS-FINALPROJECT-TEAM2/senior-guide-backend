package edu.bench.mvc;

import edu.bench.common.AiPick;
import edu.bench.common.ApiResponse;
import edu.bench.common.GuideMapper;
import edu.bench.common.GuideNextRequest;
import edu.bench.common.GuideStep;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * 서비스 = 실제 일 순서. 진짜 서버라면 여기서 Redis 세션 읽기 → 규칙 → AI → 검사(하네스) → 저장.
 * 실험에선 「AI 부르기 → 번호를 칸 글자로 바꾸기」만 남김.
 */
@Service
public class GuideService {

    private final AiClient ai;

    public GuideService(AiClient ai) { this.ai = ai; }

    public ApiResponse<GuideStep> next(GuideNextRequest req) {
        long t0 = System.currentTimeMillis();
        String traceId = UUID.randomUUID().toString().substring(0, 12);
        AiPick.Response answer = ai.pick(GuideMapper.toAi(req));          // ← 여기서 2.6초 「막혀서」 기다림
        GuideStep step = GuideMapper.toStep(req, answer, System.currentTimeMillis() - t0);
        return ApiResponse.ok(step, traceId);
    }
}
