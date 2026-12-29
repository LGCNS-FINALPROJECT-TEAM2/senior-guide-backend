"""정해진 시간만큼 늦게 답하는 가짜 버튼 판단 AI(5.1.2.2 배민 지연 시험용). 진짜 AI를 부르지 않는다.

POST /ai/v1/pick   정한 시간 뒤 C2 TAP 응답
POST /control      {"delay": 초, "pick": 번호}. 부른 횟수를 0으로 되돌림
GET  /control      {"calls": 부른 횟수}
받은 화면 글자는 저장하거나 찍지 않는다.
"""

import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LOCK = threading.Lock()
STATE = {"delay": 0.0, "pick": 0, "calls": 0}


def tap(pick, delay):
    return {"action": "TAP", "pick": pick, "scroll": None, "say": "표시한 곳을 눌러 주세요", "confidence": 0.95,
            "expect_next": None,
            "meta": {"latency_ms": int(delay * 1000), "input_tokens": 0, "output_tokens": 0,
                     "model": "slow-ai-mock", "prompt_version": "slow-ai-mock"}}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def reply(self, status, body):
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        try:
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        except OSError:
            self.close_connection = True  # 안내 서버가 마감(15초)에 먼저 끊음

    def do_POST(self):
        raw = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        if self.path == "/ai/v1/pick":
            with LOCK:
                STATE["calls"] += 1
                delay, pick = STATE["delay"], STATE["pick"]
            time.sleep(delay)
            self.reply(200, tap(pick, delay))
        elif self.path == "/control":
            want = json.loads(raw)
            with LOCK:
                STATE.update(delay=float(want["delay"]), pick=int(want["pick"]), calls=0)
            self.reply(200, {"calls": 0})
        else:
            self.reply(404, {})

    def do_GET(self):
        if self.path == "/control":
            with LOCK:
                calls = STATE["calls"]
            self.reply(200, {"calls": calls})
        else:
            self.reply(404, {})

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8080), Handler).serve_forever()
