import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP vs SSE 실험(소켓을 직접 열어 바이트가 「언제」 도착하는지 ms 단위로 봄).  실행: java loadgen/SseBench.java
 *
 *  ① 「판단 중」이 폰에 닿는 시간
 *     HTTP : 응답이 한 번에 옴 → 폰은 AI 답(2.6초)이 올 때까지 서버 소식을 못 들음(폰이 스스로 띠를 띄울 순 있음)
 *     SSE  : 서버가 받자마자 event:thinking 을 밀어 줌 → 몇 ms
 *  ② 취소 속도: 요청을 보내고 0.3초 뒤 폰이 연결을 끊음(화면이 바뀐 상황) → 가짜 AI 가 「취소」를 알아챈 시각까지
 *     WebFlux(HTTP · SSE) 와 MVC(HTTP) 를 비교
 */
public class SseBench {

    static final HttpClient CLIENT = HttpClient.newHttpClient();
    static final String AI = "http://127.0.0.1:9100/ai/stats";

    public static void main(String[] a) throws Exception {
        int n = a.length > 0 ? Integer.parseInt(a[0]) : 20;
        String out = "results/sse.jsonl";
        StringBuilder rep = new StringBuilder();

        // ① 첫 소식 도착 시간
        List<Long> httpFirst = new ArrayList<>(), sseFirst = new ArrayList<>(), sseResult = new ArrayList<>();
        boolean cancelOnly = a.length > 1 && a[1].equals("cancel-only");
        for (int i = 0; i < (cancelOnly ? 0 : n); i++) {
            long[] h = request(8082, "/v1/guide/next", "sse-h" + i, -1);
            httpFirst.add(h[0]);
            long[] s = request(8082, "/v1/guide/next/stream", "sse-s" + i, -1);
            sseFirst.add(s[0]);
            sseResult.add(s[1]);
        }
        if (!cancelOnly) rep.append(String.format("{\"at\":\"%s\",\"test\":\"firstByte\",\"n\":%d,\"httpFirstP50\":%d,\"httpFirstP95\":%d,"
                        + "\"sseThinkingP50\":%d,\"sseThinkingP95\":%d,\"sseResultP50\":%d,\"sseResultP95\":%d}%n",
                LocalDateTime.now().withNano(0), n, pct(httpFirst, 50), pct(httpFirst, 95),
                pct(sseFirst, 50), pct(sseFirst, 95), pct(sseResult, 50), pct(sseResult, 95)));

        // ② 취소 속도
        for (String[] t : new String[][]{{"8082", "/v1/guide/next", "flux-http"},
                {"8082", "/v1/guide/next/stream", "flux-sse"}, {"8081", "/v1/guide/next", "mvc-http"},
                {"8083", "/v1/guide/next", "hybrid-http"}}) {
            int port = Integer.parseInt(t[0]);
            if (!up(port)) { rep.append("{\"test\":\"cancel\",\"target\":\"").append(t[2]).append("\",\"skipped\":\"server down\"}\n"); continue; }
            List<Long> lat = new ArrayList<>();
            int never = 0;
            for (int i = 0; i < n; i++) {
                long before = num(get(AI), "cancelled");
                long closedAt = request(port, t[1], "cx-" + t[2] + i, 300)[2];
                long seen = -1;
                for (int k = 0; k < 3500 / 2; k++) {          // 3.5초 안에 AI 취소가 안 보이면 「취소 안 됨」
                    String s = get(AI);
                    if (num(s, "cancelled") > before) { seen = num(s, "lastCancelAtMs") - closedAt; break; }
                    Thread.sleep(2);
                }
                if (seen < 0) never++; else lat.add(Math.max(0, seen));
                Thread.sleep(3000);                             // 다음 시도 전에 남은 호출이 끝나게
            }
            rep.append(String.format("{\"at\":\"%s\",\"test\":\"cancel\",\"target\":\"%s\",\"n\":%d,\"cancelSeen\":%d,\"neverCancelled\":%d,"
                            + "\"cancelP50\":%d,\"cancelP95\":%d,\"cancelMax\":%d}%n",
                    LocalDateTime.now().withNano(0), t[2], n, lat.size(), never, pct(lat, 50), pct(lat, 95),
                    lat.isEmpty() ? -1 : Collections.max(lat)));
        }
        System.out.print(rep);
        Files.writeString(Path.of(System.getProperty("out", out)), rep.toString(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /**
     * 소켓으로 POST 를 보내고 [첫 바이트(ms), result 이벤트 또는 응답 끝(ms), 끊은 시각(epoch ms)] 을 돌려줌.
     * closeAfterMs >= 0 이면 그 시간 뒤 소켓을 끊음(취소 흉내).
     */
    static long[] request(int port, String path, String sid, long closeAfterMs) throws Exception {
        String body = "{\"sessionId\":\"" + sid + "\",\"snapshotId\":\"" + sid + "-1\",\"app\":{\"package\":\"com.x\",\"versionCode\":1},"
                + "\"screen\":{\"fingerprint\":\"f\",\"activity\":\"A\",\"elements\":[{\"idx\":0,\"text\":\"뒤로\",\"role\":\"button\"},"
                + "{\"idx\":1,\"text\":\"주문하기\",\"role\":\"button\"}]},\"stuck\":\"NONE\"}";
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String head = "POST " + path + " HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\n"
                + "Accept: " + (path.endsWith("stream") ? "text/event-stream" : "application/json") + "\r\n"
                + "Content-Length: " + b.length + "\r\nConnection: close\r\n\r\n";
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setTcpNoDelay(true);
            OutputStream os = s.getOutputStream();
            long t0 = System.nanoTime();
            os.write(head.getBytes(StandardCharsets.US_ASCII));
            os.write(b);
            os.flush();
            if (closeAfterMs >= 0) {
                Thread.sleep(closeAfterMs);
                long closedAt = System.currentTimeMillis();
                s.close();
                return new long[]{-1, -1, closedAt};
            }
            InputStream in = s.getInputStream();
            byte[] buf = new byte[8192];
            StringBuilder acc = new StringBuilder();
            long first = -1, done = -1;
            int r;
            while ((r = in.read(buf)) > 0) {
                long now = System.nanoTime();
                acc.append(new String(buf, 0, r, StandardCharsets.UTF_8));
                if (first < 0 && acc.indexOf("\r\n\r\n") >= 0) first = (now - t0) / 1_000_000;   // 응답 머리가 도착
                if (path.endsWith("stream")) {
                    if (acc.indexOf("event:thinking") >= 0 && first >= 0 && acc.indexOf("event:result") < 0) first = Math.min(first, (now - t0) / 1_000_000);
                    if (acc.indexOf("event:result") >= 0) { done = (now - t0) / 1_000_000; break; }
                }
            }
            if (done < 0) done = (System.nanoTime() - t0) / 1_000_000;
            return new long[]{first, done, 0};
        }
    }

    static boolean up(int port) {
        try (Socket s = new Socket("127.0.0.1", port)) { return true; } catch (Exception e) { return false; }
    }

    static long pct(List<Long> v, int p) {
        if (v.isEmpty()) return -1;
        List<Long> s = new ArrayList<>(v);
        Collections.sort(s);
        return s.get(Math.max(0, Math.min((int) Math.ceil(p / 100.0 * s.size()) - 1, s.size() - 1)));
    }

    static long num(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        return m.find() ? Long.parseLong(m.group(1)) : 0;
    }

    static String get(String u) throws Exception {
        return CLIENT.send(HttpRequest.newBuilder(URI.create(u)).GET().build(), HttpResponse.BodyHandlers.ofString()).body();
    }
}
