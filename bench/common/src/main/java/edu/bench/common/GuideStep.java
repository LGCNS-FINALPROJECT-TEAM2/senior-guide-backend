package edu.bench.common;

/**
 * 서버 → 폰 응답 ② 의 data 부분: 「다음에 누를 칸 하나」.
 * snapshotId 를 그대로 돌려줘서, 폰도 「지금 화면 번호와 같은가」를 한 번 더 볼 수 있게 함(이중 방어).
 */
public record GuideStep(
        String stepId,
        String snapshotId,
        String action,      // TAP / SCROLL / WAIT / ... (실험에선 TAP 만)
        Target target,
        String say,         // 소리로 읽을 말
        String source,      // AI_TEXT 등 어디서 나온 판단인지
        long elapsedMs      // 서버가 이 요청에 쓴 시간
) {
    public record Target(int idx, String label) {}
}
