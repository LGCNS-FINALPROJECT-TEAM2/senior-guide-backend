package com.dotori.guide.session;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

interface GuideSessionRepository extends JpaRepository<GuideSession, String> {

    /** 살아 있고 만료 전인 세션의 마지막 요청 시각만 바꾼다. 다른 칸은 건드리지 않아 같은 세션의 다른 요청이 저장한 값을 덮지 않는다. */
    @Modifying
    @Transactional
    @Query("UPDATE GuideSession s SET s.updatedAt = :now WHERE s.id = :id AND s.accountId = :accountId"
            + " AND s.endedAt IS NULL AND s.updatedAt > :idleSince")
    int seen(String id, String accountId, Instant now, Instant idleSince);
}
