"""
AI 라우팅(11/27 밤 ② 판단 품질 세션, 기본 끔 GUIDE_ROUTER=off)
  쉬운 화면은 가벼운 설정(effort low)으로, 어려운 화면만 지금 설정(Haiku medium · 생각 켬)으로.
  울타리 · 빠른 길(AI 안 부름)과 로딩 규칙(GUIDE_RULE_LOADING)은 brain.guard에 그대로 있음 — 여기는 「AI를 부를 때 어떤 설정으로」만.
  모드
    off      : 늘 지금 설정(brain.EFFORT · THINK)
    small    : 「쉬운 화면」(아래 easy)이면 low, 아니면 지금 설정. AI 한 번
    cascade  : 먼저 low로 한 번. 하네스 통과 + 확신도 ≥ GUIDE_ROUTER_CONF + 행동이 TAP · SCROLL · WAIT · BACK이면 그대로,
               아니면 지금 설정으로 다시(하네스 두 번 기회 그대로). 틀리기 쉬운 답만 비싼 설정이 다시 봄
    both     : 쉬운 화면만 cascade, 나머지는 바로 지금 설정
  쉬운 화면(easy, AI 부르기 전에 앎): 후보 ≤ GUIDE_ROUTER_K(기본 20) · 글자 없는 큰 칸 0 · 숫자만 있는 글자 0(인원 · 수량 칸 아님)
  기준값은 정답셋 v0로 고름(lab/quality/결과.md)
"""
import os, re
import phone

MODE = os.environ.get("GUIDE_ROUTER", "off")
K = int(os.environ.get("GUIDE_ROUTER_K", "20"))
CONF = float(os.environ.get("GUIDE_ROUTER_CONF", "0.85"))
LIGHT = os.environ.get("GUIDE_ROUTER_LIGHT", "low")          # 가벼운 설정의 effort
LIGHT_THINK = os.environ.get("GUIDE_ROUTER_LIGHT_THINK", "on") != "off"
OK_ACTS = ("TAP", "SCROLL", "WAIT", "BACK")


def easy(ns, cands):
    """(쉬운가, 왜)"""
    if len(cands) > K:
        return False, f"후보 {len(cands)} > {K}"
    if any(c["text"] == "(글자 없는 큰 칸)" for c in cands):
        return False, "글자 없는 큰 칸"
    for n in ns:
        L = phone.label(n)
        if L and not n["click"] and re.fullmatch(r"\d+", L.strip()) and not any(phone.inside(c["b"], n["b"]) for c in cands):
            return False, "숫자만 있는 글자(인원 · 수량)"
    return True, "쉬움"


def accept_light(o):
    """가벼운 설정 답을 그대로 써도 되나(cascade)"""
    try:
        conf = float(o.get("confidence") or 0)
    except (TypeError, ValueError):
        conf = 0
    return o.get("action") in OK_ACTS and conf >= CONF


def plan(ns, cands, effort, think, mode=None):
    """[(effort, think, 시도 수, 받아들이는 함수 또는 None, 이름)] 순서대로 시도. 마지막 단계는 늘 받아들임"""
    mode = MODE if mode is None else mode
    full = (effort, think, 2, None, f"{effort}")
    if mode == "off":
        return [full]
    e, why = easy(ns, cands)
    if mode == "small":
        return [(LIGHT, LIGHT_THINK, 2, None, f"{LIGHT}(쉬움)")] if e else [dict_name(full, f"{effort}({why})")]
    if mode == "cascade":
        return [(LIGHT, LIGHT_THINK, 1, accept_light, f"{LIGHT}(확신)"), dict_name(full, f"{effort}(다시)")]
    if mode == "both":
        return [(LIGHT, LIGHT_THINK, 1, accept_light, f"{LIGHT}(확신)"), dict_name(full, f"{effort}(다시)")] if e else [dict_name(full, f"{effort}({why})")]
    return [full]


def dict_name(t, name):
    return t[:4] + (name,)
