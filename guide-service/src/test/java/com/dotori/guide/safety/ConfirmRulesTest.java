package com.dotori.guide.safety;

import static org.assertj.core.api.Assertions.assertThat;

import com.dotori.guide.api.GuideDtos.Element;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 먼저 물을 버튼 · 금액 · 화면 지문(화면 313). 버튼 글자는 저장된 코레일 · 배민 화면에서 가져옴. */
class ConfirmRulesTest {

    @ParameterizedTest
    @CsvSource({"예매,BOOK", "바로 예매,BOOK", "주문하기,ORDER", "알뜰배달 주문하기,ORDER", "한집배달 주문하기,ORDER",
            "'28,600원 주문하기',ORDER"})
    void asksBeforeTheseButtons(String text, String kind) {
        assertThat(ConfirmRules.kindOf(el(1, text, true))).map(Enum::name).hasValue(kind);
    }

    /** 광고 · 안내 글자 · 결제나 삭제 버튼에는 카드를 띄우지 않음(돈 버튼은 지금처럼 직접 누르기). */
    @ParameterizedTest
    @ValueSource(strings = {"할인 받고 주문하기", "지금 예매하러 가기", "승차권 예매", "예매내역", "결제", "결제하기", "송금",
            "삭제", "주문내역", "출발"})
    void doesNotAskForOthers(String text) {
        assertThat(ConfirmRules.kindOf(el(1, text, true))).isEmpty();
    }

    @Test
    void amountComesFromButtonThenTotal() {
        Element button = el(3, "알뜰배달 주문하기", true);
        List<Element> cart = List.of(el(1, "메뉴 금액7,200원", false), el(2, "결제예정금액10,400원", false), button);
        assertThat(ConfirmRules.amountOf(button, cart)).isEqualTo("10,400원");
        assertThat(ConfirmRules.amountOf(el(3, "28,600원 주문하기", true), cart)).isEqualTo("28,600원");
        // 결제예정금액이 없으면 메뉴 금액을 대신 읽지 않음
        assertThat(ConfirmRules.amountOf(button, List.of(cart.get(0), button))).isNull();
    }

    @Test
    void fingerprintIgnoresWhatChangesByItself() {
        String before = ConfirmRules.fingerprint(List.of(el(1, "48석 중 잔여 38석", false),
                el(2, "알뜰배달 30~45분 배달팁 0원", false), el(3, "광고 글자", false), el(4, "12월 5일", false)));
        String after = ConfirmRules.fingerprint(List.of(el(7, "12월 5일", false), el(8, "48석 중 잔여 37석", false),
                el(9, "알뜰배달 35~50분 배달팁 0원", false), el(10, "다른 광고", false)));
        assertThat(after).isEqualTo(before);
    }

    @Test
    void fingerprintSeesDateAndSelection() {
        String base = ConfirmRules.fingerprint(List.of(el(1, "12월 5일", false), seat("창측", true)));
        assertThat(ConfirmRules.fingerprint(List.of(el(1, "12월 6일", false), seat("창측", true)))).isNotEqualTo(base);
        assertThat(ConfirmRules.fingerprint(List.of(el(1, "12월 5일", false), seat("창측", false)))).isNotEqualTo(base);
    }

    private static Element el(int idx, String text, boolean clickable) {
        return new Element(idx, null, null, text, null, clickable ? "BUTTON" : "TEXT", clickable, false, false, false,
                null, null, "A11Y", null, null, null, null, null);
    }

    private static Element seat(String text, boolean checked) {
        return new Element(9, null, null, text, null, "BUTTON", true, false, false, false, null, null, "A11Y", null,
                checked, null, null, null);
    }
}
