package com.dotori.guide.flow;

import com.dotori.guide.ai.InFlightJobs;
import com.dotori.guide.session.GuideSession;
import com.dotori.guide.session.RequestLedger;
import com.dotori.guide.session.SessionStore;
import java.time.Clock;
import org.springframework.stereotype.Component;

/**
 * 외부 AI 전송 동의가 꺼져 있으면 AI를 부르지 않고 안내를 멈춘다(팀장 12/21 결정 · PLT-17).
 * 응답은 C1 STOP + reason NO_AI_CONSENT, 세션은 끝냄. 동의를 읽지 못한 것은 여기 오지 않고 503 SERVER_BUSY(C1 0.17.1, ConsentReader).
 */
@Component
class NoConsentStop {

    static final String REASON = "NO_AI_CONSENT";
    static final String SAY = "AI 사용 동의가 꺼져 있어서 안내를 멈출게요. 설정에서 다시 켜실 수 있어요";
    /**
     * guide_session.end_type에 남기는 서버 기록 전용 값(12/22 결정). 앱이 보내는 C1 endType 목록 · 입력 검사에는 없음.
     * end_type 칸에 CHECK 제약이 없어(V1 · V2) 마이그레이션은 필요 없음.
     */
    static final String END_TYPE = "NO_AI_CONSENT";

    private final SessionStore store;
    private final InFlightJobs jobs;
    private final PickHistory history;
    private final Clock clock;
    private final RequestLedger ledger;
    private final ConfirmGate confirms;

    NoConsentStop(SessionStore store, InFlightJobs jobs, PickHistory history, Clock clock,
                  RequestLedger ledger, ConfirmGate confirms) {
        this.store = store;
        this.jobs = jobs;
        this.history = history;
        this.clock = clock;
        this.ledger = ledger;
        this.confirms = confirms;
    }

    void end(GuideSession s) {
        end(s, END_TYPE);
    }

    /** 서버가 세션을 끝냄: 진행 중 AI 작업 취소 · 짚은 기록 지우기 · end_type 남기기(되묻기 한도 STOP도 같이 씀). */
    void end(GuideSession s, String endType) {
        jobs.cancelSession(s.getId());
        history.clear(s.getId());
        ledger.clear(s.getId());
        confirms.clear(s.getId());
        s.end(endType, clock.instant());
        store.save(s);
    }
}
