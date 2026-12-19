package com.dotori.guide.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import java.util.function.Function;

/**
 * 진행 중인 AI 판단 작업 표. 작업 하나 = 같은 발언 해석(intent) 또는 같은 화면 판단(pick).
 * 폰 응답은 8초까지만 기다리고(WAIT), 서버의 AI 호출은 15초 마감까지 계속한다(C1 · C2 「시간」).
 */
public interface InFlightJobs {

    /** 결과 하나: 끝남(result) · 실패(error) · 아직(둘 다 null). */
    record Outcome(JsonNode result, AiCallException error) {
        public boolean pending() { return result == null && error == null; }
    }

    /**
     * 작업을 시작한다. 같은 key가 이미 있으면 새로 부르지 않고 그 작업을 쓴다.
     * work는 (attempt, 남은 ms)를 받아 AI를 한 번 부른다. 다시 하기는 여기서 최대 1번.
     */
    String start(String key, String sessionId, Function<AiHeaders, JsonNode> work, String traceId);

    boolean exists(String key);

    /** 8초(또는 마감까지 남은 시간) 동안만 기다린다. 마감을 넘으면 작업을 닫고 실패를 돌려준다. */
    Outcome await(String key);

    /** 안내가 끝나면 그 세션의 작업을 모두 취소하고 늦은 결과는 버린다. */
    void cancelSession(String sessionId);

    Optional<Long> elapsedMs(String key);
}
