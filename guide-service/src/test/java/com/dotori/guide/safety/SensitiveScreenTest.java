package com.dotori.guide.safety;

import static org.assertj.core.api.Assertions.assertThat;

import com.dotori.guide.api.GuideDtos.Element;
import com.dotori.guide.safety.SensitiveScreen.Kind;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** C4 wait_screens 단서 조합. 화면 글자는 계약 예시와 12/3 코레일 결제 화면 기록에서 가져옴. */
class SensitiveScreenTest {

    private static final String KORAIL = "com.korail.talk";

    // ---------- 민감 화면 ----------

    @Test
    void korailRealPaymentScreenWithoutPayMethodWords() {
        assertKind(Kind.PAYMENT, text("결제할 티켓"), button("할인 · 쿠폰"), button("결제에 동의합니다"),
                button("28,600원 결제"));
    }

    @Test
    void amountTextInsideButtonCountsAsButton() {
        assertKind(Kind.PAYMENT, button("결제에 동의합니다"), child("28,600원 결제", 7));
    }

    @Test
    void choosingCardWithoutInputField() {
        assertKind(Kind.PAYMENT, text("결제 수단"), button("신용카드"), button("카카오페이"));
        assertKind(Kind.PAYMENT, text("결제수단"), button("카드"), button("간편결제"));
    }

    @Test
    void choicesWrittenAsTextInsideTwoButtons() {
        assertKind(Kind.PAYMENT, text("결제수단"), button(null), child("카드", 1), button(null), child("간편결제", 3));
    }

    @Test
    void cardNumberFieldNamedByTextBefore() {
        assertKind(Kind.PAYMENT, text("카드 번호"), field(null));
    }

    @Test
    void transferNeedsTwoWords() {
        assertKind(Kind.TRANSFER, text("받는 분"), text("보낼 금액"));
        assertNone(text("받는 분"), button("다음"));
    }

    @Test
    void authLoginSignupWithTheirFields() {
        assertKind(Kind.AUTH, text("휴대폰 인증"), field("휴대폰 번호"));
        assertKind(Kind.LOGIN, field("아이디"), button("로그인"));
        assertKind(Kind.SIGNUP, text("회원가입"), field("이름"));
    }

    @Test
    void passwordFieldAlone() {
        assertKind(Kind.LOGIN, element(null, null, false, true, true, null));
    }

    // ---------- 일반 화면은 막지 않음 ----------

    @Test
    void homeWithSearchFieldAndSignupButton() {
        assertNone(field("검색어를 입력해 주세요"), button("회원가입"), button("로그인"));
    }

    @Test
    void payButtonAloneIsNotPaymentScreen() {
        assertNone(text("장바구니"), button("28,600원 결제하기"));
        assertNone(button("결제수단 관리"), button("카드 등록"), button("페이 충전"));
        assertNone(text("결제수단은 다음 화면에서 골라요"), button("다음"));
    }

    @Test
    void oneButtonWithItsOwnTextCountsOnce() {
        assertNone(text("결제수단"), button("간편결제"), child("간편결제", 1), button("다음"));
        assertNone(text("결제수단"), button(null), child("신한카드", 1), child("카드 혜택 보기", 1));
    }

    @Test
    void managingPayMethodsIsNotChoosing() {
        assertNone(text("결제수단"), button("간편결제"), button("카드 등록"));
        assertNone(text("결제수단"), button("간편결제"), button(null), child("새 카드", 2), child("추가하기", 2));
        assertKind(Kind.PAYMENT, text("결제수단"), button("간편결제"), button("신용카드"), button("카드 등록"));
    }

    @Test
    void personalFieldWithoutAuthWords() {
        assertNone(text("배달 주소"), field("이름"), field("전화번호"));
    }

    @Test
    void kakaoTalkChatIsNotPayment() {
        assertThat(SensitiveScreen.detect("com.kakao.talk", KORAIL, List.of(text("친구"), button("채팅")))).isEmpty();
        assertThat(SensitiveScreen.detect("com.kakao.talk", KORAIL, List.of(text("카카오페이")))).contains(Kind.PAYMENT);
    }

    @Test
    void payAppIsSensitiveOnlyWhenPassingThrough() {
        List<Element> confirm = List.of(text("10,000원"), button("10,000원 확인"));
        assertThat(SensitiveScreen.detect("com.kakaopay.app", KORAIL, confirm)).contains(Kind.TRANSFER);
        assertThat(SensitiveScreen.detect("com.kakaopay.app", "com.kakaopay.app", confirm)).isEmpty();
    }

    private static void assertKind(Kind kind, Element... elements) {
        assertThat(SensitiveScreen.detect(KORAIL, KORAIL, screen(elements))).contains(kind);
    }

    private static void assertNone(Element... elements) {
        assertThat(SensitiveScreen.detect(KORAIL, KORAIL, screen(elements))).isEmpty();
    }

    /** 실제 요청처럼 칸마다 다른 번호를 붙인다. */
    private static List<Element> screen(Element... elements) {
        return IntStream.range(0, elements.length).mapToObj(i -> {
            Element e = elements[i];
            return new Element(i, e.rid(), e.cls(), e.text(), e.desc(), e.role(), e.clickable(), e.selected(),
                    e.editable(), e.password(), e.filled(), e.bounds(), e.src(), e.enabled(), e.checked(),
                    e.scrollable(), e.parentIdx());
        }).toList();
    }

    private static Element text(String t) {
        return element(t, null, false, false, false, null);
    }

    private static Element button(String t) {
        return element(t, null, true, false, false, null);
    }

    private static Element child(String t, int parent) {
        return element(t, null, false, false, false, parent);
    }

    private static Element field(String desc) {
        return element(null, desc, true, true, false, null);
    }

    private static Element element(String text, String desc, boolean clickable, boolean editable, boolean password,
                                   Integer parent) {
        return new Element(0, null, null, text, desc, "TEXT", clickable, false, editable, password, null, null,
                "A11Y", true, null, null, parent);
    }
}
