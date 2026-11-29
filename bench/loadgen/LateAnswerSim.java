import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 「늦은 답」 실험.  실행: java loadgen/LateAnswerSim.java --policy none|phone|snapshot|cancel --mode burst|continuous
 *
 * 폰 흉내: 화면이 바뀔 때마다 서버에 /v1/guide/next 를 보냄(답을 기다리지 않고 바로 다음 화면도 보냄 = 실제 앱과 같음).
 *   burst      : 한 단계마다 화면이 1 ~ 3번, 0.5 ~ 1초 간격으로 바뀐 뒤(로딩 · 스크롤 · 팝업) 멈춤
 *                → 멈춘 화면의 안내가 뜨면(또는 8초) 1초 뒤 다음 단계
 *   continuous : 끝날 때까지 0.5 ~ 1초마다 계속 바뀜(가장 나쁜 경우)
 *   slow       : 끝날 때까지 2 ~ 4초마다 바뀜(AI 시간과 비슷해서 「검사 통과 직후 화면이 바뀌는」 경합이 생김)
 * 정책:
 *   none     : 서버 · 폰 모두 아무것도 안 함 → 도착한 답은 다 화면에 뜸(기준선)
 *   phone    : 서버는 그대로, 폰만 「답의 snapshotId == 지금 화면?」 보고 버림
 *   snapshot : (가) 서버가 AI 답이 왔을 때 최신 화면인지 보고 버림(409). 폰은 검사 안 함 → 서버 검사만으로 충분한지
 *   cancel   : (나) 서버가 새 화면 요청이 오면 진행 중 AI 호출을 끊음 + (가) 검사. 폰은 검사 안 함
 * 셈:
 *   옛 안내 뜸(staleShown) = 200 으로 와서 화면에 떴는데, 그때 화면 번호가 이미 다름 → 엉뚱한 곳을 짚음
 *   맞는 안내(correctShown), 버려짐(서버 409 · 폰 버림), AI 시작 · 끝 · 취소 · 일한 시간(가짜 AI 통계)
 *   낭비 = AI 가 끝까지 일했는데 맞는 안내로 안 쓰인 수 = completed − correctShown
 */
public class LateAnswerSim {

    static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();

    public static void main(String[] a) throws Exception {
        String policy = "none", mode = "burst", url = "http://127.0.0.1:8082/v1/guide/next",
                ai = "http://127.0.0.1:9100/ai/stats", out = "results/late.jsonl", round = "1";
        int users = 50, duration = 60, netMin = 0, netMax = 0;   // 휴대폰 망 지연(한쪽 방향, ms)
        for (int i = 0; i + 1 < a.length; i += 2) {
            switch (a[i]) {
                case "--policy" -> policy = a[i + 1];
                case "--mode" -> mode = a[i + 1];
                case "--users" -> users = Integer.parseInt(a[i + 1]);
                case "--duration" -> duration = Integer.parseInt(a[i + 1]);
                case "--url" -> url = a[i + 1];
                case "--out" -> out = a[i + 1];
                case "--round" -> round = a[i + 1];
                case "--net" -> { String[] nm = a[i + 1].split("-"); netMin = Integer.parseInt(nm[0]); netMax = Integer.parseInt(nm[1]); }
            }
        }
        final String P = policy, M = mode, U = url;
        final int NMIN = netMin, NMAX = netMax;
        // "phone" = 폰만 검사, "cancel+phone" = 서버 취소 + 폰도 검사(이중 방어)
        boolean phoneCheck = policy.contains("phone");
        String serverPolicy = policy.equals("phone") ? "none" : policy.replace("+phone", "");

        post(ai + "/reset");
        AtomicInteger sent = new AtomicInteger(), correct = new AtomicInteger(), stale = new AtomicInteger(),
                phoneDropped = new AtomicInteger(), srvStale = new AtomicInteger(), srvCancelled = new AtomicInteger(),
                timeouts = new AtomicInteger(), errors = new AtomicInteger(), steps = new AtomicInteger(),
                stepsNoGuide = new AtomicInteger();
        ConcurrentLinkedQueue<Long> waitMs = new ConcurrentLinkedQueue<>();   // 화면이 멈춘 뒤 맞는 안내까지
        ConcurrentLinkedQueue<Long> cancelReplyMs = new ConcurrentLinkedQueue<>(); // 취소 답(409)이 오기까지
        long end = System.currentTimeMillis() + duration * 1000L;

        List<Thread> ts = new ArrayList<>();
        for (int u = 0; u < users; u++) {
            final String sid = "late-" + P + "-" + u + "-" + System.nanoTime();
            ts.add(Thread.ofVirtual().start(() -> {
                AtomicReference<String> current = new AtomicReference<>("");
                AtomicReference<Object> waiter = new AtomicReference<>();
                long[] stableAt = {0};
                int seq = 0;
                ThreadLocalRandom r = ThreadLocalRandom.current();
                while (System.currentTimeMillis() < end) {
                    int changes = (M.equals("continuous") || M.equals("slow")) ? Integer.MAX_VALUE : 1 + r.nextInt(3);
                    java.util.concurrent.CountDownLatch shown = new java.util.concurrent.CountDownLatch(1);
                    waiter.set(shown);
                    for (int j = 0; j < changes && System.currentTimeMillis() < end; j++) {
                        String snap = sid + "#" + (seq++);
                        current.set(snap);
                        stableAt[0] = System.currentTimeMillis();
                        long sentAt = stableAt[0];
                        sent.incrementAndGet();
                        // 망 지연 흉내: 올라가는 길(폰 → 서버) 기다렸다 보내고, 내려오는 길(서버 → 폰) 기다렸다 처리
                        long up = NMAX == 0 ? 0 : NMIN + r.nextInt(NMAX - NMIN + 1);
                        long down = NMAX == 0 ? 0 : NMIN + r.nextInt(NMAX - NMIN + 1);
                        java.util.concurrent.CompletableFuture.runAsync(() -> {},
                                        java.util.concurrent.CompletableFuture.delayedExecutor(up, TimeUnit.MILLISECONDS))
                                .thenCompose(x -> CLIENT.sendAsync(HttpRequest.newBuilder(URI.create(U))
                                                .timeout(Duration.ofSeconds(30))
                                                .header("Content-Type", "application/json")
                                                .header("X-Stale-Policy", serverPolicy)
                                                .POST(HttpRequest.BodyPublishers.ofString(LoadTest_Body.make(sid, snap))).build(),
                                        HttpResponse.BodyHandlers.ofString()))
                                .thenCompose(res -> java.util.concurrent.CompletableFuture.supplyAsync(() -> res,
                                        java.util.concurrent.CompletableFuture.delayedExecutor(down, TimeUnit.MILLISECONDS)))
                                .whenComplete((res, ex) -> {
                                    if (ex != null) { errors.incrementAndGet(); return; }
                                    String now = current.get();
                                    int sc = res.statusCode();
                                    if (sc == 200) {
                                        if (phoneCheck && !snap.equals(now)) { phoneDropped.incrementAndGet(); return; }
                                        if (snap.equals(now)) {
                                            correct.incrementAndGet();
                                            waitMs.add(System.currentTimeMillis() - stableAt[0]);
                                            Object w = waiter.get();
                                            if (w instanceof java.util.concurrent.CountDownLatch l) l.countDown();
                                        } else {
                                            stale.incrementAndGet();      // 화면이 이미 바뀌었는데 옛 안내가 뜸
                                        }
                                    } else if (sc == 409 && res.body().contains("STALE_SNAPSHOT")) {
                                        srvStale.incrementAndGet();
                                    } else if (sc == 409 && res.body().contains("CANCELLED_BY_NEWER")) {
                                        srvCancelled.incrementAndGet();
                                        cancelReplyMs.add(System.currentTimeMillis() - sentAt);
                                    } else if (sc == 504) {
                                        timeouts.incrementAndGet();
                                    } else {
                                        errors.incrementAndGet();
                                    }
                                });
                        if (j < changes - 1) sleep(M.equals("slow") ? 2000 + r.nextInt(2001)   // slow: 2 ~ 4초(AI 시간과 비슷 → 경합 창이 열림)
                                : 500 + r.nextInt(501));   // 0.5 ~ 1초 뒤 화면이 또 바뀜
                    }
                    if (M.equals("continuous") || M.equals("slow")) break;
                    steps.incrementAndGet();
                    try {
                        if (!shown.await(8, TimeUnit.SECONDS)) stepsNoGuide.incrementAndGet();
                    } catch (InterruptedException ignored) {}
                    sleep(1000);   // 안내를 보고 누르기까지 1초
                }
            }));
        }
        for (Thread t : ts) t.join();
        sleep(9000);   // 아직 날아오는 답 기다리기

        String s = get(ai);
        long started = num(s, "started"), completed = num(s, "completed"), cancelled = num(s, "cancelled"), busy = num(s, "busyMs");
        List<Long> w = new ArrayList<>(waitMs);
        Collections.sort(w);
        List<Long> c = new ArrayList<>(cancelReplyMs);
        Collections.sort(c);
        String line = String.format("{\"at\":\"%s\",\"round\":%s,\"policy\":\"%s\",\"mode\":\"%s\",\"users\":%d,\"sec\":%d,"
                        + "\"sent\":%d,\"correctShown\":%d,\"staleShown\":%d,\"phoneDropped\":%d,\"serverStale\":%d,\"serverCancelled\":%d,"
                        + "\"timeouts\":%d,\"errors\":%d,\"steps\":%d,\"stepsNoGuide8s\":%d,"
                        + "\"net\":\"%d-%d\",\"aiStarted\":%d,\"aiCompleted\":%d,\"aiCancelled\":%d,\"aiWasted\":%d,\"aiBusySec\":%d,"
                        + "\"waitP50\":%d,\"waitP95\":%d,\"cancelReplyP50\":%d}",
                LocalDateTime.now().withNano(0), round, P, M, users, duration, sent.get(), correct.get(), stale.get(), phoneDropped.get(),
                srvStale.get(), srvCancelled.get(), timeouts.get(), errors.get(), steps.get(), stepsNoGuide.get(),
                NMIN, NMAX, started, completed, cancelled, completed - correct.get(), busy / 1000,
                pct(w, 50), pct(w, 95), pct(c, 50));
        System.out.println(line);
        Files.writeString(Path.of(out), line + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    static long pct(List<Long> s, int p) {
        if (s.isEmpty()) return -1;
        return s.get(Math.max(0, Math.min((int) Math.ceil(p / 100.0 * s.size()) - 1, s.size() - 1)));
    }

    static long num(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        return m.find() ? Long.parseLong(m.group(1)) : 0;
    }

    static String get(String u) throws Exception {
        return CLIENT.send(HttpRequest.newBuilder(URI.create(u)).GET().build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    static void post(String u) {
        try {
            CLIENT.send(HttpRequest.newBuilder(URI.create(u)).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
        } catch (Exception ignored) {}
    }

    static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) {} }

    /** LoadTest.Body 와 같은 화면(단일 파일 실행이라 복사해 둠) */
    static final class LoadTest_Body {
        static final String[] TEXTS = {"뒤로", "검색", "짜장면", "짬뽕", "탕수육", "볶음밥", "군만두", "콜라",
                "사이다", "리뷰 1,234", "최소주문 12,000원", "배달팁 2,000원", "찜", "공유", "메뉴", "정보",
                "리뷰", "장바구니 담기", "주문하기", "홈"};

        static String make(String sessionId, String snapshotId) {
            StringBuilder sb = new StringBuilder();
            sb.append("{\"sessionId\":\"").append(sessionId).append("\",\"snapshotId\":\"").append(snapshotId)
                    .append("\",\"app\":{\"package\":\"com.sampleapp.food\",\"versionCode\":1234},")
                    .append("\"screen\":{\"fingerprint\":\"fp-menu\",\"activity\":\"MenuActivity\",\"elements\":[");
            for (int i = 0; i < TEXTS.length; i++) {
                if (i > 0) sb.append(',');
                sb.append("{\"idx\":").append(i).append(",\"text\":\"").append(TEXTS[i])
                        .append("\",\"role\":\"button\",\"selected\":false}");
            }
            sb.append("]},\"lastStep\":null,\"stuck\":\"NONE\"}");
            return sb.toString();
        }
    }
}
