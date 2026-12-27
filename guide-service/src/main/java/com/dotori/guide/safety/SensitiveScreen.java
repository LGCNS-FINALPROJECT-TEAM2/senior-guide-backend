package com.dotori.guide.safety;

import com.dotori.guide.api.GuideDtos.Element;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 안내하지 않고 기다리는 화면(결제 · 송금 · 본인인증 · 로그인 · 회원가입)인지 본다(C4 sensitive.wait_screens · SFR-037).
 * 폰이 먼저 알아보고 안 보내는 게 원칙이고, 여기는 폰이 놓쳐서 보냈을 때의 안전망이다. 맞으면 AI를 부르지 않는다.
 * 낱말 하나가 아니라 조합으로 본다: 「회원가입」 버튼만 있는 일반 홈에서 안내가 멈추지 않게.
 */
public final class SensitiveScreen {

    /** C1 sensitiveKind. */
    public enum Kind { PAYMENT, TRANSFER, AUTH, LOGIN, SIGNUP }

    private static final String KAKAO_TALK = "com.kakao.talk";
    private static final String KAKAO_PAY = "com.kakaopay.app";
    private static final String SAMSUNG_BIOMETRICS = "com.samsung.android.biometrics.app.setting";

    private static final Pattern RETURN = Pattern.compile("주문화면으로돌아가|앱으로돌아가");
    private static final Pattern SEARCH = Pattern.compile("검색|찾기");
    private static final Pattern CARD_FIELD = Pattern.compile("카드번호|결제비밀번호");
    private static final Pattern PAY_METHOD = Pattern.compile("결제수단");
    private static final Pattern PAY_CHOICE = Pattern.compile("카드|페이|계좌|휴대폰결제|간편결제");
    /** 「카드 등록」 · 「페이 충전」처럼 결제수단을 고르는 게 아니라 관리하는 버튼. 고를 거리로 세지 않는다. */
    private static final Pattern PAY_MANAGE = Pattern.compile("(등록|추가|관리|충전)(하기)?(\\s|$)");
    /** 「28,600원 결제」. 코레일 실제 결제 화면(12/3)에는 「결제수단」 · 「카드 번호」가 없고 이 버튼과 결제 동의가 있다. */
    private static final Pattern PAY_AMOUNT = Pattern.compile("[\\d,]+원결제(하기)?");
    private static final Pattern PAY_AGREE = Pattern.compile("결제.*동의");
    private static final List<String> TRANSFER_WORDS = List.of("보낼금액", "받는분", "송금하기");
    private static final Pattern PERSONAL_FIELD =
            Pattern.compile("비밀번호|아이디|회원번호|휴대폰|전화번호|인증번호|이름|성명");
    private static final Pattern AUTH = Pattern.compile("본인인증|휴대폰인증|인증번호");
    private static final Pattern LOGIN = Pattern.compile("아이디|로그인상태유지");
    private static final Pattern SIGNUP = Pattern.compile("회원가입|약관전체동의");

    private SensitiveScreen() {
    }

    /** 거쳐 간 결제 앱이 원래 앱으로 돌아가라고 하는 화면(C4 return_phrases). 결제 화면이 아니라 앱을 바꿀 차례. */
    public static boolean saysReturnToApp(String packageName, List<Element> elements) {
        return (KAKAO_TALK.equals(packageName) || KAKAO_PAY.equals(packageName)) && any(labels(elements), RETURN);
    }

    /** goalPackage = 안내하는 앱(없으면 null). 결제 앱 자체를 안내하는 중이면 앱 이름만으로 막지 않고 화면 글자로 본다. */
    public static Optional<Kind> detect(String packageName, String goalPackage, List<Element> elements) {
        List<String> labels = labels(elements);
        if (SAMSUNG_BIOMETRICS.equals(packageName)) {
            return Optional.of(Kind.AUTH);
        }
        if (!packageName.equals(goalPackage)) {
            if (KAKAO_PAY.equals(packageName)) {
                return Optional.of(Kind.TRANSFER);
            }
            if (KAKAO_TALK.equals(packageName) && labels.stream().anyMatch(l -> l.contains("카카오페이"))) {
                return Optional.of(Kind.PAYMENT);
            }
        }
        List<String> fields = fieldNames(elements, labels);
        if (payment(elements, labels, fields)) {
            return Optional.of(Kind.PAYMENT);
        }
        if (TRANSFER_WORDS.stream().filter(w -> labels.stream().anyMatch(l -> l.contains(w))).count() >= 2) {
            return Optional.of(Kind.TRANSFER);
        }
        if (any(fields, PERSONAL_FIELD)) {
            if (any(labels, AUTH)) {
                return Optional.of(Kind.AUTH);
            }
            if (any(labels, LOGIN)) {
                return Optional.of(Kind.LOGIN);
            }
            if (any(labels, SIGNUP)) {
                return Optional.of(Kind.SIGNUP);
            }
        }
        // 비밀번호 칸은 다른 단서가 없어도 민감 화면
        return elements.stream().anyMatch(e -> Boolean.TRUE.equals(e.password()))
                ? Optional.of(Kind.LOGIN) : Optional.empty();
    }

    private static boolean payment(List<Element> elements, List<String> labels, List<String> fields) {
        if (any(fields, CARD_FIELD)) {
            return true;
        }
        boolean methodTitle = false;
        boolean amountButton = false;
        // 버튼과 그 안의 글자가 따로 오므로 버튼 번호로 묶어 한 번만 센다
        Set<Integer> choices = new HashSet<>();
        Set<Integer> manages = new HashSet<>();
        for (int i = 0; i < elements.size(); i++) {
            Element e = elements.get(i);
            String label = labels.get(i);
            if (!isButton(e)) {
                methodTitle |= PAY_METHOD.matcher(label).find();
                continue;
            }
            Integer button = Boolean.TRUE.equals(e.clickable()) ? e.idx() : e.parentIdx();
            if (PAY_CHOICE.matcher(label).find()) {
                choices.add(button);
            }
            if (PAY_MANAGE.matcher(label).find()) {
                manages.add(button);
            }
            amountButton |= PAY_AMOUNT.matcher(label).find();
        }
        choices.removeAll(manages);
        return methodTitle && choices.size() >= 2 || amountButton && any(labels, PAY_AGREE);
    }

    /** 누를 수 있는 칸이거나 누를 수 있는 부모를 가리키는 글자. */
    private static boolean isButton(Element e) {
        return Boolean.TRUE.equals(e.clickable()) || e.parentIdx() != null;
    }

    /** 입력 칸마다 이름(글자 · 설명 · 바로 앞 글자). 검색 칸은 뺀다. */
    private static List<String> fieldNames(List<Element> elements, List<String> labels) {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < elements.size(); i++) {
            Element e = elements.get(i);
            if (!Boolean.TRUE.equals(e.editable()) && !Boolean.TRUE.equals(e.password())) {
                continue;
            }
            String own = labels.get(i);
            if (SEARCH.matcher(own).find()) {
                continue;
            }
            String before = i > 0 && !isButton(elements.get(i - 1)) ? labels.get(i - 1) : "";
            names.add(own + " " + before);
        }
        return names;
    }

    private static List<String> labels(List<Element> elements) {
        return elements.stream().map(e -> squash(e.text()) + " " + squash(e.desc())).toList();
    }

    private static String squash(String s) {
        return s == null ? "" : s.replaceAll("\\s", "");
    }

    private static boolean any(List<String> labels, Pattern p) {
        return labels.stream().anyMatch(l -> p.matcher(l).find());
    }
}
