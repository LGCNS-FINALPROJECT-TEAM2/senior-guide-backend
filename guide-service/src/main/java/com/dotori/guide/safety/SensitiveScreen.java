package com.dotori.guide.safety;

import com.dotori.guide.api.GuideDtos.Element;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    /** 누를 수 있는 제목은 이것만 적힌 것만 제목으로 본다. 「결제수단 관리」 같은 메뉴는 아님. */
    private static final Pattern PAY_METHOD_ONLY = Pattern.compile("(^|\\s)결제수단(을)?(선택|변경)?(하기|하세요|해주세요)?(\\s|$)");
    private static final Pattern PAY_CHOICE = Pattern.compile("카드|페이|계좌|휴대폰결제|간편결제");
    /**
     * 「카드 등록」 · 「카드 등록 안내」 · 「카드 등록하고 할인받기」처럼 결제수단을 고르는 게 아니라 관리하는 말. 고를 거리로 세지 않는다.
     * 애매하면 멈추는 쪽이 안전하다(「등록된 카드」 · 「추가할인」은 그대로 셈).
     */
    private static final Pattern PAY_MANAGE = Pattern.compile(
            "(등록|추가|관리|충전)(하기|하러가기|하세요|해주세요|하고.*|하면.*)?(안내|방법)?(보기)?$");
    /** 「카드 이용 안내」 같은 안내 글. */
    private static final Pattern PAY_NOTICE = Pattern.compile("(안내|방법)(보기)?$");
    /** 어느 결제수단인지 없이 이 말만 적힌 글. 같은 버튼의 「등록 안내」와 이어 한 줄로 읽는다. */
    private static final Pattern PAY_BARE = Pattern.compile("^(새|다른)?(카드|페이|계좌)$");
    /** 입력 칸 이름을 찾아 앞으로 거슬러 보는 글자 수(「카드 번호」 · 「필수」 · 「숫자 16자리」 · 칸). */
    private static final int NAME_LOOK_BACK = 3;
    private static final Pattern CARD_FIELD_ONLY = Pattern.compile("^\\s?(카드번호|결제비밀번호)\\s?$");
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
        // 버튼과 그 안의 글자 · 설명이 따로 오므로 버튼 번호로 묶어 한 번만 센다
        Map<Integer, List<String>> buttons = new HashMap<>();
        for (int i = 0; i < elements.size(); i++) {
            Element e = elements.get(i);
            String label = labels.get(i);
            if (!isButton(e)) {
                methodTitle |= PAY_METHOD.matcher(label).find();
                continue;
            }
            Integer button = Boolean.TRUE.equals(e.clickable()) ? e.idx() : e.parentIdx();
            methodTitle |= PAY_METHOD_ONLY.matcher(label).find();
            List<String> words = buttons.computeIfAbsent(button, k -> new ArrayList<>());
            words.add(squash(e.text()));
            words.add(squash(e.desc()));
            amountButton |= PAY_AMOUNT.matcher(label).find();
        }
        long choices = buttons.values().stream().filter(SensitiveScreen::isPayChoice).count();
        return methodTitle && choices >= 2 || amountButton && any(labels, PAY_AGREE);
    }

    /** 한 버튼의 글자들 중 하나라도 결제수단이면 고를 거리. 「신용카드」 옆에 안내 글이 붙어 있어도 결제수단이다. */
    private static boolean isPayChoice(List<String> words) {
        boolean bare = false;
        for (String w : words) {
            if (PAY_BARE.matcher(w).find()) {
                bare = true;
            } else if (PAY_CHOICE.matcher(w).find() && !PAY_MANAGE.matcher(w).find() && !PAY_NOTICE.matcher(w).find()) {
                return true;
            }
        }
        return bare && !any(words, PAY_MANAGE);
    }

    /** 누를 수 있는 칸이거나 누를 수 있는 부모를 가리키는 글자. */
    private static boolean isButton(Element e) {
        return Boolean.TRUE.equals(e.clickable()) || e.parentIdx() != null;
    }

    /** 입력 칸마다 이름(글자 · 설명 · 앞 글자 몇 개). 검색 칸은 뺀다. */
    private static List<String> fieldNames(List<Element> elements, List<String> labels) {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < elements.size(); i++) {
            Element e = elements.get(i);
            if (!isField(e)) {
                continue;
            }
            String own = labels.get(i);
            if (SEARCH.matcher(own).find()) {
                continue;
            }
            names.add(own + " " + before(elements, labels, i));
        }
        return names;
    }

    /** 칸 앞의 글자들. 다른 칸이나 버튼을 만나면 멈춰 남의 이름을 가져오지 않는다. 누를 수 있어도 「카드 번호」만 적힌 것은 이름이다. */
    private static String before(List<Element> elements, List<String> labels, int field) {
        StringBuilder names = new StringBuilder();
        for (int i = field - 1; i >= 0 && i >= field - NAME_LOOK_BACK; i--) {
            Element e = elements.get(i);
            if (isField(e) || isButton(e) && !CARD_FIELD_ONLY.matcher(labels.get(i)).find()) {
                break;
            }
            names.append(labels.get(i)).append(' ');
        }
        return names.toString();
    }

    /** 글을 넣는 칸. 앱이 값을 가리면 filled(채워졌는지)만 온다. */
    private static boolean isField(Element e) {
        return Boolean.TRUE.equals(e.editable()) || Boolean.TRUE.equals(e.password()) || e.filled() != null;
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
