import java.lang.management.ManagementFactory;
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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 직접 짠 부하 도구(자바 표준만, 설치 필요 없음).  실행: java loadgen/LoadTest.java <옵션>
 *
 *  동시 사용자 N 명 = 가상 스레드 N 개. 각자 「요청 → 응답 받으면 곧바로 다음 요청」(쉬는 시간 0)을 반복.
 *  → 서버엔 항상 N 개의 요청이 동시에 걸려 있음(= N 명이 동시에 AI 판단을 기다리는 상황).
 *  처음 warmup 초는 버리고, 그 뒤 duration 초 동안 「시작한」 요청만 셈.
 *  0.5초마다 서버의 /bench/stats 를 불러 스레드 수 · 힙 최대값을 기록, 노트북 전체 CPU 사용률 평균도 기록.
 *
 * 옵션: --url http://127.0.0.1:8081/v1/guide/next --stats http://127.0.0.1:8081/bench
 *       --users 10,50,200,500 --duration 30 --warmup 5 --label mvc --out results/load.jsonl
 */
public class LoadTest {

    static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();

    public static void main(String[] a) throws Exception {
        Map<String, String> o = opts(a);
        String url = o.getOrDefault("url", "http://127.0.0.1:8081/v1/guide/next");
        String stats = o.getOrDefault("stats", url.replaceAll("/v1/.*", "/bench"));
        int duration = Integer.parseInt(o.getOrDefault("duration", "30"));
        int warmup = Integer.parseInt(o.getOrDefault("warmup", "5"));
        String label = o.getOrDefault("label", "run");
        String out = o.getOrDefault("out", "results/load.jsonl");
        String round = o.getOrDefault("round", "1");

        // JIT 예열: 50명 10초(기록 안 함)
        if (!"0".equals(o.getOrDefault("prewarm", "1"))) {
            System.out.println("[예열] 50명 10초");
            run(url, stats, 50, 10, 0, true);
        }
        for (String u : o.getOrDefault("users", "10,50,200,500").split(",")) {
            int n = Integer.parseInt(u.trim());
            Result r = run(url, stats, n, duration, warmup, false);
            String line = String.format(
                    "{\"at\":\"%s\",\"round\":%s,\"label\":\"%s\",\"users\":%d,\"count\":%d,\"p50\":%d,\"p95\":%d,\"p99\":%d,\"max\":%d,"
                            + "\"rps\":%.1f,\"errors\":%d,\"errorKinds\":\"%s\",\"maxThreads\":%d,\"peakThreads\":%d,\"maxHeapMb\":%d,\"sysCpuAvg\":%.0f}",
                    LocalDateTime.now().withNano(0), round, label, n, r.count, r.p50, r.p95, r.p99, r.max, r.rps, r.errors,
                    r.errorKinds, r.maxThreads, r.peakThreads, r.maxHeap, r.cpu);
            System.out.println(line);
            Files.writeString(Path.of(out), line + System.lineSeparator(),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    record Result(int count, long p50, long p95, long p99, long max, double rps, int errors, String errorKinds,
                  long maxThreads, long peakThreads, long maxHeap, double cpu) {}

    static Result run(String url, String stats, int users, int durationSec, int warmupSec, boolean quiet) throws Exception {
        post(stats + "/reset");
        long start = System.currentTimeMillis();
        long measureFrom = start + warmupSec * 1000L;
        long end = measureFrom + durationSec * 1000L;
        ConcurrentLinkedQueue<Long> lat = new ConcurrentLinkedQueue<>();
        AtomicInteger errors = new AtomicInteger();
        Map<String, AtomicInteger> kinds = new ConcurrentHashMap<>();
        AtomicLong maxThreads = new AtomicLong(), peakThreads = new AtomicLong(), maxHeap = new AtomicLong();
        List<Double> cpu = Collections.synchronizedList(new ArrayList<>());
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();

        // 0.5초마다 서버 상태 보기
        Thread sampler = Thread.ofPlatform().daemon().start(() -> {
            while (System.currentTimeMillis() < end) {
                try {
                    String s = get(stats + "/stats");
                    maxThreads.accumulateAndGet(num(s, "threads"), Math::max);
                    peakThreads.accumulateAndGet(num(s, "peakThreads"), Math::max);
                    maxHeap.accumulateAndGet(num(s, "heapUsedMb"), Math::max);
                    if (System.currentTimeMillis() > measureFrom) cpu.add(os.getCpuLoad() * 100);
                    Thread.sleep(500);
                } catch (Exception ignored) {}
            }
        });

        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < users; i++) {
            final int uid = i;
            ts.add(Thread.ofVirtual().start(() -> {
                int seq = 0;
                while (System.currentTimeMillis() < end) {
                    long t0 = System.currentTimeMillis();
                    String body = Body.make("u" + uid, "s" + uid + "-" + (seq++));
                    String kind = null;
                    try {
                        HttpResponse<String> res = CLIENT.send(HttpRequest.newBuilder(URI.create(url))
                                        .timeout(Duration.ofSeconds(60))
                                        .header("Content-Type", "application/json")
                                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                                HttpResponse.BodyHandlers.ofString());
                        if (res.statusCode() != 200) kind = "HTTP" + res.statusCode();
                    } catch (Exception e) {
                        kind = e.getClass().getSimpleName();
                    }
                    long dt = System.currentTimeMillis() - t0;
                    if (t0 >= measureFrom) {
                        if (kind == null) lat.add(dt);
                        else { errors.incrementAndGet(); kinds.computeIfAbsent(kind, k -> new AtomicInteger()).incrementAndGet(); }
                    }
                    if (kind != null) sleepQuiet(200);   // 오류가 나면 0.2초 쉬고 다시(오류 폭주 방지)
                }
            }));
        }
        for (Thread t : ts) t.join();
        sampler.join(2000);

        List<Long> l = new ArrayList<>(lat);
        Collections.sort(l);
        int c = l.size();
        double cpuAvg = cpu.stream().mapToDouble(Double::doubleValue).average().orElse(-1);
        Result r = new Result(c, pct(l, 50), pct(l, 95), pct(l, 99), c == 0 ? 0 : l.get(c - 1),
                c / (double) durationSec, errors.get(), kinds.toString(),
                maxThreads.get(), peakThreads.get(), maxHeap.get(), cpuAvg);
        if (!quiet) System.out.printf("  users=%d 완료=%d p50=%dms p95=%dms 초당=%.1f 오류=%d %s 스레드최대=%d 힙최대=%dMB CPU=%.0f%%%n",
                users, c, r.p50, r.p95, r.rps, r.errors, r.errorKinds, r.maxThreads, r.maxHeap, cpuAvg);
        return r;
    }

    static long pct(List<Long> sorted, int p) {
        if (sorted.isEmpty()) return 0;
        int i = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(i, sorted.size() - 1)));
    }

    static long num(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        return m.find() ? Long.parseLong(m.group(1)) : 0;
    }

    static String get(String u) throws Exception {
        return CLIENT.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(5)).GET().build(),
                HttpResponse.BodyHandlers.ofString()).body();
    }

    static void post(String u) {
        try {
            CLIENT.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(5))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception ignored) {}
    }

    static void sleepQuiet(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) {} }

    static Map<String, String> opts(String[] a) {
        Map<String, String> m = new ConcurrentHashMap<>();
        for (int i = 0; i + 1 < a.length; i += 2) m.put(a[i].replaceFirst("^--", ""), a[i + 1]);
        return m;
    }

    /** 요청 몸통: 배민 메뉴 화면 흉내 칸 20개(약 1.6KB) */
    static final class Body {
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
