import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 「AI 서비스를 따로 떼면(서버 → AI 서비스 HTTP 한 번 더) 몇 ms 더 드나」.  실행: java loadgen/HopBench.java
 * 가짜 AI 에 지연 0(X-Fake-Delay-Ms: 0)으로 후보 20칸짜리 요청을 보내 왕복 시간만 잼 = JSON 만들기 + HTTP + JSON 읽기.
 * 같은 노트북 안(localhost)이라 네트워크 지연은 거의 0 → 실제 클라우드 같은 구역 안이면 +0.5 ~ 1ms 정도 더(확인 필요).
 */
public class HopBench {
    public static void main(String[] a) throws Exception {
        HttpClient c = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        StringBuilder cand = new StringBuilder();
        String[] t = {"뒤로", "검색", "짜장면", "짬뽕", "탕수육", "볶음밥", "군만두", "콜라", "사이다", "리뷰 1,234",
                "최소주문 12,000원", "배달팁 2,000원", "찜", "공유", "메뉴", "정보", "리뷰", "장바구니 담기", "주문하기", "홈"};
        for (int i = 0; i < t.length; i++) cand.append(i > 0 ? "," : "").append("{\"idx\":").append(i).append(",\"text\":\"").append(t[i]).append("\"}");
        String body = "{\"sessionId\":\"hop\",\"snapshotId\":\"s1\",\"goal\":\"배민에서 짜장면 주문\",\"candidates\":[" + cand + "]}";
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:9100/ai/v1/pick"))
                .header("Content-Type", "application/json").header("X-Fake-Delay-Ms", "0")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();

        for (int i = 0; i < 3000; i++) c.send(req, HttpResponse.BodyHandlers.ofString());   // 예열
        List<Long> seq = new ArrayList<>();
        for (int i = 0; i < 3000; i++) {
            long t0 = System.nanoTime();
            c.send(req, HttpResponse.BodyHandlers.ofString());
            seq.add((System.nanoTime() - t0) / 1000);   // 마이크로초
        }
        // 동시 50 (다른 요청들과 섞여 있을 때)
        ConcurrentLinkedQueue<Long> par = new ConcurrentLinkedQueue<>();
        List<Thread> ts = new ArrayList<>();
        for (int u = 0; u < 50; u++) ts.add(Thread.ofVirtual().start(() -> {
            for (int i = 0; i < 200; i++) {
                try {
                    long t0 = System.nanoTime();
                    c.send(req, HttpResponse.BodyHandlers.ofString());
                    par.add((System.nanoTime() - t0) / 1000);
                } catch (Exception ignored) {}
            }
        }));
        for (Thread th : ts) th.join();
        String line = String.format("{\"at\":\"%s\",\"test\":\"hop\",\"bodyBytes\":%d,\"seqN\":%d,\"seqP50us\":%d,\"seqP99us\":%d,"
                        + "\"par50N\":%d,\"par50P50us\":%d,\"par50P99us\":%d}",
                LocalDateTime.now().withNano(0), body.getBytes().length, seq.size(), pct(seq, 50), pct(seq, 99),
                par.size(), pct(new ArrayList<>(par), 50), pct(new ArrayList<>(par), 99));
        System.out.println(line);
        Files.writeString(Path.of("results/hop.jsonl"), line + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    static long pct(List<Long> v, int p) {
        List<Long> s = new ArrayList<>(v);
        Collections.sort(s);
        return s.isEmpty() ? -1 : s.get(Math.max(0, Math.min((int) Math.ceil(p / 100.0 * s.size()) - 1, s.size() - 1)));
    }
}
