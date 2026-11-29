import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Redis 세션 경합 실험(라이브러리 없이 RESP 를 직접 씀).  실행: java loadgen/RedisBench.java [workers] [opsPerWorker]
 *
 * 상황: 한 어르신 세션에 쓰기가 동시에 몰림(/next 판단 저장 + /feedback 저장 + 늦은 답 처리).
 *  각 「쓰기」 = 세션의 stepCount 를 1 올리고 lastStepId 를 바꿈. 끝나고 stepCount 가 (workers × ops) 와 같아야 정상.
 *   A. 통째 JSON : GET → 자바에서 고침 → SET               (가장 흔한 실수: 서로 덮어써서 「잃어버린 쓰기」)
 *   B. Hash      : HINCRBY stepCount 1 + HSET lastStepId     (필드 단위라 안 잃음. 단 두 필드가 같이 바뀌는 보장은 없음)
 *   C. 버전 비교 : WATCH → GET → MULTI → SET → EXEC, 실패면 다시 (낙관적 잠금: 안 잃음, 대신 재시도 비용)
 */
public class RedisBench {
    public static void main(String[] a) throws Exception {
        int workers = a.length > 0 ? Integer.parseInt(a[0]) : 8;
        int ops = a.length > 1 ? Integer.parseInt(a[1]) : 500;
        StringBuilder out = new StringBuilder();
        for (String mode : new String[]{"json", "hash", "watch"}) {
            try (Resp r = new Resp()) { r.cmd("DEL", "sess:bench"); r.cmd("DEL", "sess:bench:h");
                r.cmd("SET", "sess:bench", "{\"stepCount\":0,\"lastStepId\":\"\"}"); }
            ConcurrentLinkedQueue<Long> lat = new ConcurrentLinkedQueue<>();
            AtomicInteger retries = new AtomicInteger();
            List<Thread> ts = new ArrayList<>();
            long t0 = System.nanoTime();
            for (int w = 0; w < workers; w++) {
                final int wid = w;
                ts.add(Thread.ofPlatform().start(() -> {
                    try (Resp r = new Resp()) {
                        for (int i = 0; i < ops; i++) {
                            long s = System.nanoTime();
                            String step = "st_" + wid + "_" + i;
                            switch (mode) {
                                case "json" -> {
                                    String j = r.cmd("GET", "sess:bench");
                                    int c = Integer.parseInt(j.replaceAll(".*\"stepCount\":(\\d+).*", "$1"));
                                    r.cmd("SET", "sess:bench", "{\"stepCount\":" + (c + 1) + ",\"lastStepId\":\"" + step + "\"}");
                                }
                                case "hash" -> {
                                    r.cmd("HINCRBY", "sess:bench:h", "stepCount", "1");
                                    r.cmd("HSET", "sess:bench:h", "lastStepId", step);
                                }
                                case "watch" -> {
                                    while (true) {
                                        r.cmd("WATCH", "sess:bench");
                                        String j = r.cmd("GET", "sess:bench");
                                        int c = Integer.parseInt(j.replaceAll(".*\"stepCount\":(\\d+).*", "$1"));
                                        r.cmd("MULTI");
                                        r.cmd("SET", "sess:bench", "{\"stepCount\":" + (c + 1) + ",\"lastStepId\":\"" + step + "\"}");
                                        String ex = r.cmd("EXEC");
                                        if (ex != null) break;        // null = 누가 먼저 바꿔서 취소됨 → 다시
                                        retries.incrementAndGet();
                                    }
                                }
                            }
                            lat.add((System.nanoTime() - s) / 1000);
                        }
                    } catch (IOException e) { throw new RuntimeException(e); }
                }));
            }
            for (Thread t : ts) t.join();
            double sec = (System.nanoTime() - t0) / 1e9;
            int finalCount;
            try (Resp r = new Resp()) {
                finalCount = mode.equals("hash") ? Integer.parseInt(r.cmd("HGET", "sess:bench:h", "stepCount"))
                        : Integer.parseInt(r.cmd("GET", "sess:bench").replaceAll(".*\"stepCount\":(\\d+).*", "$1"));
            }
            List<Long> l = new ArrayList<>(lat);
            Collections.sort(l);
            int expected = workers * ops;
            out.append(String.format("{\"at\":\"%s\",\"test\":\"redis\",\"mode\":\"%s\",\"workers\":%d,\"expected\":%d,\"final\":%d,"
                            + "\"lost\":%d,\"retries\":%d,\"opsPerSec\":%.0f,\"p50us\":%d,\"p95us\":%d}%n",
                    LocalDateTime.now().withNano(0), mode, workers, expected, finalCount, expected - finalCount, retries.get(),
                    expected / sec, l.get(l.size() / 2), l.get((int) (l.size() * 0.95))));
        }
        System.out.print(out);
        Files.writeString(Path.of("results/redis.jsonl"), out.toString(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /** 아주 작은 Redis 클라이언트: 명령 보내고 답 하나 읽기(문자열 · 숫자 · null · 배열 → 문자열) */
    static final class Resp implements AutoCloseable {
        final Socket s; final OutputStream o; final InputStream in;
        Resp() throws IOException {
            s = new Socket("127.0.0.1", 6379); s.setTcpNoDelay(true);
            o = s.getOutputStream(); in = new BufferedInputStream(s.getInputStream());
        }
        String cmd(String... args) throws IOException {
            StringBuilder sb = new StringBuilder("*").append(args.length).append("\r\n");
            for (String x : args) { byte[] b = x.getBytes(StandardCharsets.UTF_8); sb.append('$').append(b.length).append("\r\n").append(x).append("\r\n"); }
            o.write(sb.toString().getBytes(StandardCharsets.UTF_8)); o.flush();
            return read();
        }
        String line() throws IOException {
            StringBuilder sb = new StringBuilder(); int c;
            while ((c = in.read()) != '\r') sb.append((char) c);
            in.read(); return sb.toString();
        }
        String read() throws IOException {
            int t = in.read(); String l = line();
            switch (t) {
                case '+', ':' -> { return l; }
                case '-' -> throw new IOException("redis error: " + l);
                case '$' -> { int n = Integer.parseInt(l); if (n < 0) return null; byte[] b = in.readNBytes(n); in.read(); in.read(); return new String(b, StandardCharsets.UTF_8); }
                case '*' -> { int n = Integer.parseInt(l); if (n < 0) return null; StringBuilder sb = new StringBuilder(); for (int i = 0; i < n; i++) sb.append(read()).append(' '); return sb.toString(); }
                default -> throw new IOException("bad resp " + (char) t);
            }
        }
        public void close() throws IOException { s.close(); }
    }
}
