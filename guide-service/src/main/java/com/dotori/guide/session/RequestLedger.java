package com.dotori.guide.session;

import com.dotori.guide.api.GuideDtos.IntentResponse;

/**
 * 같은 요청의 이전 응답을 세션 동안 기억하는 경계(C1 「다시 보내기 · 중복」: 이미 답한 requestId면 그 답을 그대로).
 * 응답에는 목표(말한 값)가 들어 있어 DB에 넣지 않고 메모리에만 둔다.
 */
public interface RequestLedger {

    /** 그 세션의 기록. 없으면 새로 만든다. 상태를 바꾸는 처리는 이 객체로 잠그고 한다(같은 요청이 동시에 와도 한 번만 반영). */
    Turns of(String sessionId);

    /** 안내가 끝나면 버린다. */
    void clear(String sessionId);

    interface Turns {

        /**
         * 이미 끝난 요청이면 그 응답. 같은 requestId + utteranceId면 저장한 그대로,
         * WAIT를 받았던 요청의 재전송이나 WAIT 재조회(waiting)면 그 발언의 마지막 응답을 이번 requestId로.
         */
        IntentResponse replay(String requestId, String utteranceId, boolean waiting);

        /** 그 발언의 마지막 응답(WAIT 제외). 없으면 null */
        IntentResponse lastOf(String utteranceId);

        void record(IntentResponse response);

        /** 되묻기 횟수에 처음 세는 발언이면 true(C4 clarify_limit.counts: 재전송은 안 셈). */
        boolean firstCount(String utteranceId);
    }
}
