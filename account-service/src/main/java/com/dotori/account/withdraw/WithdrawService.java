package com.dotori.account.withdraw;

import com.dotori.account.consent.ConsentService;
import com.dotori.account.phone.PhoneAccountService;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 탈퇴(C1 DELETE /v1/account, WBS 5.9.1.4). 한 트랜잭션이라 중간에 실패하면 아무것도 안 지워지고 앱이 다시 부르면 된다.
 *
 * <p>바로: 로그인 수단 · 새로 받기 표 · 남은 인증번호와 번호 확인 표를 지우고 동의를 모두 끈다. 출입증은 최대 15분 남지만
 * 안내 서비스가 AI를 부르기 전마다 동의를 읽으므로 안내가 멈춘다.
 * 나중: 계정 줄 · 동의 이력 · 안내 기록. 계정 줄의 DELETED와 deleted_at이 「지울 일」 표시다(WBS 5.9.1.5가 읽음).
 *
 * <p>잠그는 순서는 로그인과 같게 번호별 한도 줄 → 계정 줄. 거꾸로면 같은 번호의 로그인과 탈퇴가 서로를 기다리다 멈춘다.
 */
@Service
public class WithdrawService {

    private final JdbcClient db;
    private final PhoneAccountService phones;
    private final ConsentService consents;
    private final Clock clock;

    WithdrawService(JdbcClient db, PhoneAccountService phones, ConsentService consents, Clock clock) {
        this.db = db;
        this.phones = phones;
        this.consents = consents;
        this.clock = clock;
    }

    /** 이미 탈퇴했거나 모르는 계정이면 조용히 끝난다(C1 「여러 번 불러도 204」). */
    @Transactional
    public void withdraw(String accountId) {
        List<String> phoneKeys = phones.lockPhonesOf(accountId);
        boolean active = db.sql("SELECT id FROM account WHERE id = :a AND status = 'ACTIVE' FOR UPDATE")
                .param("a", accountId).query(String.class).optional().isPresent();
        if (!active) {
            return;
        }
        consents.withdrawAll(accountId);
        phones.forgetVerifications(phoneKeys);
        db.sql("DELETE FROM login_method WHERE account_id = :a").param("a", accountId).update();
        db.sql("DELETE FROM refresh_token WHERE account_id = :a").param("a", accountId).update();
        db.sql("UPDATE account SET status = 'DELETED', deleted_at = :now WHERE id = :a")
                .param("now", clock.instant().atOffset(ZoneOffset.UTC)).param("a", accountId).update();
    }
}
