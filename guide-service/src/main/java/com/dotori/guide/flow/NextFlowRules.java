package com.dotori.guide.flow;

/** NextFlow 돈 버튼 글자 판정(띄어쓰기 뺀 글자에 MONEY_BUTTON이 있으면 해당). 시험에서도 씀. */
public final class NextFlowRules {

    private NextFlowRules() {
    }

    public static boolean money(String text) {
        return text != null && NextFlow.MONEY_BUTTON.matcher(text.replaceAll("\\s", "")).find();
    }
}
