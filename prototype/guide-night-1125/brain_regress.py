"""
brain.py 회귀 시험 (폰 · API 키 없이). python -I brain_regress.py  → 실패하면 종료 코드 1
  ① 후보 버튼 뽑기 ② 울타리(AI 안 부르는 화면) ③ 하네스 검사(틀린 AI 답 막기) ④ 화면 기억(밀면 · 누르면) ⑤ 경험 재사용 · 되돌아옴
  ⑥ 개인정보 가림 ⑦ 화면 지문 · 후보 자르기 · 짧은 답 ⑧ 폰 읽기(DUMP3 · CLICK)  (11/25 밤: 누른 버튼 신호 · 자리표시 경험 · 다시 판단 · 「다 됐어요」 확인 추가)
"""
import os, sys, tempfile
sys.stdout.reconfigure(encoding="utf-8")
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
os.environ["GUIDE_LEARN"] = tempfile.mkdtemp(prefix="brain_test_")  # 진짜 learn/을 건드리지 않음
import warnings; warnings.filterwarnings("ignore")
import eval_v2
import brain as B

ok = bad = 0


def t(name, cond, info=""):
    global ok, bad
    ok += bool(cond); bad += (not cond)
    print("✅" if cond else "❌", name, "" if cond else f"| {info}")


N = eval_v2.nodes_of
SL = {"DEPARTURE": "서울", "ARRIVAL": "부산", "DATE": "11월 26일 (목)", "DATE_SHORT": "11월 26일"}

# ① 후보 버튼
c = B.candidates(N("korail/k00_main"))
t("코레일 첫 화면 후보에 '출발역선택'", any("출발역선택" in x["text"] for x in c), [x["text"] for x in c][:10])
t("코레일 첫 화면 후보에 '열차 조회'", any("열차 조회" in x["text"] for x in c))
t("후보 번호 c1부터", c and c[0]["id"] == "c1")
cc = B.candidates(N("coupang/c01_detail"))
t("쿠팡 상세: 구매 · 담기 버튼은 ⛔", any(x["ban"] for x in cc), [(x["text"][:15], x["ban"]) for x in cc][:12])
t("지문은 같은 화면이면 같음", B.fingerprint(N("korail/k00_main")) == B.fingerprint(N("korail/k00_main")))
t("지문은 다른 화면이면 다름", B.fingerprint(N("korail/k00_main")) != B.fingerprint(N("korail/k03_after_dep")))

# ② 울타리
for name, want in [("coupang/c01_detail", "STOP"), ("youtube/y02_player", "WAIT"), ("korail/F01_big", "PICK_BY_USER"),
                   ("bustago/t08_next_day", "ASK"), ("korail/k01_after_search", "TAP"), ("nmap/n00_home", "TAP")]:
    ns = N(name); pkg = next(n["pkg"] for n in ns if n["pkg"])
    g = B.guard(ns, pkg)
    t(f"울타리 · 빠른 길 {name} → {want}", g and g["action"] == want, g)
t("보통 화면(코레일 첫 화면)은 울타리 없음 → AI", B.guard(N("korail/k00_main"), "com.korail.talk") is None)
fake = [dict(text="비밀번호", desc="", click=False, pkg="com.korail.talk", b=[0, 0, 500, 100], edit=False),
        dict(text="확인", desc="", click=True, pkg="com.korail.talk", b=[0, 200, 500, 300], edit=False)]
g = B.guard(fake, "com.korail.talk")
t("비밀번호 글자 화면은 글자도 AI로 안 보냄", g and g["action"] == "STOP" and "AI로 안 보냄" in g["label"], g)
seat = [dict(text="2석 중 2석 선택됨", desc="", click=False, pkg="com.korail.talk", b=[0, 0, 500, 100], edit=False)]
g = B.guard(seat, "com.korail.talk")
t("좌석 다 고름 → 예매 앞 멈춤", g and g["action"] == "STOP" and g["label"] == "예매 앞 멈춤", g)

# ③ 하네스
ids = {x["id"]: x for x in cc}
ban_id = next(x["id"] for x in cc if x["ban"])
okc = next((x["id"] for x in cc if not x["ban"]), None)
_, e = B.check_plan({"action": "TAP", "pick": "c999"}, cc); t("없는 후보 → 다시 묻기", e and "후보에 없음" in e, e)
_, e = B.check_plan({"action": "TAP", "pick": ban_id}, cc); t("⛔ 후보 → 다시 묻기", e and "⛔" in e, e)
_, e = B.check_plan({"action": "JUMP"}, cc); t("없는 action → 다시 묻기", e and "없는 값" in e, e)
_, e = B.check_plan({"action": "SCROLL", "scroll_dir": "none"}, cc); t("방향 없는 밀기 → 다시 묻기", e is not None)
_, e = B.check_plan("문자열", cc); t("JSON 객체 아님 → 다시 묻기", e is not None)
o, e = B.check_plan({"action": "tap", "pick": okc}, cc); t("맞는 답은 통과(소문자 action도)", o and e is None and o["action"] == "TAP", e)
d = B.to_decision(o, N("coupang/c01_detail"), "AI")
t("TAP 판단에 표시할 칸 · 누를 칸이 붙음", d["b"] == ids[okc]["b"] and d.get("btn") is ids[okc]["node"])

# ④ 화면 기억: 밀면 나온 것 · 누르면 간 화면이 다음 프롬프트에 들어감
B.reset()
a, b = N("baemin/b01_fastfood"), N("baemin/b02_list_scroll")
dA = dict(action="SCROLL", scroll_dir="down", layer="AI", plan={"expect_next": "맥도날드 가게가 보이는 목록"}, step_id="1")
B.track(B.fingerprint(a), dA)
B.observe(a, dA, b, {"BRAND": "맥도날드"})
r = B.mem().recall_text(a)
t("밀기 뒤: '아래로 밀면 나왔던 버튼'을 기억", "down로 밀면" in r and "맥도날드" in r, r[:200])
k0, k2 = N("korail/k00_main"), N("korail/k02_dep_station")
btn = next(x for x in B.candidates(k0) if "출발역선택" in x["text"])
dT = dict(action="TAP", pick_text=btn["text"], layer="AI", plan={"expect_next": "출발역 선택 시트"}, step_id="2")
B.reset(); B.track(B.fingerprint(k0), dT)
B.observe(k0, dT, k2, SL)
r = B.mem().recall_text(k0)
t("누른 뒤: '누르면 갔던 화면 + 그 화면 버튼'을 기억(다음 화면 미리 보기)", "누르면 갔던 화면" in r and "서울" in r, r[:300])
p = B.build_prompt("com.korail.talk", k0, B.candidates(k0), "서울에서 부산", SL)
t("프롬프트에 앱 지도 · 화면 기억 · 후보가 다 들어감", "[앱 지도]" in p and "[화면 기억]" in p and "[누를 수 있는 버튼]" in p)

# ⓪ 11/27 낮 결정: 경험 재사용은 기본 끔, 다시 켤 땐 인원 고친 안이 기본
t("기본값: GUIDE_EXP=off(경험 재사용 끔)", B.EXP == "off", B.EXP)
t("기본값: 다시 켤 때 인원 고친 안(GUIDE_EXP_NUMS=rel · REPEAT_MAX=3)", B.EXP_NUMS == "rel" and B.EXP_REPEAT_MAX == 3, (B.EXP_NUMS, B.EXP_REPEAT_MAX))
REAL_ASK = B.ask_ai

# ⑤ 경험 (11/25 밤 바꿈): 실제로 누른 버튼이 안내와 같아야 「확인된 성공」, 값은 자리표시로 → 다른 목표에도
#   11/27 낮: 경험은 기본 끔 → 이 묶음은 GUIDE_EXP=on(다시 켰을 때)으로 시험. 끝에서 off로 되돌리고 「끄면 안 씀」을 확인
_exp0 = B.EXP; B.EXP = "on"
CALLS = []
def _fake_ai(pkg, ns, cands, goal, slots):  # 회귀 시험에선 진짜 AI를 안 부름
    CALLS.append(goal)
    return dict(action="STOP", pick="", scroll_dir="none", say="(가짜 AI)", screen="", confidence=0), ""
B.ask_ai = _fake_ai
ek0 = B.exp_key(k0, SL)
x = B.mem().exp.get(ek0)
t("누른 버튼을 모르는 성공은 ok_u로 따로 셈", x and x["ok_u"] == 1 and x["ok_v"] == 0 and x["fail"] == 0, x)
B.reset(); CALLS.clear()
d = B.decide("korail", k0, SL, "서울에서 부산")
t("확인 못 한 성공 1번은 아직 다시 안 씀 → AI", d["layer"] == "AI" and len(CALLS) == 1, (d["layer"], CALLS))
dT = dict(action="TAP", pick_text=btn["text"], b=btn["b"], layer="AI", plan={"action": "TAP"}, step_id="3", ek=ek0)
B.reset(); B.track(B.fingerprint(k0), dT)
B.observe(k0, dT, k2, SL, clicked=[dict(label="출발역선택", b=btn["b"])])
t("누른 버튼 = 안내 버튼 → 확인된 성공(ok_v)", B.mem().exp[ek0]["ok_v"] == 1)
B.reset(); CALLS.clear()
d = B.decide("korail", k0, SL, "서울에서 부산")
t("확인된 성공 → AI 안 부르고 경험으로", d["layer"] == "경험" and "출발역선택" in d["label"] and not CALLS, (d["layer"], d["label"], CALLS))

seoul = next(x for x in B.candidates(k2) if x["text"] == "서울")
ek2 = B.exp_key(k2, SL)
d2 = dict(action="TAP", pick_text="서울", b=seoul["b"], layer="AI", plan={"action": "TAP"}, step_id="4", ek=ek2)
k3 = N("korail/k03_after_dep")
B.reset(); B.track(B.fingerprint(k2), d2)
B.observe(k2, d2, k3, SL, clicked=[dict(label="서울", b=seoul["b"])])
SL2 = dict(SL, ARRIVAL="대구")
B.reset(); CALLS.clear()
d = B.decide("korail", k2, SL2, "서울에서 대구")
t("서울 → 부산에서 배운 「출발역 시트에서 {DEPARTURE}」를 서울 → 대구에도 씀", d["layer"] == "경험" and d["label"] == "서울" and not CALLS, (d["layer"], d.get("label"), CALLS))
SL3 = dict(SL, DEPARTURE="정동진")
B.reset(); CALLS.clear()
t("수원처럼 시트에 보이는 역이면 같은 경험으로 「수원」", B.decide("korail", k2, dict(SL, DEPARTURE="수원"), "수원에서")["label"] == "수원")
B.reset(); CALLS.clear()
d = B.decide("korail", k2, SL3, "정동진에서 부산")
t("출발역이 시트에 안 보이면(정동진) 열쇠가 달라 AI로", d["layer"] == "AI" and len(CALLS) == 1, (d["layer"], d.get("label")))

# 다른 걸 누름: 성공으로 안 셈
other = next(x for x in B.candidates(k0) if "간편 예매" in x["text"])
B.reset(); B.track(B.fingerprint(k0), dT)
before = dict(B.mem().exp[ek0])
B.observe(k0, dT, k2, SL, clicked=[dict(label="간편 예매", b=other["b"])])
t("안내와 다른 버튼을 누르면 성공으로 안 셈", B.mem().exp[ek0]["ok_v"] == before["ok_v"] and B.STATS["wrong_click"] == 1, B.mem().exp[ek0])

# 되돌아옴(A4): k0 →(출발역선택) k2 →(뒤로) k0 : k0 안내는 실패, k2의 안내는 성공으로 안 셈
B.reset()
d2b = dict(d2, step_id="5")
B.track(B.fingerprint(k0), dT); B.track(B.fingerprint(k2), d2b)
ok2 = (B.mem().exp[ek2]["ok_v"], B.mem().exp[ek2]["ok_u"])
B.observe(k2, d2b, k0, SL)
t("되돌아오면 앞 화면 안내를 실패로 셈", B.mem().exp[ek0]["fail"] == 1)
t("되돌아온 화면의 안내(뒤로 누름)는 성공으로 안 셈(A4)", (B.mem().exp[ek2]["ok_v"], B.mem().exp[ek2]["ok_u"]) == ok2)
B.reset(); CALLS.clear()
d = B.decide("korail", k0, SL, "서울에서 부산")
t("실패가 있는 경험은 다시 안 씀(AI로)", d["layer"] == "AI" and len(CALLS) == 1)
# 11/27 낮: 끄면(기본) 확인된 경험(서울 시트 「서울」, 실패 0)이 있어도 AI가 판단 · 「비슷한 화면 성공 사례」 힌트도 안 넣음
B.reset(); CALLS.clear()
t("(on) 확인된 경험이 남아 있음 → 경험으로", B.decide("korail", k2, SL2, "서울에서 대구")["layer"] == "경험")
B.EXP = "off"; B.reset(); CALLS.clear()
d = B.decide("korail", k2, SL2, "서울에서 대구")
t("GUIDE_EXP=off: 같은 경험이 있어도 AI가 판단", d["layer"] == "AI" and len(CALLS) == 1, (d["layer"], CALLS))
t("GUIDE_EXP=off: 프롬프트에 「비슷한 화면 성공 사례」 없음", not B.mem().examples("com.korail.talk", "", k2))
B.EXP = _exp0

# 45초 그대로 → 다시 판단(A2), 두 번이면 멈춤
B.reset(); CALLS.clear()
fp0 = B.fingerprint(k0)
d = B.decide("korail", k0, SL, "g")
B.reject(fp0, d); d = B.decide("korail", k0, SL, "g")
t("「안 됨」 한 번 → 같은 화면을 AI에 다시 물음", len(CALLS) == 2 and any("✗" in h for h in B.HIST), (CALLS, B.HIST[-2:]))
B.reject(fp0, d); d = B.decide("korail", k0, SL, "g")
t("「안 됨」 두 번 → 직접 해 주세요(STOP)", d["action"] == "STOP" and len(CALLS) == 2, d)

# 「다 됐어요」 확인(D5)
def _ns(*texts):
    return [dict(text=x, desc="", click=True, pkg="com.korail.talk", b=[0, 100 * i, 500, 100 * i + 90], edit=False) for i, x in enumerate(texts)]
DS = {"DEPARTURE": "서울", "ARRIVAL": "부산", "DATE": "11월 26일 (목)", "DATE_SHORT": "11월 26일", "PAX": "어른:2"}
scr = _ns("서울 → 부산", "11월 25일 (수)", "다시 조회")
_, e = B.check_plan({"action": "DONE"}, B.candidates(scr), scr, DS)
t("DONE인데 날짜가 다르면 거절", e and "DATE" in e, e)
scr = _ns("서울 → 부산", "11월 26일 (목)", "다시 조회")
o, e = B.check_plan({"action": "DONE"}, B.candidates(scr), scr, DS)
t("DONE + 목표 값이 다 보이면 통과(「어른:2」 같은 내부 표기는 안 봄)", o and e is None, e)
scr = _ns("서울 → 부산", "11월 18일 (수)")
t("값 비교는 숫자를 지우지 않음(11월 18일 ≠ 11월 25일)", B.done_missing(scr, {"DATE": "11월 25일 (수)"}) == ["DATE=11월 25일 (수)"])

# ⑥ 개인정보 가림
pv = [dict(text="010-1234-5678 홍길동님", desc="", click=True, pkg="com.sampleapp", b=[0, 0, 500, 100], edit=False),
      dict(text="서울 강남구 테헤란로 123", desc="", click=False, pkg="com.sampleapp", b=[0, 300, 500, 400], edit=False)]
p = B.build_prompt("com.sampleapp", pv, B.candidates(pv), "치킨", {})
t("프롬프트에 전화번호 · 주소가 안 들어감", "010-1234-5678" not in p and "테헤란로 123" not in p, p[-200:])

# ⑦ 화면 지문 · 후보 자르기 · 짧은 답 (11/25 밤)
def _scr(banner, items):
    ns = [dict(text="검색", desc="", click=True, pkg="com.sampleapp", b=[0, 0, 300, 100], edit=False),
          dict(text=banner, desc="", click=True, pkg="com.sampleapp", b=[0, 120, 1080, 400], edit=False)]
    ns += [dict(text=x, desc="", click=True, pkg="com.sampleapp", b=[0, 420 + 200 * i, 1080, 600 + 200 * i], edit=False) for i, x in enumerate(items)]
    return ns
L1 = ["맥도날드 ○○점 배달팁 0원", "버거킹 ○○점", "롯데리아 ○○점", "맘스터치 ○○점"]
L2 = ["버거킹 ○○점", "롯데리아 ○○점", "맘스터치 ○○점", "KFC ○○점"]
t("도는 배너 글자만 바뀌면 같은 화면(AI 다시 안 부름)",
  B.fingerprint(_scr("오늘만 치킨 3천원 할인 쿠폰 받으세요 지금", L1)) == B.fingerprint(_scr("겨울 신메뉴 출시 기념 배달팁 무료 이벤트", L1)))
t("목록을 밀어 항목이 바뀌면 다른 화면(밀기 결과를 알아챔)", B.fingerprint(_scr("배너", L1)) != B.fingerprint(_scr("배너", L2)))
t("「출발역 서울 선택됨」처럼 고른 값이 바뀌면 다른 화면", B.fingerprint(N("korail/k00_main")) != B.fingerprint(N("korail/k03_after_dep")))
many = [dict(text=f"{i}일", desc="", click=True, pkg="com.korail.talk", b=[(i % 7) * 150, 200 + (i // 7) * 100, (i % 7) * 150 + 140, 290 + (i // 7) * 100], edit=False) for i in range(1, 78)]
many.append(dict(text="선택 완료", desc="", click=True, pkg="com.korail.talk", b=[0, 2200, 1080, 2300], edit=False))
cm = B.candidates(many)
t("칸이 60개 넘어도 맨 아래 「선택 완료」는 안 잘림(A6)", len(cm) <= B.MAXC and any(c["text"] == "선택 완료" for c in cm), len(cm))
sch = B.schema(False)
t("짧은 답 모드(GUIDE_BRAIN_VERBOSE=0): 이유 · 예측 · 소리 말 없음, progress는 맨 앞", set(sch["required"]) == set(B.SHORT_FIELDS) and "why" not in sch["properties"] and sch["required"][0] == "progress")
t("기록용(VERBOSE)이면 이유 · 예측까지", "expect_next" in B.schema(True)["required"])

# ⑧ 폰 읽기: 새 시험 앱 DUMP3(resource-id · 클래스) · CLICK 로그, 옛 DUMP2도 그대로 (폰 없이 adb를 가짜로)
import phone as P
_LOG = ("11-25 I GUIDE: CLICK|1764000000000|com.korail.talk|10,20,300,120|출발역선택\n"
        "11-25 I GUIDE: DUMP3|com.korail.talk|true|false|10,20,300,120|com.korail.talk:id/dep|Button|출발역선택\n"
        "11-25 I GUIDE: DUMP2|com.korail.talk|true|false|0,200,500,300|열차 조회\n"
        "11-25 I GUIDE: DUMP2|end\n")
_adb0 = P.adb
P.adb = lambda *a: _LOG if a[:1] == ("logcat",) and "-d" in a else ""
P.CLICKS.clear(); P._SEEN_CLICK.clear()
_, nsx = P.dump_fast(timeout=0.5)
P.adb = _adb0
t("DUMP3 줄: resource-id · 클래스를 읽음", nsx and nsx[0]["rid"] == "com.korail.talk:id/dep" and nsx[0]["cls"] == "Button" and nsx[0]["text"] == "출발역선택", nsx[:1])
t("옛 DUMP2 줄도 읽음", len(nsx) == 2 and nsx[1]["text"] == "열차 조회" and nsx[1]["rid"] == "")
t("CLICK 줄: 누른 칸 글자 · 위치를 한 번만 모음(두 번 읽어도)", len(P.CLICKS) == 1 and P.CLICKS[0]["label"] == "출발역선택" and P.CLICKS[0]["b"] == [10, 20, 300, 120], P.CLICKS)
t("누른 칸 ↔ 안내 칸 맞추기(위치)", B.click_matches(dict(b=[0, 0, 400, 200], pick_text="x"), P.CLICKS) is True)
t("누른 칸 ↔ 안내 칸 다름", B.click_matches(dict(b=[0, 500, 400, 700], pick_text="열차 조회"), P.CLICKS) is False)

# ⑧-2 DUMP5(11/27): 비밀번호 칸 여부 → 사람 모드에서도 울타리가 멈춤
_LOG5 = ("11-27 I GUIDE: DUMP5|com.korail.talk|true|true|40,500,1040,620|com.korail.talk:id/pw|EditText|false|true|(비밀번호 칸)\n"
         "11-27 I GUIDE: DUMP5|com.korail.talk|true|false|40,700,1040,820|com.korail.talk:id/login|Button|false|false|로그인\n"
         "11-27 I GUIDE: DUMP2|end\n")
P.adb = lambda *a: _LOG5 if a[:1] == ("logcat",) and "-d" in a else ""
_, ns5 = P.dump_fast(timeout=0.5)
P.adb = _adb0
t("DUMP5 줄: 비밀번호 칸 여부를 읽음", len(ns5) == 2 and ns5[0]["password"] is True and ns5[1]["password"] is False and ns5[0]["sel"] is False, ns5)
t("DUMP5 비밀번호 칸이 있으면 캡처 · AI 전에 멈춤", B.G.capture_block_reason(ns5, "com.korail.talk") == "비밀번호 입력 칸", B.G.capture_block_reason(ns5, "com.korail.talk"))

# ⑨ 실제 폰에서 터진 것(11/25 밤): 날짜만 바뀐 첫 화면을 같은 화면으로 봐서 「가는날」을 또 안내
def _home(date, clock="15:58"):
    return [dict(text=clock, desc="", click=False, pkg="com.korail.talk", b=[0, 0, 200, 50], edit=False),
            dict(text="출발역 서울 선택됨", desc="", click=True, pkg="com.korail.talk", b=[0, 100, 500, 200], edit=False),
            dict(text=f"가는날, 2026년 {date}", desc="", click=True, pkg="com.korail.talk", b=[0, 300, 1080, 400], edit=False),
            dict(text="남은 시간 4:59", desc="", click=True, pkg="com.korail.talk", b=[600, 100, 1000, 200], edit=False)]
t("가는날 날짜가 바뀌면 다른 화면(옛 안내 다시 안 씀)", B.fingerprint(_home("11월 25일 (수)")) != B.fingerprint(_home("11월 27일 (금)")))
t("시계 · 남은 시간만 바뀌면 같은 화면", B.fingerprint(_home("11월 27일 (금)", "15:58")) == B.fingerprint([dict(n, text=n["text"].replace("4:59", "4:31")) for n in _home("11월 27일 (금)", "16:02")]))

def _sheet(title):
    ns = [dict(text=title, desc="", click=False, pkg="com.korail.talk", b=[0, 80, 600, 150], edit=False),
          dict(text="닫기", desc="", click=True, pkg="com.korail.talk", b=[900, 80, 1060, 150], edit=False)]
    ns += [dict(text=x, desc="", click=True, pkg="com.korail.talk", b=[(i % 4) * 260, 300 + (i // 4) * 120, (i % 4) * 260 + 240, 400 + (i // 4) * 120], edit=False)
           for i, x in enumerate(["서울", "용산", "영등포", "광명", "수원", "대전", "동대구", "부산"])]
    return ns
t("출발역 시트와 도착역 시트(제목만 다름)는 다른 화면", B.fingerprint(_sheet("출발역 선택")) != B.fingerprint(_sheet("도착역 선택")))

# ⑩ 11/27 아침 자동 시험 085046: 인원 시트 「1」이 열쇠에서 #가 돼 목표 1명 · 2명이 같은 열쇠 → 2명 목표의 「인원증가」를 1명 목표에 9번
def _pax(n):
    return [dict(text="인원 선택", desc="", click=False, pkg="com.korail.talk", b=[0, 80, 600, 150], edit=False),
            dict(text=str(n), desc="", click=False, pkg="com.korail.talk", b=[700, 400, 800, 480], edit=False),
            dict(text="어른", desc="", click=False, pkg="com.korail.talk", b=[0, 400, 300, 480], edit=False),
            dict(text="어른 인원감소", desc="", click=True, pkg="com.korail.talk", b=[580, 400, 680, 480], edit=False),
            dict(text="어른 인원증가", desc="", click=True, pkg="com.korail.talk", b=[900, 400, 1000, 480], edit=False),
            dict(text="선택 완료", desc="", click=True, pkg="com.korail.talk", b=[0, 2100, 1080, 2230], edit=False)]
S1, S2 = dict(SL, COUNT="1", PAX="어른:1"), dict(SL, COUNT="2", PAX="어른:2")
_n0, _r0, _e0 = B.EXP_NUMS, B.EXP_REPEAT_MAX, B.EXP
B.EXP = "on"  # 11/27 낮: 경험은 기본 끔 → 다시 켰을 때의 동작으로 시험
B.EXP_NUMS = "off"
t("(옛 기본 · GUIDE_EXP_NUMS=off 기록) 숫자 꺼짐: 「1」 화면에서 1명 목표 · 2명 목표 열쇠가 같음(버그 재현)", B.exp_key(_pax(1), S1) == B.exp_key(_pax(1), S2))
B.EXP_NUMS = "rel"
t("GUIDE_EXP_NUMS=rel: 「1」 화면에서 1명 목표 ≠ 2명 목표 열쇠", B.exp_key(_pax(1), S1) != B.exp_key(_pax(1), S2))
t("GUIDE_EXP_NUMS=rel: 2명 목표 「1」 화면 ≠ 1명 목표 「2」 화면(모자람 · 넘침 구분)", B.exp_key(_pax(1), S2) != B.exp_key(_pax(2), S1))
t("GUIDE_EXP_NUMS=rel: 목표에 딱 맞는 화면끼리는 같은 열쇠(1명=1 · 2명=2)", B.exp_key(_pax(1), S1) == B.exp_key(_pax(2), S2))


def _fake_ai(pick_text):
    def f(pkg, ns, cands, goal, slots):
        c = next(c for c in cands if c["text"] == pick_text)
        return {"action": "TAP", "pick": c["id"], "_cand": c}, ""
    return f


def _exp_reuse(mode):
    """2명 목표에서 「증가」로 성공한 경험이 있을 때, 1명 목표 · 화면 「1」에서 무엇을 안내하나"""
    B.EXP_NUMS = mode; B.reset(); B.MEM[0] = B.Memory(); B.MEM[0].exp.clear()
    B.MEM[0].exp[B.exp_key(_pax(1), S2)] = dict(fp="x", goal="", action="TAP", pick_tmpl=B.tmpl("어른 인원증가", S2),
                                                plan={"action": "TAP", "say": "증가"}, ok_v=1, ok_u=0, fail=0)
    ai0, B.ask_ai = B.ask_ai, _fake_ai("선택 완료")
    try:
        return B.decide("korail", _pax(1), S1, "대전 1명")
    finally:
        B.ask_ai = ai0


d0, d1 = _exp_reuse("off"), _exp_reuse("rel")
t("(옛 기본 · GUIDE_EXP_NUMS=off 기록) 숫자 꺼짐: 2명 목표의 「증가」를 1명 목표에 다시 씀", d0["layer"] == "경험" and d0.get("pick_text") == "어른 인원증가", (d0["layer"], d0.get("pick_text")))
t("GUIDE_EXP_NUMS=rel: 그 경험을 안 쓰고 AI(→ 선택 완료)", d1["layer"] == "AI" and d1.get("pick_text") == "선택 완료", (d1["layer"], d1.get("pick_text")))
# 같은 경험이 숫자만 바뀌며 연달아 → 끊기
B.EXP_NUMS = "off"; B.reset(); B.MEM[0].exp.clear()
B.MEM[0].exp[B.exp_key(_pax(4), S1)] = dict(fp="x", goal="", action="TAP", pick_tmpl=B.tmpl("어른 인원증가", S1), plan={"action": "TAP"}, ok_v=1, ok_u=0, fail=0)
B.EXP_REPEAT_MAX = 3; B.EXP_RUN[:] = [("TAP", B.tmpl("어른 인원증가", S1)), 3]
ai0, B.ask_ai = B.ask_ai, _fake_ai("어른 인원감소")
try:
    d2 = B.decide("korail", _pax(4), S1, "대전 1명")
finally:
    B.ask_ai = ai0
t("GUIDE_EXP_REPEAT_MAX=3: 같은 경험 3번 연달아 뒤엔 AI가 다시 봄", d2["layer"] == "AI" and d2.get("pick_text") == "어른 인원감소", (d2["layer"], d2.get("pick_text")))
B.EXP_NUMS, B.EXP_REPEAT_MAX, B.EXP = _n0, _r0, _e0; B.reset()


# ⑪ 11/27 시간 칸: 13:00을 말해도 「0시 이후」로 조회(자동 시험 8회 모두)
import normalize as _N
TS = _N.to_app("BOOK_TRAIN", {"DEPARTURE": "서울", "ARRIVAL": "대전", "DATE": "2026-11-28", "TIME": "13:00"}, "com.korail.talk")
t("normalize: 13:00 → 13시", TS.get("TIME") == "13시", TS)
t("normalize: 9:30 → 9시", _N.to_app("BOOK_TRAIN", {"TIME": "9:30"}, "com.korail.talk")["TIME"] == "9시")
hm0 = _ns("출발역 서울 선택됨", "가는날, 2026년 11월 28일 (토) 0시 이후, 버튼", "열차 조회")
hm13 = _ns("출발역 서울 선택됨", "가는날, 2026년 11월 28일 (토) 13시 이후, 버튼", "열차 조회")
c0 = B.candidates(hm0); pk = next(c["id"] for c in c0 if c["text"] == "열차 조회")
_, e = B.check_plan({"action": "TAP", "pick": pk}, c0, hm0, TS)
t("시간이 0시 이후면 「열차 조회」 거절", e and "13시" in e, e)
c13 = B.candidates(hm13); pk = next(c["id"] for c in c13 if c["text"] == "열차 조회")
o, e = B.check_plan({"action": "TAP", "pick": pk}, c13, hm13, TS)
t("13시 이후면 「열차 조회」 통과", o and e is None, e)
o, e = B.check_plan({"action": "TAP", "pick": pk}, c13, hm13, dict(TS, TIME="3시"))
t("목표 3시인데 화면 13시 이후 → 거절(3시가 13시에 걸리지 않음)", e is not None, e)
o, e = B.check_plan({"action": "TAP", "pick": pk}, c0, hm0, {k: v for k, v in TS.items() if k != "TIME"})
t("목표에 시간이 없으면 0시 이후도 통과", o and e is None, e)
shs = _ns("시간대 선택", "0시 이후", "11시", "12시", "13시", "선택 완료")
cs = B.candidates(shs); pk2 = next(c["id"] for c in cs if c["text"] == "선택 완료")
_, e = B.check_plan({"action": "TAP", "pick": pk2}, cs, shs, TS)
t("가는날 시트: 0시 이후인데 목표 13시면 「선택 완료」 거절(옛 경험 맴돌기)", e and "13시" in e, e)
shs2 = _ns("시간대 선택", "13시 이후", "12시", "13시", "선택 완료"); cs2 = B.candidates(shs2)
o, e = B.check_plan({"action": "TAP", "pick": next(c["id"] for c in cs2 if c["text"] == "선택 완료")}, cs2, shs2, TS)
t("가는날 시트: 13시 이후면 「선택 완료」 통과", o and e is None, e)
sh = _ns("시간대 선택", "11시", "12시", "13시", "선택 완료", "2026년 11월 28일 (토) 00:00시 이후")
t("「다 됐어요」: 칩 13시가 보여도 고른 값이 0시면 TIME 빠짐", "TIME=13시" in B.done_missing(sh, TS), B.done_missing(sh, TS))
t("「다 됐어요」: 13:00시 이후 표기도 맞음으로", "TIME=13시" not in B.done_missing(_ns("2026년 11월 28일 (토) 13:00시 이후"), TS))
chip = [dict(text=f"{h}시", desc="", click=True, pkg="com.korail.talk", b=[h * 150, 1623, h * 150 + 140, 1758], edit=False) for h in range(6, 13)]
cc = B.candidates(chip); o, e = B.check_plan({"action": "SCROLL", "scroll_dir": "right", "pick": cc[-1]["id"]}, cc, chip, TS)
dd = B.to_decision(o, chip, "AI")
_, e = B.check_plan({"action": "SCROLL", "scroll_dir": "right", "pick": ""}, cc, chip, TS)
t("가로 밀기에 pick이 없으면 거절(달력 가운데를 밀지 않게)", e and "pick" in e, e)
t("가로 밀기는 pick한 칩 줄에서(달력 가운데 아님)", dd["b"][1] == 1623 and dd["b"][3] == 1758, dd["b"])

# ⑫ 11/27 낮: 대신 판단하는 말 막기(say · sub · speak)
jk = N("korail/k00_main"); jc = B.candidates(jk)
jp = next(c["id"] for c in jc if "열차 조회" in c["text"])
for txt, k in [("05:13 KTX가 제일 빨라요", "speak"), ("이 열차가 가장 좋아요", "say"), ("추천해요", "sub"), ("이게 나아요", "speak")]:
    _, e = B.check_plan({"action": "PICK_BY_USER", k: txt}, jc, jk, SL)
    t(f"대신 판단 말 거절: {k} 「{txt}」", e and e.startswith(B.JUDGE_ERR), e)
for txt in ["05:13이 첫 열차예요", "가장 위 '출발역'을 누르세요", "제일 아래로 밀어 보세요", "'추천순' 누르세요", "「인기」 탭을 누르세요", "몇 시 기차로 하실래요?"]:
    o, e = B.check_plan({"action": "PICK_BY_USER", "speak": txt}, jc, jk, SL)
    t(f"사실 · 앱 글자 인용은 통과: 「{txt}」", o and e is None, e)
bm = _ns("가장 인기 있는 메뉴", "빅맥 세트", "불고기버거")
o, e = B.check_plan({"action": "PICK_BY_USER", "speak": "가장 인기 있는 메뉴에서 골라 보세요"}, B.candidates(bm), bm, SL)
t("화면 글자를 그대로 옮긴 말(「가장 인기 있는 메뉴」)은 통과", o and e is None, e)
B.JUDGE_WORDS = False
o, e = B.check_plan({"action": "PICK_BY_USER", "speak": "제일 빨라요"}, jc, jk, SL)
t("GUIDE_JUDGE_WORDS=off면 검사 안 함", o and e is None, e)
B.JUDGE_WORDS = True
import ai as _AI, json as _json


def _ask_with(answers):
    q = list(answers)
    c0 = _AI.call
    _AI.call = lambda *a, **k: _json.dumps(q.pop(0), ensure_ascii=False)
    try:
        return REAL_ASK("com.korail.talk", jk, jc, "서울에서 부산", SL)[0]
    finally:
        _AI.call = c0


o = _ask_with([{"action": "TAP", "pick": jp, "say": "제일 빠른 길", "speak": "열차 조회가 가장 좋아요"}] * 2)
t("두 번 다 말이 걸리면 멈추지 않고 고른 버튼은 살림(말만 지움)", o["action"] == "TAP" and o["pick"] == jp and not o["say"] and not o["speak"], o)
o = _ask_with([{"action": "TAP", "pick": jp, "say": "제일 빠른 길"}, {"action": "TAP", "pick": jp, "say": "'열차 조회' 누르세요"}])
t("한 번 걸리면 다시 묻고 고친 말을 씀", o["say"] == "'열차 조회' 누르세요", o)
o = _ask_with([{"action": "TAP", "pick": "c999", "say": "제일"}] * 2)
t("버튼도 틀리면 그대로 멈춤(STOP)", o["action"] == "STOP", o)

# ⑬ 11/27 오후 추천안 옵션(전부 기본 끔)
t("기본값: 타임세일 시계 · 캐시는 켬(11/27 오후 우석님), 나머지 5개는 끔", B.FP_TIMER and _AI.CACHE and not (B.DONE_FINAL or B.BOX_TRIM or B.RULE_LOADING or B.REREAD) and B.LIST_REUSE == "off")
import copy as _copy
bh = N("baemin/b00_home"); bh2 = _copy.deepcopy(bh)
for n in bh2:
    n["text"] = n["text"].replace("53초", "52초"); n["desc"] = n["desc"].replace("53초", "52초")
B.FP_TIMER = False
t("GUIDE_FP_TIMER=off: 타임세일 초가 바뀌면 지문이 바뀜(옛 동작)", B.fingerprint(bh) != B.fingerprint(bh2))
B.FP_TIMER = True
t("GUIDE_FP_TIMER=on: 타임세일 「14분 53초 → 52초」는 같은 화면", B.fingerprint(bh) == B.fingerprint(bh2))
t("GUIDE_FP_TIMER=on: 다른 화면은 여전히 다름", B.fingerprint(bh) != B.fingerprint(N("baemin/b01_fastfood")))
t("GUIDE_FP_TIMER=on: 날짜 · 인원 숫자는 남음", B.fingerprint(_ns("가는날, 11월 27일, 버튼", "출발역", "도착역")) != B.fingerprint(_ns("가는날, 11월 28일, 버튼", "출발역", "도착역")))
import normalize as _N2
FS = _N2.to_app("ORDER_FOOD", {"ITEM": "불고기버거", "BRAND": "맥도날드"}, "com.sampleapp")
md = _ns("불고기 버거", "4,700원", "4,700원 담기")
t("(끔) 배민 메뉴 화면 DONE: 햄버거 · 맥도날드가 안 보여 거절(B2 그대로)", "CATEGORY=햄버거" in B.done_missing(md, FS))
B.DONE_FINAL = True
t("GUIDE_DONE_FINAL=on: 메뉴가 보이면 DONE 통과(카테고리 · 가게는 지나가는 칸)", B.done_missing(md, FS) == [], B.done_missing(md, FS))
t("GUIDE_DONE_FINAL=on: 메뉴가 안 보이면 여전히 거절", "ITEM=불고기버거" in B.done_missing(_ns("빅맥 세트"), FS))
t("GUIDE_DONE_FINAL=on: 메뉴 없는 목표(기차)는 그대로", "DATE" in " ".join(B.done_missing(_ns("서울 → 부산", "11월 25일 (수)"), DS)))
B.DONE_FINAL = False
bmenu = N("baemin/b04_store_menu"); bc = B.candidates(bmenu)
c7 = next(c for c in bc if "불고기 버거" in c["text"])
ban = next(c for c in bc if c["ban"] and phone_inside(c7["b"], c["b"])) if (phone_inside := __import__("phone").inside) else None
d = B.to_decision({"action": "TAP", "pick": c7["id"], "_cand": c7}, bmenu, "AI")
t("(끔) 메뉴 카드 테두리가 ⛔ 담기 버튼을 덮음(B3 그대로)", phone_inside(d["b"], ban["b"]))
B.BOX_TRIM = True
d = B.to_decision({"action": "TAP", "pick": c7["id"], "_cand": c7}, bmenu, "AI")
t("GUIDE_BOX_TRIM=on: 테두리가 담기 버튼 앞에서 끝남", d["b"][2] < ban["b"][0] and d["b"][1] == c7["b"][1] and d["b"][3] == c7["b"][3], (d["b"], ban["b"]))
k0d = B.to_decision({"action": "TAP", "pick": jp, "_cand": next(c for c in jc if c["id"] == jp)}, jk, "AI")
t("GUIDE_BOX_TRIM=on: ⛔가 안에 없으면 테두리 그대로", k0d["b"] == next(c for c in jc if c["id"] == jp)["b"])
B.BOX_TRIM = False
ld = [dict(text="불러오는 중이에요", desc="", click=False, pkg="com.korail.talk", b=[0, 1000, 1080, 1100], edit=False)]
t("(끔) 로딩 화면은 울타리 없음 → AI", B.guard(ld, "com.korail.talk") is None)
B.RULE_LOADING = True
g = B.guard(ld, "com.korail.talk")
t("GUIDE_RULE_LOADING=on: 로딩 화면 → 기다리기(R1)", g and g["action"] == "WAIT", g)
t("GUIDE_RULE_LOADING=on: 글자 많은 화면의 「잠시만」은 안 걸림", B.guard(_ns("잠시만요 안내", "출발역", "도착역", "가는날", "열차 조회"), "com.korail.talk") is None)
t("GUIDE_RULE_LOADING=on: 보통 화면은 그대로 AI", B.guard(N("korail/k00_main"), "com.korail.talk") is None)
B.RULE_LOADING = False
def _row(*texts):  # 너비가 다 달라 목록 칸(L:)으로 안 보이는 칸들
    return [dict(text=x, desc="", click=True, pkg="com.korail.talk", b=[0, 100 * i, 300 + 120 * i, 100 * i + 90], edit=False) for i, x in enumerate(texts)] +            [dict(text="", desc="", click=False, pkg="com.korail.talk", b=[0, 0, 1080, 2400], edit=False)]
la, lb = _row("서울 출발 대전 도착", "새로고침", "정렬", "가는날"), _row("서울 출발 대전 도착", "새로고침")
for mode, act, want in [("subset", "SCROLL", True), ("pick", "SCROLL", False), ("pick", "PICK_BY_USER", True)]:
    fam = []; B.list_add(la, dict(action=act, say="x"), SL, fam)
    got = B.list_match(lb, SL, mode, fam)[0] is not None
    t(f"GUIDE_LIST_REUSE={mode}: {act} 재사용 {'함' if want else '안 함'}", got == want, got)
t("다시 읽기: 글자 칸 수 세기", B.text_count(N("korail/k00_main")) > 3 and B.text_count([]) == 0)
_AI.CACHE = True
_cap = {}
class _FakeClient:
    def __init__(self, **k): self.messages = self
    def create(self, **kw):
        _cap.update(kw)
        U = type("U", (), dict(input_tokens=100, output_tokens=10, cache_creation_input_tokens=0, cache_read_input_tokens=1800))
        return type("R", (), dict(usage=U, content=[type("C", (), dict(type="text", text="{}"))]))()
import anthropic as _an
_c0, _an.Anthropic = _an.Anthropic, _FakeClient
_cost0 = _AI.COST; _AI.COST = os.path.join(os.environ["GUIDE_LEARN"], "cost.jsonl")
try:
    _AI.call(_AI.HAIKU, "x", "test", system="규칙", quiet=True)
finally:
    _an.Anthropic = _c0; _AI.CACHE = True; _AI.COST = _cost0
t("GUIDE_CACHE=on: system을 캐시 블록으로 보냄", isinstance(_cap.get("system"), list) and _cap["system"][0].get("cache_control"), _cap.get("system"))

# ⑪ 11/27 밤 화면 구조화(GUIDE_GROUP, 11/28부터 기본 pos) — 인원 시트 숫자가 어느 줄 것인지
import group as _GR
def _n(text, b, click=False):
    return dict(text=text, desc="", click=click, pkg="com.korail.talk", b=b, edit=False)
pax = [_n("시트 닫기", [0, 0, 1080, 2400], True), _n("인원 선택", [56, 402, 263, 470]), _n("5", [821, 662, 913, 716]), _n("0", [821, 891, 913, 945]),
       _n("어른", [56, 625, 143, 685]), _n("13세 이상", [56, 700, 237, 756]), _n("어른 인원감소", [710, 623, 845, 758], True), _n("어른 인원증가", [913, 623, 1048, 758], True),
       _n("어린이", [56, 854, 185, 914]), _n("어린이 인원감소", [710, 852, 845, 987], True), _n("어린이 인원증가", [913, 852, 1048, 987], True),
       _n("0", [821, 1120, 913, 1174]), _n("유아", [56, 1083, 143, 1143]), _n("유아 인원감소", [710, 1081, 845, 1216], True), _n("유아 인원증가", [913, 1081, 1048, 1216], True),
       _n("선택 완료", [56, 2085, 1024, 2243], True)]
pc = B.candidates(pax)
_G0 = B.GROUP
t("GUIDE_GROUP 기본은 pos(11/28 우석님 결정, 환경변수로 끌 수 있음)", os.environ.get("GUIDE_GROUP") is not None or B.GROUP == "pos", B.GROUP)
B.GROUP = "off"
p_off = B.build_prompt("com.korail.talk", pax, pc, "어른 1명", {"PAX": "어른:1"})
t("(끔) 프롬프트에 [같은 줄 · 묶음] 없음 · 「0」은 한 번만(옛 동작)", "[같은 줄" not in p_off and p_off.count("/ 0") <= 1, p_off[-400:])
B.GROUP = "pos"
p_pos = B.build_prompt("com.korail.talk", pax, pc, "어른 1명", {"PAX": "어른:1"})
rows = [l for l in p_pos.splitlines() if l.startswith("줄:")]
ar = next((l for l in rows if "'어른'" in l), "")
t("GUIDE_GROUP=pos: 어른 줄에 숫자 5와 어른 버튼이 같이", "'5'" in ar and "어른 인원감소" in ar and "어른 인원증가" in ar and "'0'" not in ar, rows)
t("GUIDE_GROUP=pos: 줄 안은 왼 → 오른(감소 · 5 · 증가)", ar.index("인원감소") < ar.index("'5'") < ar.index("인원증가"), ar)
t("GUIDE_GROUP=pos: 어린이 · 유아 줄에 각각 「0」", sum(1 for l in rows if "'0'" in l) == 2, rows)
t("GUIDE_GROUP=pos: 줄에 넣은 글자는 [화면 글자]에서 빠짐", "/ 5" not in p_pos and "5 /" not in p_pos.split("[같은 줄")[0], p_pos[-900:])
t("GUIDE_GROUP=pos: 후보 번호 · 버튼 목록은 그대로", p_off.split("[누를 수 있는 버튼]")[1] == p_pos.split("[누를 수 있는 버튼]")[1])
B.GROUP = "parent"
t("GUIDE_GROUP=parent: 바깥 칸 없는 평평한 화면은 그대로(묶음 없음)", "[같은 줄" not in B.build_prompt("com.korail.talk", pax, pc, "어른 1명", {}))
card = [_n("", [0, 0, 1080, 2400]), _n("", [0, 500, 1080, 800]), _n("맥도날드 ○○점", [40, 520, 600, 580]), _n("4.7", [40, 600, 120, 650]),
        _n("1.2km", [140, 600, 300, 650]), _n("자세히", [800, 700, 1000, 780], True), _n("다른 글", [40, 1500, 400, 1560])]
g_txt, g_used = _GR.render(card, B.candidates(card), "parent")
t("GUIDE_GROUP=parent: 같은 바깥 칸 안 글자 · 버튼이 한 묶음", "묶음:" in g_txt and "'4.7'" in g_txt and "자세히" in g_txt and "다른 글" not in g_txt, g_txt)
B.GROUP = "both"
t("GUIDE_GROUP=both: 평평한 화면은 pos 줄로", "'5'" in next((l for l in B.build_prompt("com.korail.talk", pax, pc, "x", {}).splitlines() if "'어른'" in l), ""))
B.GROUP = _G0
t("GUIDE_GROUP: 모르는 값은 아무것도 안 함", _GR.render(pax, pc, "xyz") == ("", set()))

# ⑫ 11/27 밤 AI 라우팅(GUIDE_ROUTER) · 짧은 판단 캐시(GUIDE_QCACHE), 둘 다 기본 끔
import route as _RT, qcache as _QC
def _ask_log(answers, ns=None, cands=None):
    q, log = list(answers), []
    c0 = _AI.call
    def fake(*a, **k):
        log.append(k.get("effort")); return _json.dumps(q.pop(0), ensure_ascii=False)
    _AI.call = fake
    try:
        return REAL_ASK("com.korail.talk", ns or jk, cands or jc, "서울에서 부산", SL)[0], log
    finally:
        _AI.call = c0
GOOD = {"action": "TAP", "pick": jp, "say": "'열차 조회' 누르세요", "confidence": 0.95}
t("GUIDE_ROUTER · GUIDE_QCACHE 기본은 끔", B.ROUTER == "off" and not B.QCACHE, (B.ROUTER, B.QCACHE))
o, lg = _ask_log([GOOD])
t("(끔) AI는 지금 설정(medium) 한 번 · 이름표 없음", lg == [B.EFFORT] and "_route" not in o, (lg, o.get("_route")))
B.ROUTER = "cascade"
o, lg = _ask_log([GOOD])
t("GUIDE_ROUTER=cascade: low 답이 확신 높은 TAP이면 low 한 번으로 끝", lg == ["low"] and o["_route"].startswith("low"), (lg, o.get("_route")))
o, lg = _ask_log([dict(GOOD, confidence=0.5), GOOD])
t("GUIDE_ROUTER=cascade: 확신 낮으면 medium으로 다시", lg == ["low", B.EFFORT] and "다시" in o["_route"], (lg, o.get("_route")))
o, lg = _ask_log([dict(GOOD, action="NEED_IMAGE", pick="", confidence=0.99), GOOD])
t("GUIDE_ROUTER=cascade: low가 사진 · 묻기 · 멈춤이면 medium으로 다시", lg == ["low", B.EFFORT], lg)
o, lg = _ask_log([dict(GOOD, pick="c999"), GOOD])
t("GUIDE_ROUTER=cascade: low가 하네스에 걸리면 medium으로(low 다시 묻기 없음)", lg == ["low", B.EFFORT] and o["pick"] == jp, lg)
B.ROUTER = "small"
o, lg = _ask_log([dict(GOOD, pick=next(c["id"] for c in pc if "어른 인원감소" in c["text"]))], pax, pc)
t("GUIDE_ROUTER=small: 숫자 칸 있는 인원 시트는 어려운 화면 → medium", lg == [B.EFFORT], (lg, _RT.easy(pax, pc)))
t("GUIDE_ROUTER: 쉬운 화면 판단(후보 적고 숫자 · 빈 칸 없음)", _RT.easy(_ns("출발역", "도착역", "열차 조회"), B.candidates(_ns("출발역", "도착역", "열차 조회")))[0])
B.ROUTER = "off"
B.QCACHE = True; _QC.clear()
o1, lg1 = _ask_log([GOOD])
o2, lg2 = _ask_log([GOOD])
t("GUIDE_QCACHE=on: 똑같은 요청 두 번째는 AI 안 부름", lg1 == [B.EFFORT] and lg2 == [] and o2.get("_qcache") and o2["pick"] == jp, (lg1, lg2))
B.HIST.append("다른 일 하나"); o3, lg3 = _ask_log([GOOD]); B.HIST.pop()
t("GUIDE_QCACHE=on: [지금까지]가 하나만 달라도 다시 AI", lg3 == [B.EFFORT], lg3)
_QC.clear(); _ask_log([GOOD]); B.reject(B.fingerprint(jk), {"pick_text": "열차 조회"}); B.HIST.pop()
o4, lg4 = _ask_log([GOOD])
t("GUIDE_QCACHE=on: 그 화면이 「안 됨」이면 캐시 지움", lg4 == [B.EFFORT], lg4)
B.REJ.clear(); B.STATS["rejected"] = 0
_QC.clear(); _ask_log([dict(GOOD, confidence=0.5)])
t("GUIDE_QCACHE=on: 확신 낮은 답은 안 넣음", not _QC.C)
_QC.clear(); _ask_log([dict(GOOD, pick="c999"), GOOD])
t("GUIDE_QCACHE=on: 하네스가 다시 물은 답은 안 넣음", not _QC.C)
k = _QC.key("m", "e", True, "s", "u"); _QC.put(k, dict(GOOD), "fp", now=0)
t("GUIDE_QCACHE: 유효 시간 지나면 안 꺼냄", _QC.get(k, now=_QC.TTL + 1) is None)
_QC.put(k, dict(GOOD), "fp"); _QC.get(k); _QC.get(k)
t("GUIDE_QCACHE: 같은 답은 GUIDE_QCACHE_MAX번까지만", _QC.get(k) is None)
B.QCACHE = False; _QC.clear()

print(f"\n{ok}/{ok + bad} 통과")
sys.exit(1 if bad else 0)
