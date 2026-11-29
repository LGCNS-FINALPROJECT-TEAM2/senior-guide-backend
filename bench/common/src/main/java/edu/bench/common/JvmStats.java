package edu.bench.common;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.ThreadMXBean;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 부하 시험 중 0.5초마다 불러서 「스레드 몇 개 · 힙 몇 MB」를 보는 도우미.
 * 주의: 가상 스레드는 ThreadMXBean 숫자에 안 잡힘(운영체제 스레드만 셈). 그래서 가상 스레드 수는 따로 안 셈.
 */
public final class JvmStats {
    private JvmStats() {}
    private static final ThreadMXBean T = ManagementFactory.getThreadMXBean();
    private static final MemoryMXBean M = ManagementFactory.getMemoryMXBean();

    public static Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("threads", T.getThreadCount());          // 지금 살아 있는 OS(플랫폼) 스레드
        m.put("peakThreads", T.getPeakThreadCount());  // reset 뒤 가장 많았던 때
        m.put("heapUsedMb", M.getHeapMemoryUsage().getUsed() / 1_048_576);
        m.put("heapCommittedMb", M.getHeapMemoryUsage().getCommitted() / 1_048_576);
        return m;
    }

    public static void resetPeak() { T.resetPeakThreadCount(); }
}
