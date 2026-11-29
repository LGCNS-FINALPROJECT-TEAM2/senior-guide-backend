"""
밤 작업용 폰 도구 (11/25). 읽기 + '되돌릴 수 있는 누르기'만.

python -I phone.py shot <앱> <이름>            화면 저장(xml · txt · png) + 글자 요약 출력
python -I phone.py tap  <앱> "<글자>" [--card]  글자로 찾아 안전 검사 후 누름
python -I phone.py xy   <앱> <x> <y> "<이유>"   좌표 누름(그 자리 노드를 같은 안전 검사)
python -I phone.py back <앱> / scroll <앱> up|down / launch <앱> / home

안전 규칙 (우석님과 정함)
- 금지 단어가 버튼 자신 또는 안쪽 글자에 있으면 안 누름
- 버튼 안에 금액(○○원)이 있으면 안 누름 (--card: 목록의 큰 가게·상품 카드만 예외)
- 글자 없는 버튼은 안 누름
- 누르기 직전에 다시 읽어서 화면이 바뀌었으면 안 누름
- 허용 앱 밖(카톡 · 시스템 권한 창 등)이면 안 누름
- PHONE_UNTIL 시각 이후 누르지 않음 (밤 작업 땐 06:30)
- 밀기 · 뒤로 가기도 허용 앱 화면에서만 (safe_input)
"""
import datetime, hashlib, json, os, re, subprocess, sys, time

sys.stdout.reconfigure(encoding="utf-8")
BASE = os.path.dirname(os.path.abspath(__file__))
ADB = os.environ.get("ADB", "adb")  # adb 실행 파일 경로
DEV = os.environ.get("PHONE_DEV", "")  # 폰 주소(adb devices에 보이는 이름 또는 IP:포트). 폰 없이 도는 시험은 안 씀
LOG = os.path.join(BASE, "taplog.jsonl")
# 누르기 마감 시각: 밤 작업용이던 06:30 고정을 환경 변수로 (11/25 검수: 고정값이면 오늘부터 모든 누르기가 막힘)
#   PHONE_UNTIL="2026-11-25 18:00" 처럼 주면 그 시각 이후 안 누름. 없으면 시각 제한 없음
END = datetime.datetime.strptime(os.environ["PHONE_UNTIL"], "%Y-%m-%d %H:%M") if os.environ.get("PHONE_UNTIL") else None

APPS = {
    "korail": "com.korail.talk", "baemin": "com.sampleapp", "eats": "com.coupang.mobile.eats",
    "coupang": "com.coupang.mobile", "youtube": "com.google.android.youtube",
    "nmap": "com.nhn.android.nmap", "kakaomap": "net.daum.android.map", "bustago": "com.ebcard.bustago", "yogiyo": "com.fineapp.yogiyo",
}
ALLOWED_PKG = set(APPS.values())

BANNED = ["결제", "구매", "주문", "담기", "장바구니", "예매", "무료체험", "시작하기", "가입", "구독",
          "와우", "쿠폰", "로그인", "인증", "동의", "허용", "전송", "보내기", "송금", "충전", "호출",
          "선물", "좋아요", "댓글", "공유", "신고", "삭제", "탈퇴", "로그아웃", "설정", "집", "즐겨찾기",
          "저장", "알림 받기", "출발지로", "현위치", "내 위치", "리뷰 쓰기", "업데이트", "설치", "다운로드"]
# 카드(목록의 가게·상품)는 설명 글에 '최소주문 · 원'이 흔해서 강한 단어만 막음
#   11/25 검수: 큰 버튼도 이 목록을 써서 「예매」 · 「보내기」 · 「송금」 · 「호출」 · 「충전」만 적힌 큰 버튼이 통과했음 → 행동 동사 추가
BANNED_CARD = ["결제", "구매하기", "바로구매", "담기", "예매", "가입", "무료체험", "시작하기",
               "구독", "동의", "허용", "로그인", "장바구니", "주문하기", "선물하기",
               "전송", "보내기", "송금", "충전", "호출", "인증"]
OK_EXACT = {"동의하지 않음", "미동의", "닫기", "다음에", "오늘 그만 보기", "오늘은 그만 보기", "오늘 하루 보지 않기", "나중에", "다시 보지 않기",
            "취소", "건너뛰기"}
PRICE = re.compile(r"\d[\d,]*\s*원")


def adb(*a, binary=False, timeout=20):
    if not DEV:
        sys.exit("PHONE_DEV 환경 변수가 없어요(폰을 쓰는 도구만 필요)")
    r = subprocess.run([ADB, "-s", DEV, *a], capture_output=True, timeout=timeout)
    return r.stdout if binary else r.stdout.decode("utf-8", "replace")


def focus():
    for line in adb("shell", "dumpsys", "window").splitlines():
        if "mCurrentFocus" in line:
            m = re.search(r"u0 ([\w.]+)/", line)
            return m.group(1) if m else line.strip()
    return "?"


def dump():
    # 배너가 계속 도는 화면은 uiautomator가 「could not get idle state」로 실패하고 옛 파일이 남음(11/25 배민 음식배달)
    # → 지우고 다시 시도, 그래도 실패하면 빈 화면으로(옛 화면을 읽지 않게). 실제 앱은 접근성 서비스라 이 한계 없음
    x = ""
    for _ in range(3):
        adb("shell", "rm", "-f", "/sdcard/n.xml")
        out = adb("shell", "uiautomator", "dump", "/sdcard/n.xml")
        x = adb("shell", "cat", "/sdcard/n.xml")
        if "ERROR" not in out and "<hierarchy" in x:
            break
        x = ""; time.sleep(1)
    nodes = []
    for s in re.findall(r"<node [^>]*>", x):
        g = lambda k: (re.search(" " + k + r'="([^"]*)"', s) or [None, ""])[1]
        b = list(map(int, re.findall(r"\d+", g("bounds"))))
        if len(b) != 4:
            continue
        nodes.append(dict(text=g("text").replace("&#10;", " ").replace("&amp;", "&"),
                          desc=g("content-desc").replace("&#10;", " "), click=g("clickable") == "true",
                          pkg=g("package"), rid=g("resource-id"), b=b,
                          edit=g("class").endswith("EditText"), password=g("password") == "true", sel=g("selected") == "true"))
    return x, nodes


CLICKS = []   # 사람이 실제로 누른 칸(시험 앱 CLICK 로그) — dump_fast가 logcat을 지우기 전에 모아 둠 (11/25 밤)
_SEEN_CLICK = set()


LAST_TOUCH = [0.0]   # 사람이 화면을 마지막으로 만진 PC 시각(시험 앱 TOUCH 로그, 받은 시각 기준) — 11/25 밤
_SEEN_TOUCH = set()


_SAID_N = [0]  # 받은 말 차례 번호(윈도 시계는 15ms 단위라 시각 대신 번호로 「이 뒤에 온 말」을 가림)
SAID = []   # 폰 「말하기」 받아쓰기 결과(시험 앱 LIVE 로그) — dump가 logcat을 지우기 전에 모아 둠 (11/28 우석 A안)
_SEEN_LIVE = set()


def _harvest_said(l):
    """LIVE|엔진|걸린ms|글자 (또는 ERR 코드) 한 줄 → SAID. 같은 줄은 한 번만(logcat 줄 앞 시각이 열쇠)"""
    key = l.strip()
    if key in _SEEN_LIVE:
        return
    _SEEN_LIVE.add(key)
    p = l.split("LIVE|", 1)[1].split("|", 2)
    if len(p) < 3:
        return
    txt = p[2].strip()
    err = txt.startswith("ERR")
    try:
        ms = int(p[1])
    except ValueError:
        ms = -1
    _SAID_N[0] += 1
    SAID.append(dict(n=_SAID_N[0], t=time.time(), eng=p[0], ms=ms, text="" if err else txt, err=txt if err else ""))
    del SAID[:-20]


def said_since(mark):
    """said_mark()가 돌려준 표시 뒤에 받은 말"""
    return [s for s in SAID if s["n"] > mark]


def said_mark():
    """지금까지 로그에 있던 말을 먼저 거둬 들인 뒤 표시(차례 번호)를 돌려줌 → 이 뒤에 받은 말만 새 대답으로 봄(옛 말 섞임 방지)"""
    _harvest_clicks(adb("logcat", "-d", "-s", "GUIDE"))
    return _SAID_N[0]


def wait_said(t0, timeout=0.0):
    """표시 t0(said_mark) 뒤 첫 받아쓰기 결과를 한 번(timeout=0) 또는 timeout초 동안 기다림. 없으면 None. logcat은 지우지 않음"""
    end = time.time() + timeout
    while True:
        _harvest_clicks(adb("logcat", "-d", "-s", "GUIDE"))
        got = said_since(t0)
        if got or time.time() >= end:
            return got[0] if got else None
        time.sleep(0.3)


def _harvest_clicks(out):
    for l in out.splitlines():
        if "LIVE|" in l:
            _harvest_said(l)
            continue
        if "TOUCH|" in l:
            ts = l.split("TOUCH|", 1)[1].strip()
            if ts not in _SEEN_TOUCH:
                _SEEN_TOUCH.add(ts); LAST_TOUCH[0] = time.time()
            continue
        if "CLICK|" not in l:
            continue
        parts = l.split("CLICK|", 1)[1].split("|", 3)
        if len(parts) < 4 or parts[0] in _SEEN_CLICK:
            continue
        _SEEN_CLICK.add(parts[0])
        try:
            bb = list(map(int, parts[2].split(",")))
        except ValueError:
            bb = None
        CLICKS.append(dict(t=int(parts[0]) / 1000, pkg=parts[1], b=bb, label=parts[3].strip()))
        LAST_TOUCH[0] = time.time()
    del CLICKS[:-20]


def clicks_since(t):
    """t(PC 시각) 뒤에 누른 칸. 폰 · PC 시계 차이가 있을 수 있어 2초 여유"""
    _touch_start()
    return [c for c in CLICKS if c["t"] >= t - 2]


# 11/27 낮 ③ 폰 입력: 코레일(Jetpack Compose)은 손가락으로 눌러도 TYPE_VIEW_CLICKED를 안 보냄(폰 시험: 「인원」 누름 → 이벤트 64개 중 클릭 0)
#   → 시험 앱 CLICK 로그만으로는 누른 칸을 거의 모름(기록 244개 중 2개). 시제품(ADB 연결)에서는 터치 화면 원본 좌표(getevent)를 읽어
#   「누르기 직전 화면」의 가장 작은 누를 칸에 맞춰 CLICKS에 넣음(src=touch). 실제 앱(ADB 없음)에서는 못 쓰는 방법 → 결과_1127.md 참고
#   끄기: PHONE_TOUCH=0. 도구가 대신 누른 것(tap_node)은 src=auto로 바로 넣음(input tap은 getevent에 안 잡힘)
SCREENS = []          # [(PC 시각, nodes)] dump_fast가 읽은 최근 화면(누른 점 → 칸 맞추기용)
_TOUCH = dict(proc=None, dev=None, mx=4095, my=4095, w=1080, h=2400)


def _node_at(x, y, t):
    """t 직전에 읽은 화면에서 (x, y)를 감싼 가장 작은 누를 칸(없으면 글자 칸). 우리 앱 · 시스템 창은 뺌"""
    prev = [ns for (ts, ns) in SCREENS if ts <= t] or [ns for (_, ns) in SCREENS[:1]]
    if not prev:
        return None
    ns = prev[-1]
    hit = [n for n in ns if n["b"][0] <= x <= n["b"][2] and n["b"][1] <= y <= n["b"][3] and (n["click"] or label(n))]  # 글자도 없고 못 누르는 큰 틀은 뺌
    hit.sort(key=lambda n: (not n["click"], (n["b"][2] - n["b"][0]) * (n["b"][3] - n["b"][1])))
    return hit[0] if hit else None


def _add_click(t, x, y, src, node=None):
    n = node or _node_at(x, y, t)
    CLICKS.append(dict(t=t, pkg=(n or {}).get("pkg", ""), b=list(n["b"]) if n else [x, y, x, y],
                       label=label(n) if n else "", xy=[x, y], src=src))
    LAST_TOUCH[0] = time.time()
    del CLICKS[:-20]


def _fill_late(t_read, nodes):
    """11/27 ③: 누르기 직전 화면에 그 자리 칸이 없던 누름(뜬 창 · 바텀 시트가 막 열리는 중, 폰 시험 4번)은
    누른 뒤 0.6초 안에 읽기 시작한 화면에서 한 번 더 찾음. 그 사이 화면이 넘어갔을 수 있어 src=touch_late로 따로 표시"""
    for c in CLICKS:
        if c.get("src") == "touch" and not c["label"] and c.get("xy") and 0 < t_read - c["t"] <= 0.6:
            hit = [n for n in nodes if n["b"][0] <= c["xy"][0] <= n["b"][2] and n["b"][1] <= c["xy"][1] <= n["b"][3] and (n["click"] or label(n))]
            hit.sort(key=lambda n: (not n["click"], (n["b"][2] - n["b"][0]) * (n["b"][3] - n["b"][1])))
            if hit:
                c.update(pkg=hit[0]["pkg"], b=list(hit[0]["b"]), label=label(hit[0]), src="touch_late")


def _touch_reader(proc):
    st = dict(down=None, x=None, y=None, x0=None, y0=None)
    for raw in iter(proc.stdout.readline, b""):
        l = raw.decode("utf-8", "replace").split()
        if len(l) < 3:
            continue
        k, v = l[-2], l[-1]
        if k == "ABS_MT_POSITION_X":
            st["x"] = int(v, 16) * _TOUCH["w"] // (_TOUCH["mx"] + 1)
        elif k == "ABS_MT_POSITION_Y":
            st["y"] = int(v, 16) * _TOUCH["h"] // (_TOUCH["my"] + 1)
        elif k == "BTN_TOUCH" and v == "DOWN":
            # 11/27 밤 ③: 이 폰(삼성)은 새 터치 좌표가 DOWN 뒤에 옴 → 전에는 앞 터치의 끝점을 시작점으로 써서
            #   보통 누름이 다 「밀기」로 빠졌음(폰 기록 17:33). DOWN이 든 묶음이 끝나는 SYN_REPORT에서 시작점을 잡음(좌표가 앞 · 뒤 어느 쪽에 와도 됨)
            st.update(down=time.time(), x0=None, y0=None, pend=True)
        elif k == "SYN_REPORT" and st.get("pend"):
            st.update(x0=st["x"], y0=st["y"], pend=False)
        elif k == "BTN_TOUCH" and v == "UP" and st["down"]:
            t0, x, y = st["down"], st["x"], st["y"]
            x0 = st["x0"] if st["x0"] is not None else x  # 같은 자리를 또 누르면 좌표가 다시 안 올 수 있음
            y0 = st["y0"] if st["y0"] is not None else y
            st.update(down=None, x0=None, y0=None)
            if None in (x0, y0, x, y):
                continue
            LAST_TOUCH[0] = time.time()
            if abs(x - x0) < 60 and abs(y - y0) < 60 and time.time() - t0 < 1.0:  # 짧게 · 거의 안 움직임 = 누름(밀기는 뺌)
                _add_click(t0, x0, y0, "touch")
                _tlog("누름", (x0, y0), "→", CLICKS[-1]["label"][:12], "화면 수", len(SCREENS))
            else:
                _tlog("밀기/길게", (x0, y0), "→", (x, y), round(time.time() - t0, 2))
    _tlog("reader 출력 끝(EOF)")


def _tlog(*a):
    """11/27 ③: 터치 읽기 진단(PHONE_TOUCH_LOG=파일 경로일 때만). 좌표 · 칸 이름만, 화면 글자 원문 없음"""
    f = os.environ.get("PHONE_TOUCH_LOG")
    if f:
        with open(f, "a", encoding="utf-8") as fh:
            fh.write(time.strftime("%H:%M:%S ") + " ".join(map(str, a)) + "\n")


def _touch_start():
    p = _TOUCH["proc"]
    if p and p.poll() is not None:  # 11/27 ③: getevent가 중간에 끝났으면(연결 끊김 등) 다시 켬
        _tlog("reader 끝남 rc=", p.returncode, "→ 다시 켬")
        _TOUCH["proc"] = None
    if _TOUCH["proc"] is not None or os.environ.get("PHONE_TOUCH", "1") == "0" or not DEV:
        return
    _TOUCH["proc"] = False  # 한 번만 시도
    try:
        info = adb("shell", "getevent", "-pl", timeout=10)
        dev = None
        for blk in info.split("add device")[1:]:
            if "ABS_MT_POSITION_X" in blk and "touchscreen" in blk:
                dev = re.search(r"(/dev/input/event\d+)", blk).group(1)
                mx = re.search(r"ABS_MT_POSITION_X\s*:.*?max (\d+)", blk); my = re.search(r"ABS_MT_POSITION_Y\s*:.*?max (\d+)", blk)
                _TOUCH.update(mx=int(mx.group(1)), my=int(my.group(1)))
                break
        m = re.search(r"(\d+)x(\d+)", adb("shell", "wm", "size"))
        if m:
            _TOUCH.update(w=int(m.group(1)), h=int(m.group(2)))
        if not dev:
            print("  (터치 좌표 못 읽음: 터치 화면 장치 없음)"); return
        import threading
        # -tt: 폰 쪽을 터미널로 → 줄마다 바로 보냄(없으면 모아서 보내 누름이 늦게 · 덜 옴, 11/27 폰 시험)
        p = subprocess.Popen([ADB, "-s", DEV, "shell", "-tt", "getevent", "-l", dev], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, stdin=subprocess.DEVNULL)
        _TOUCH.update(proc=p, dev=dev)
        _tlog("reader 시작", dev, _TOUCH)
        threading.Thread(target=_touch_reader, args=(p,), daemon=True).start()
    except Exception as e:
        print("  (터치 좌표 못 읽음:", e, ")")


BLOCKED = [None]  # 마지막 BLOCK 이유(없으면 None)


def _blocked(line):
    """11/27 아침 RQ-43 시제품: 앱이 민감 화면이라 글자를 안 보냄(BLOCK|이유|앱|줄 수).
    글자 대신 「비밀번호 칸」 하나짜리 화면을 돌려줌 → 기존 울타리(capture_block_reason → STOP 「여기는 직접 해 주세요」)가
    캡처 · AI 전에 멈춤. 이유는 BLOCKED[0]에"""
    why, pkg = (line.split("|") + ["", ""])[:2]
    if BLOCKED[0] != why:
        print(f"  ⛔ 폰이 민감 화면으로 막음: {why} ({pkg}) → 글자 안 받음")
    BLOCKED[0] = why
    return "", [dict(text=f"(민감 화면 · 폰에서 막음: {why})", desc="", click=False, pkg=pkg, rid="", cls="", b=[0, 0, 1, 1],
                     edit=False, password=True, sel=None)]


def dump_fast(timeout=3.0):
    """길잡이 앱(접근성 서비스)이 바로 읽은 화면: DUMP2 → logcat. uiautomator보다 빠르고 움직이는 화면에서도 됨 (11/25 직접 시험: 2.5 ~ 10초 → 1초 안쪽)
    한 줄 = 글자 있는 칸, 좌표는 그 칸을 감싼 「누를 수 있는 칸」 좌표(앱 쪽 구현 그대로)
    11/25 밤: 새 시험 앱은 DUMP3(resource-id · 클래스 포함), 옛 앱은 DUMP2 그대로 읽음. 지우기 전에 CLICK 로그를 모음"""
    _touch_start()  # 11/27 ③: 터치 좌표 읽기(처음 한 번 켬)
    _harvest_clicks(adb("logcat", "-d", "-s", "GUIDE"))
    adb("logcat", "-c")
    adb("shell", "am broadcast -a com.edu.guide.DUMP2 -p com.edu.guide")
    t0 = time.time(); lines = []; v4l = []
    while time.time() - t0 < timeout:
        out = adb("logcat", "-d", "-s", "GUIDE")
        _harvest_clicks(out)
        lines = [l.split("|", 1)[1] for l in out.splitlines() if "DUMP2|" in l or "DUMP3|" in l]
        v4l = [l.split("DUMP4|", 1)[1] for l in out.splitlines() if "DUMP4|" in l]  # 11/27 새 시험 앱: 선택됨까지
        v5l = [l.split("DUMP5|", 1)[1] for l in out.splitlines() if "DUMP5|" in l]  # 11/27: + 비밀번호 칸 여부
        blk = [l.split("BLOCK|", 1)[1].strip() for l in out.splitlines() if "BLOCK|" in l]  # 11/27 아침: 앱 BLOCK 모드(기본 꺼짐)
        if blk and any(x.strip() == "end" for x in lines):
            return _blocked(blk[-1])
        if v5l or v4l:
            lines = (v5l or v4l) + [x for x in lines if x.strip() == "end"]
        if lines and lines[-1].strip() == "end":
            break
        time.sleep(0.15)
    nodes = []
    for l in lines:
        if l.strip() == "end":
            continue
        v5 = bool(v5l) and l.count("|") >= 8 and l.split("|")[6] in ("true", "false") and l.split("|")[7] in ("true", "false")
        v4 = not v5 and bool(v4l) and l.count("|") >= 7 and l.split("|")[6] in ("true", "false")
        v3 = not v5 and not v4 and l.count("|") >= 6
        parts = l.split("|", 8 if v5 else 7 if v4 else 6 if v3 else 4)
        sel = None  # None = 옛 시험 앱이라 모름
        pwd = False  # DUMP4 이하는 비밀번호 칸 정보가 없음(11/27 명세 §10)
        if v5:
            pkg, click, edit, b, rid, cls, sel, pwd, text = parts; sel = sel == "true"; pwd = pwd == "true"
        elif v4:
            pkg, click, edit, b, rid, cls, sel, text = parts; sel = sel == "true"
        elif v3:
            pkg, click, edit, b, rid, cls, text = parts
        else:
            pkg, click, edit, b, text = parts; rid = cls = ""
        try:
            bb = list(map(int, b.split(",")))
        except ValueError:
            continue
        nodes.append(dict(text=text.strip(), desc="", click=click == "true", pkg=pkg, rid=rid, cls=cls, b=bb, edit=edit == "true", password=pwd, sel=sel))
    if any(n["pkg"] in ALLOWED_PKG for n in nodes):  # 삼성 Edge 패널 같은 다른 창 글자는 빼기
        nodes = [n for n in nodes if n["pkg"] in ALLOWED_PKG]
    if nodes and OCR_FILL and not any(n["password"] for n in nodes):  # 11/27 밤 ③: 기본 끔. 비밀번호 칸 있는 화면은 OCR 안 함
        nodes = ocr_fill(nodes, ocr_read()[0])
    if nodes:
        BLOCKED[0] = None
        SCREENS.append((t0, nodes)); del SCREENS[:-8]  # 11/27 ③: 누른 점 → 칸 맞추기용(읽기 시작 시각 기준)
        _fill_late(t0, nodes)
    return "", nodes


def label(n):
    return (n["text"] or n["desc"]).strip()


def inside(o, i):
    return o[0] <= i[0] and o[1] <= i[1] and i[2] <= o[2] and i[3] <= o[3]


def all_text(btn, nodes):
    return " ".join(label(n) for n in nodes if label(n) and inside(btn["b"], n["b"]))


def clickable_for(n, nodes):
    if n["click"]:
        return n
    best = None
    for m in nodes:
        if m["click"] and inside(m["b"], n["b"]):
            if best is None or (m["b"][2] - m["b"][0]) * (m["b"][3] - m["b"][1]) < \
                    (best["b"][2] - best["b"][0]) * (best["b"][3] - best["b"][1]):
                best = m
    return best


def sig(nodes):
    # 숫자는 지움: 타임세일 남은 시간 · 시계처럼 초마다 바뀌는 글자 때문에 같은 화면이 다른 화면으로 보임(배민 01:53 발견)
    return hashlib.md5(json.dumps([(re.sub(r"\d", "#", label(n)), n["b"]) for n in nodes if label(n)], ensure_ascii=False)
                       .encode()).hexdigest()


def check(btn, nodes, card=False):
    if END and datetime.datetime.now() >= END:
        return f"{END:%H:%M} 지남"
    if btn["pkg"] not in ALLOWED_PKG:
        return f"허용 앱 아님({btn['pkg']})"
    if btn["edit"]:
        return "입력칸(글자 입력 안 함)"
    t = all_text(btn, nodes)
    if not t.strip():
        return "글자 없는 버튼"
    if t.strip() in OK_EXACT:
        return None
    for w in (BANNED_CARD if card else BANNED):
        if w in t:
            return f"금지 단어 '{w}'"
    if card:
        w, h = btn["b"][2] - btn["b"][0], btn["b"][3] - btn["b"][1]
        if w < 300 or h < 150:
            return "카드라기엔 작음"
    elif PRICE.search(t):
        return "금액 들어 있음"
    return None


def safe_input(app, kind, *args, target=""):
    """밀기 · 뒤로 가기도 허용 앱 화면에서만 (11/25 검수: guide_live · guide_unknown이 adb로 바로 밀어서 이 검사를 건너뜀)"""
    pkg = focus()
    if pkg not in ALLOWED_PKG:
        log(app=app, action="REFUSE", target=f"{kind} {target}"[:80], why=f"허용 앱 아님({pkg})")
        print(f"안 함({kind}): 허용 앱 아님", pkg)
        return False
    if END and datetime.datetime.now() >= END:
        print(f"안 함({kind}): 마감 시각 지남"); return False
    if kind == "SWIPE":
        adb("shell", "input", "swipe", *map(str, args))
    elif kind == "BACK":
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
    log(app=app, action=kind, target=target[:40])
    return True


def log(**k):
    k["time"] = datetime.datetime.now().strftime("%H:%M:%S")
    with open(LOG, "a", encoding="utf-8") as f:
        f.write(json.dumps(k, ensure_ascii=False) + "\n")


def tap_node(app, btn, nodes, reason, card=False):
    why = check(btn, nodes, card)
    if why:
        log(app=app, action="REFUSE", target=all_text(btn, nodes)[:80], why=why, reason=reason)
        print("안 누름:", why)
        return False
    # 화면 확인 = 누를 수 있는 칸들의 위치 + 누를 버튼 안 글자가 그대로인가
    # (전체 글자 비교는 타임세일 시계 · 회전 추천 문구 때문에 매번 다름 — 배민 · 쿠팡이츠 02:02 발견)
    # 화면 확인 = 누를 칸 글자(숫자 뺌)가 그대로 + 누름 칸 구조가 90% 이상 겹침 (02:59: 배민 홈은 가만히 둬도 구조가 2가지로 흔들림)
    def grid(ns):
        return {tuple(round(v / 40) for v in n["b"]) for n in ns if n["click"]}
    def same(a, b, btn):
        ga, gb = grid(a), grid(b)
        jac = len(ga & gb) / max(1, len(ga | gb))
        hit = [m for m in b if m["click"] and tuple(round(v / 40) for v in m["b"]) == tuple(round(v / 40) for v in btn["b"])]
        txt_ok = any(re.sub(r"\d", "#", all_text(m, b)) == re.sub(r"\d", "#", all_text(btn, a)) for m in hit)
        return jac >= 0.9 and txt_ok, round(jac, 2)
    _, again = dump()
    ok_same, jac = same(nodes, again, btn)
    if not ok_same:
        log(app=app, action="REFUSE", target=all_text(btn, nodes)[:80], why=f"화면 바뀜(겹침 {jac})", reason=reason)
        print("안 누름: 누르기 직전 화면이 바뀜")
        return False
    x, y = (btn["b"][0] + btn["b"][2]) // 2, (btn["b"][1] + btn["b"][3]) // 2
    t_tap = time.time()
    adb("shell", "input", "tap", str(x), str(y))
    _add_click(t_tap, x, y, "auto", node=btn)  # 11/27 ③: input tap은 getevent에 안 잡혀서 도구가 누른 칸은 바로 기록
    log(app=app, action="TAP", target=all_text(btn, nodes)[:80], xy=[x, y], reason=reason)
    print(f"누름: '{all_text(btn, nodes)[:60]}' ({x},{y})")
    time.sleep(2.5)
    return True


def shot(app, name):
    d = os.path.join(BASE, app)
    os.makedirs(d, exist_ok=True)
    x, nodes = dump()
    open(os.path.join(d, name + ".xml"), "w", encoding="utf-8").write(x)
    open(os.path.join(d, name + ".png"), "wb").write(adb("exec-out", "screencap", "-p", binary=True))
    f = focus()
    lines = [f"focus {f} | nodes {len(nodes)} | text {sum(1 for n in nodes if label(n))}"]
    for n in nodes:
        if label(n) or n["click"]:
            lines.append(f"{'C' if n['click'] else ' '} {label(n)[:90]!r} {n['b']}" + (" [EDIT]" if n["edit"] else ""))
    open(os.path.join(d, name + ".txt"), "w", encoding="utf-8").write("\n".join(lines))
    print("\n".join(lines[:120]))


# ---- 11/27 밤(③ 폰 지문·OCR): 접근성 글자가 없는 칸을 폰 안 OCR 글자로 채우기 (기본 끔) ----
# PHONE_OCR=on 이면 dump_fast가 화면을 읽은 뒤 시험 앱에 OCR을 시켜(사진은 폰 밖으로 안 나감),
# 접근성 글자와 겹치지 않는 OCR 줄만 새 칸(cls="OCR", ocr=True)으로 붙임. 예: 코레일 열차 목록 줄(접근성 글자 없음)
OCR_FILL = os.environ.get("PHONE_OCR", "off") == "on"
OCR_MIN_CONF = float(os.environ.get("PHONE_OCR_CONF", "0.5"))  # ML Kit 줄 확신도가 이보다 낮으면 버림


def ocr_read(timeout=8.0, region=None, scale=None):
    """시험 앱 OCR 인텐트 → (줄 목록[dict(text, b, conf)], 숫자 정보 dict 또는 오류 글자). region=(l,t,r,b) 이면 그 영역만"""
    _harvest_clicks(adb("logcat", "-d", "-s", "GUIDE"))
    adb("logcat", "-c")
    extra = ""
    if region:
        extra += " --ei l %d --ei t %d --ei r %d --ei b %d" % tuple(region)
    if scale:
        extra += " --ef scale %s" % scale
    adb("shell", "am broadcast -a com.edu.guide.OCR -p com.edu.guide" + extra)
    t0 = time.time(); out = ""
    while time.time() - t0 < timeout:
        out = adb("logcat", "-d", "-s", "GUIDE")
        if "OCR|end|" in out or "OCR|err|" in out:
            break
        time.sleep(0.15)
    _harvest_clicks(out)
    lines, meta = [], None
    for l in out.splitlines():
        if "OCRL|" in l:
            p = l.split("OCRL|", 1)[1].split("|", 2)
            try:
                b = list(map(int, p[0].split(",")))
                lines.append(dict(text=p[2].strip(), b=b, conf=float(p[1])))
            except (ValueError, IndexError):
                continue
        elif "OCR|end|" in l:
            v = l.split("OCR|end|", 1)[1].split("|")
            meta = dict(cap_ms=int(v[0]), copy_ms=int(v[1]), ocr_ms=int(v[2]), lines=int(v[3]), heap_kb=int(v[4]),
                        native_kb=int(v[5]), size=v[6], first=v[7].strip() == "true", wall_ms=round((time.time() - t0) * 1000))
        elif "OCR|err|" in l:
            meta = "err: " + l.split("OCR|err|", 1)[1].strip()
    return lines, meta if meta is not None else "err: 시간 초과"


def _plain(s):
    return re.sub(r"\s+", "", s or "")


OCR_TOP = 90            # 상태 표시줄(시계 · 배터리) 높이(px) — 이 위 OCR 줄은 버림
OCR_OWN = {"말하기", "안 돼요"}  # 시험 앱 자기 버튼(스크린숏에 같이 찍힘)


def ocr_fill(nodes, lines, min_conf=None):
    """접근성 칸(nodes)이 덮지 않는 자리의 OCR 줄만 새 칸으로 덧붙임(원래 칸은 그대로).
    11/27 22:30 폰 시험으로 정함: 「같은 글자면 빼기」로는 배민 첫 화면에 잡음 20줄(로고 · AD · 배너 조각)이 붙었음
    → OCR 줄 가운데가 접근성 칸 안에 있으면 무조건 뺌(그 칸은 이미 글자가 있음). 코레일 열차 목록 39줄은 그대로 남고 배민 첫 화면은 0줄"""
    min_conf = OCR_MIN_CONF if min_conf is None else min_conf
    pkg = next((n["pkg"] for n in nodes if n["pkg"]), "")
    added = []
    for o in lines:
        if o["conf"] < min_conf or not _plain(o["text"]) or o["b"][1] < OCR_TOP or o["text"].strip() in OCR_OWN:
            continue
        cx, cy = (o["b"][0] + o["b"][2]) // 2, (o["b"][1] + o["b"][3]) // 2
        if any(n["b"][0] <= cx <= n["b"][2] and n["b"][1] <= cy <= n["b"][3] for n in nodes):
            continue
        added.append(dict(text=o["text"], desc="", click=True, pkg=pkg, rid="", cls="OCR", b=o["b"], edit=False,
                          password=False, sel=None, ocr=True, conf=o["conf"]))
    return nodes + added

def main():
    cmd, app = sys.argv[1], (sys.argv[2] if len(sys.argv) > 2 else "")
    if cmd == "shot":
        shot(app, sys.argv[3])
    elif cmd == "tap":
        want, card = sys.argv[3], "--card" in sys.argv
        _, nodes = dump()
        cand = [n for n in nodes if label(n) == want] or [n for n in nodes if want in label(n)]
        cand = [n for n in cand if n["b"][2] > n["b"][0] and n["b"][3] > n["b"][1]]
        if not cand:
            print("못 찾음:", want); return
        btn = clickable_for(cand[0], nodes)
        if not btn:
            print("누를 수 있는 칸 없음:", want); return
        tap_node(app, btn, nodes, f"tap '{want}'", card)
    elif cmd == "xy":
        x, y, reason = int(sys.argv[3]), int(sys.argv[4]), sys.argv[5]
        _, nodes = dump()
        hits = [n for n in nodes if n["click"] and n["b"][0] <= x <= n["b"][2] and n["b"][1] <= y <= n["b"][3]]
        if not hits:
            print("그 자리에 누를 칸 없음"); return
        btn = min(hits, key=lambda n: (n["b"][2] - n["b"][0]) * (n["b"][3] - n["b"][1]))
        tap_node(app, btn, nodes, reason, "--card" in sys.argv)
    elif cmd == "back":
        if safe_input(app, "BACK"):
            time.sleep(2)
    elif cmd == "scroll":
        a, b = (1700, 700) if sys.argv[3] == "down" else (700, 1700)
        if safe_input(app, "SWIPE", 540, a, 540, b, 400, target="scroll " + sys.argv[3]):
            time.sleep(2)
    elif cmd == "launch":
        adb("shell", "monkey", "-p", APPS[app], "-c", "android.intent.category.LAUNCHER", "1"); log(app=app, action="LAUNCH"); time.sleep(6)
        print("focus", focus())
    elif cmd == "home":
        adb("shell", "input", "keyevent", "KEYCODE_HOME"); log(app="-", action="HOME")


if __name__ == "__main__":
    main()
