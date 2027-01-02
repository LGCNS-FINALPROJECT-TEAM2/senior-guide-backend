package com.dotori.guide.session;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 안내 한 건. 표 guide.guide_session (V1). 화면 글자 · 좌표 · 말 원문은 두지 않는다. */
@Entity
@Table(name = "guide_session")
public class GuideSession {

    public enum Phase { IDLE, CLARIFYING, CONFIRMING, GUIDING }

    @Id
    private String id;

    @Column(name = "account_id", nullable = false)
    private String accountId;

    @Column(nullable = false)
    private String phase;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> goal;

    private String asked;

    /** 안내 중 바꾸기를 확인받는 동안만: 바꾸기 전 목표(V2). 「네」면 버리고 「아니요」면 되돌림 */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "resume_goal")
    private Map<String, Object> resumeGoal;

    @Column(name = "clarify_count", nullable = false)
    private int clarifyCount;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "end_type")
    private String endType;

    protected GuideSession() {
    }

    public GuideSession(String id, String accountId, Instant now) {
        this.id = id;
        this.accountId = accountId;
        this.phase = Phase.IDLE.name();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getId() { return id; }
    public String getAccountId() { return accountId; }
    public Phase getPhase() { return Phase.valueOf(phase); }
    public Map<String, Object> getGoal() { return goal; }
    public String getAsked() { return asked; }
    public int getClarifyCount() { return clarifyCount; }
    public Instant getEndedAt() { return endedAt; }
    public String getEndType() { return endType; }
    public boolean isEnded() { return endedAt != null; }

    public void setPhase(Phase phase) { this.phase = phase.name(); }
    public void setGoal(Map<String, Object> goal) { this.goal = goal; }
    public Map<String, Object> getResumeGoal() { return resumeGoal; }
    public void setResumeGoal(Map<String, Object> resumeGoal) { this.resumeGoal = resumeGoal; }
    public void setAsked(String asked) { this.asked = asked; }
    public void setClarifyCount(int clarifyCount) { this.clarifyCount = clarifyCount; }
    public void touch(Instant now) { this.updatedAt = now; }

    /** 끝나면 목표(말한 도착역 · 날짜 등)를 바로 비우고 시각과 끝난 이유만 남긴다(WBS 5.9.1.5). */
    public void end(String endType, Instant now) {
        this.goal = null;
        this.resumeGoal = null;
        this.endType = endType;
        this.endedAt = now;
        this.updatedAt = now;
    }
}
