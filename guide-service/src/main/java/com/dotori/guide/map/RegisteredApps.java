package com.dotori.guide.map;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 서버에 등록한 앱의 이름표(C3 GET /v1/maps의 package · name). 운영 DB(ops)가 들어오기 전까지 설정 파일로 둔다.
 * C1 installedApps(package만)에 이름을 붙여 C2 installed_apps로 넘길 때 쓴다(C1 0.16.3 · C2 0.6.5).
 *
 * @param sendInstalledApps 켜면 C2 intent 요청에 installed_apps를 싣는다. 기본은 켬(application.yaml)
 * @param names package → 어르신께 보여 줄 이름(50자까지)
 */
@ConfigurationProperties("dotori.apps")
public record RegisteredApps(boolean sendInstalledApps, Boolean registeredOptionsOnly, Map<String, String> names) {

    private static final int MAX_APPS = 50;

    public RegisteredApps {
        names = names == null ? Map.of() : Map.copyOf(names);
        registeredOptionsOnly = registeredOptionsOnly == null || registeredOptionsOnly;
    }

    /**
     * 앱을 되물을 때(clarify about package) 보여 줄 고르기 후보. AI 후보 중 서버 등록 앱 이름만 남기고,
     * 폰이 installedApps를 보냈으면 그 폰에 깔린 앱만 남긴다(12/22 실기기 시험: 등록 안 한 쿠팡이 후보로 나옴).
     * 설치 목록은 여기서 거르기만 하고 AI로 보내지 않는다(그건 sendInstalledApps). 남는 게 없으면 null(질문만).
     * registeredOptionsOnly를 끄면 AI 후보 그대로(12/22 전과 같음).
     */
    public List<String> appOptions(List<String> aiOptions, List<String> installedApps) {
        if (!registeredOptionsOnly || aiOptions == null) {
            return aiOptions == null || aiOptions.isEmpty() ? null : aiOptions;
        }
        List<String> out = new ArrayList<>();
        for (String option : aiOptions) {
            String pkg = packageOf(option);
            if (pkg != null && (installedApps == null || installedApps.contains(pkg)) && !out.contains(option)) {
                out.add(option);
            }
        }
        return out.isEmpty() ? null : out;
    }

    private String packageOf(String name) {
        if (name == null) {
            return null;
        }
        String n = name.strip();
        return names.entrySet().stream().filter(e -> e.getValue().equals(n)).map(Map.Entry::getKey)
                .findFirst().orElse(null);
    }

    /**
     * C2 installed_apps. 꺼져 있거나 폰이 정보를 안 보냈으면(null) null = 「정보 없음」(AI가 앱을 제한하지 않음).
     * 이름을 모르는 앱은 뺀다(C2 name 필수). 폰이 확인했는데 등록 앱이 하나도 없으면 [].
     */
    public List<Map<String, String>> toC2(List<String> installedApps) {
        if (!sendInstalledApps || installedApps == null) {
            return null;
        }
        List<Map<String, String>> out = new ArrayList<>();
        for (String pkg : installedApps) {
            String name = names.get(pkg);
            if (name == null || name.isBlank() || out.size() == MAX_APPS) {
                continue;
            }
            Map<String, String> app = new LinkedHashMap<>();
            app.put("package", pkg);
            app.put("name", name);
            out.add(app);
        }
        return out;
    }
}
