package edu.bench.flux;

import edu.bench.common.JvmStats;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** 측정용 창구(진짜 서버엔 없음) */
@RestController
public class BenchController {
    @GetMapping("/bench/stats") public Map<String, Object> stats() { return JvmStats.snapshot(); }
    @PostMapping("/bench/reset") public Map<String, Object> reset() { JvmStats.resetPeak(); return JvmStats.snapshot(); }
}
