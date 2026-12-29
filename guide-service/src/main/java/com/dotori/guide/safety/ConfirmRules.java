package com.dotori.guide.safety;

import com.dotori.guide.api.GuideDtos.Element;
import com.dotori.guide.api.GuideDtos.NextRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 짚기 전에 먼저 물을 버튼과 「화면이 그대로인지」를 정하는 규칙(C4 tap_policy.confirm_then_guide · 화면 313).
 * 물을 버튼은 저장된 코레일 · 배민 화면에서 본 글자만 적는다. 배민 홈 광고 「할인 받고 주문하기」에 카드가 뜨지 않게.
 * 여기 없는 돈 버튼(결제 · 송금 · 삭제)은 지금처럼 강조하지 않고 직접 누르게 한다.
 */
public final class ConfirmRules {

    /** C1 confirm.kind 가운데 지금 묻는 것. */
    public enum Kind { BOOK, ORDER }

    private static final String WON = "\\d[\\d,]*원";
    private static final Pattern BOOK = Pattern.compile("(바로)?예매(하기)?");
    private static final Pattern ORDER = Pattern.compile(
            "(" + WON + ")?((알뜰|한집|가게)?배달|픽업|포장)?주문하기(" + WON + ")?");
    private static final Pattern AMOUNT = Pattern.compile(WON);
    private static final Pattern TOTAL = Pattern.compile("(?:결제예정금액|총결제금액)(" + WON + ")");
    /** 어르신이 아무것도 안 해도 바뀌는 글자: 남은 좌석 수 · 배달 예상 시간. */
    private static final Pattern VOLATILE = Pattern.compile("잔여\\d+석|\\d+~\\d+분");
    private static final Pattern DIGIT = Pattern.compile("\\d");

    private ConfirmRules() {
    }

    /** 먼저 물을 버튼이면 그 종류. */
    public static Optional<Kind> kindOf(Element e) {
        if (e == null) {
            return Optional.empty();
        }
        for (String raw : new String[] {e.text(), e.desc()}) {
            String label = squash(raw);
            if (BOOK.matcher(label).matches()) {
                return Optional.of(Kind.BOOK);
            }
            if (ORDER.matcher(label).matches()) {
                return Optional.of(Kind.ORDER);
            }
        }
        return Optional.empty();
    }

    /** 말해 줄 금액. 버튼 글자 → 「결제예정금액」 순서. 확실하지 않으면 null(다른 금액을 대신 읽지 않음). */
    public static String amountOf(Element button, List<Element> elements) {
        Matcher own = AMOUNT.matcher(label(button));
        if (own.find()) {
            return own.group();
        }
        for (Element e : elements) {
            Matcher total = TOTAL.matcher(label(e));
            if (total.find()) {
                return total.group(1);
            }
        }
        return null;
    }

    /**
     * 화면 지문: 숫자가 든 글자(날짜 · 시간 · 열차 번호 · 금액)와 고른 칸을 정렬해 SHA-256으로.
     * 순서와 번호(idx)는 보지 않는다. 화면 글자 자체는 남기지 않는다.
     */
    public static String fingerprint(List<Element> elements) {
        TreeSet<String> facts = new TreeSet<>();
        for (Element e : elements) {
            String label = VOLATILE.matcher(label(e)).replaceAll("");
            if (label.isBlank()) {
                continue;
            }
            if (Boolean.TRUE.equals(e.selected()) || Boolean.TRUE.equals(e.checked())) {
                facts.add("고름:" + label);
            } else if (DIGIT.matcher(label).find()) {
                facts.add("숫자:" + label);
            }
        }
        return sha256(String.join("\n", facts));
    }

    /** 화면 전체(앱 · 모든 칸)가 똑같은지 보는 해시. 화면 글자 자체는 남기지 않는다. */
    public static String screenHash(NextRequest req) {
        return sha256(req.app().packageName() + "\n" + req.screen().elements());
    }

    private static String sha256(String s) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** 띄어쓰기를 뺀 글자(없으면 설명). */
    public static String label(Element e) {
        String text = squash(e.text());
        return text.isEmpty() ? squash(e.desc()) : text;
    }

    private static String squash(String s) {
        return s == null ? "" : s.replaceAll("\\s", "");
    }
}
