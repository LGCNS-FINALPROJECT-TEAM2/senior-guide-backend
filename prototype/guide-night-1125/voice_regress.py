"""폰 「말하기」 → 길잡이 연결(11/28 우석 A안) 폰 없는 시험: python voice_regress.py
가짜 adb가 시험 앱 logcat(LIVE 줄)을 흉내 냄. 실제 폰 확인은 GUIDE_HUMAN=1 GUIDE_VOICE=phone 으로 사람이 말해 봐야 함"""
import builtins, os, sys, time

os.environ.setdefault("GUIDE_VOICE", "off")
import phone

LOG = []          # 가짜 logcat 버퍼(줄 목록)
ADD_AFTER = []    # (몇 번째 읽기 뒤, 줄) — 기다리는 동안 새 말이 들어오는 흉내
READS = [0]


def fake_adb(*a, **k):
    if a[:1] == ("logcat",) and "-c" in a:
        LOG.clear(); return ""
    if a[:1] == ("logcat",):
        READS[0] += 1
        for n, line in list(ADD_AFTER):
            if READS[0] >= n:
                LOG.append(line); ADD_AFTER.remove((n, line))
        return "\n".join(LOG)
    return ""


phone.adb = fake_adb
phone._touch_start = lambda: None
ok = fail = 0


def check(name, cond):
    global ok, fail
    if cond:
        ok += 1
    else:
        fail += 1; print("  ✗", name)


def reset():
    LOG.clear(); ADD_AFTER.clear(); READS[0] = 0
    phone.SAID.clear(); phone._SEEN_LIVE.clear(); phone._SAID_N[0] = 0


L = "11-28 07:10:0%d.123  1234  1234 I GUIDE   : LIVE|%s|%d|%s"

# 1. 줄 읽기 · 같은 줄 한 번만 · 오류 줄
reset()
LOG += [L % (1, "default", 1800, "서울역 가는 기차 표 두 장"), L % (2, "default", 900, "ERR 7")]
phone._harvest_clicks("\n".join(LOG)); phone._harvest_clicks("\n".join(LOG))
check("두 줄만 모임(같은 줄 두 번 읽어도)", len(phone.SAID) == 2)
check("글자", phone.SAID[0]["text"] == "서울역 가는 기차 표 두 장" and phone.SAID[0]["ms"] == 1800)
check("오류 줄은 text 비고 err", phone.SAID[1]["text"] == "" and phone.SAID[1]["err"] == "ERR 7")
check("CLICK · TOUCH 처리 안 깨짐", isinstance(phone.CLICKS, list))

# 2. said_mark: 이미 있던 말은 새 대답이 아님
reset()
LOG.append(L % (3, "default", 1000, "옛날 말"))
t0 = phone.said_mark()
check("옛 말은 안 잡힘", phone.wait_said(t0) is None)
ADD_AFTER.append((READS[0] + 2, L % (4, "default", 1200, "네")))
s = phone.wait_said(t0, timeout=3)
check("기다리는 동안 들어온 말 잡힘", s is not None and s["text"] == "네")

# 3. dump가 logcat을 지워도 그 전에 거둔 말은 남음
reset()
t0 = phone.said_mark()
LOG.append(L % (5, "default", 1500, "부산"))
phone._harvest_clicks(fake_adb("logcat", "-d", "-s", "GUIDE")); fake_adb("logcat", "-c")
check("지운 뒤에도 남음", phone.wait_said(t0) is not None)

# 4. ask(): 기본 끔이면 input()과 같음
import guide_live as GL
reset()
builtins_input = builtins.input
builtins.input = lambda p="": "  키보드 대답 "
GL.VOICE = "off"
check("끔 → input 그대로", GL.ask("> ") == "키보드 대답")

# 5. ask(): phone이면 폰 말, 오류 뒤 다시 기다림
GL.VOICE = "phone"; GL.VOICE_WAIT = 5
GL._vlog = lambda *a: None
sys.modules.pop("msvcrt", None)
import msvcrt as _m  # 윈도 전용. 시험에선 키보드 안 눌린 것으로
_m_kbhit = _m.kbhit; _m.kbhit = lambda: False
reset()
ADD_AFTER += [(2, L % (6, "default", 800, "ERR 7")), (4, L % (7, "default", 1300, "두 명"))]
t = time.time(); ans = GL.ask("  대답> ")
check("오류 건너뛰고 「두 명」", ans == "두 명")
check("빨리 끝남(2초 안)", time.time() - t < 2)

# 6. 시간 넘으면 빈 대답
reset(); GL.VOICE_WAIT = 0.6
check("시간 넘으면 빈 대답", GL.ask("  대답> ") == "")

_m.kbhit = _m_kbhit; builtins.input = builtins_input
print(f"voice_regress: {ok}/{ok + fail}")
sys.exit(1 if fail else 0)
