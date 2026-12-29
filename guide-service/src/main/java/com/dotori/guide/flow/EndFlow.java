package com.dotori.guide.flow;

import com.dotori.guide.ai.InFlightJobs;
import com.dotori.guide.api.GuideDtos.EndRequest;
import com.dotori.guide.api.GuideDtos.EndResponse;
import com.dotori.guide.session.GuideSession;
import com.dotori.guide.session.RequestLedger;
import com.dotori.guide.session.SessionStore;
import java.time.Clock;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * POST /v1/guide/end: 세션을 닫고 진행 중인 AI 작업을 취소한다.
 * 여러 번 불러도 같은 결과(이미 끝났거나 없는 세션도 200 + alreadyEnded).
 */
@Service
public class EndFlow {

    private final SessionStore store;
    private final InFlightJobs jobs;
    private final Clock clock;
    private final PickHistory history;
    private final RequestLedger ledger;
    private final ConfirmGate confirms;

    EndFlow(SessionStore store, InFlightJobs jobs, Clock clock, PickHistory history, RequestLedger ledger,
            ConfirmGate confirms) {
        this.store = store;
        this.jobs = jobs;
        this.clock = clock;
        this.history = history;
        this.ledger = ledger;
        this.confirms = confirms;
    }

    public EndResponse handle(String accountId, EndRequest req) {
        Optional<GuideSession> found = store.find(req.sessionId(), accountId);
        if (found.isEmpty() || found.get().isEnded()) {
            return new EndResponse(req.sessionId(), "DONE", null, true);
        }
        GuideSession s = found.get();
        jobs.cancelSession(s.getId());
        history.clear(s.getId());
        ledger.clear(s.getId());
        confirms.clear(s.getId());
        s.end(req.endType(), clock.instant());
        store.save(s);
        String say = "COMPLETED".equals(req.endType()) ? "수고하셨어요" : "안내를 마칠게요";
        return new EndResponse(s.getId(), "DONE", say, false);
    }
}
