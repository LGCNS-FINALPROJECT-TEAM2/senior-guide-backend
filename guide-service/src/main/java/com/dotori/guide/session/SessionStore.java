package com.dotori.guide.session;

import java.util.Optional;

/** 안내 세션의 조회와 저장을 담당하는 경계. 원본은 DB(guide.guide_session). */
public interface SessionStore {

    /** 새 세션을 만들어 저장한다. */
    GuideSession create(String accountId);

    /** 그 계정의 세션만 찾는다. 다른 계정 세션은 없는 것으로 본다. */
    Optional<GuideSession> find(String sessionId, String accountId);

    GuideSession save(GuideSession session);
}
