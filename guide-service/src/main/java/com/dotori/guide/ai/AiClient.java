package com.dotori.guide.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

/**
 * 의도 파악(/ai/v1/intent)과 버튼 판단(/ai/v1/pick)을 부르는 경계(계약 C2 0.6.0).
 * 입력은 C2 모양 그대로의 Map, 출력은 검사 전 원본 JSON. 뜻 검사는 부르는 쪽(GuideService)이 한다.
 */
public interface AiClient {

    JsonNode intent(Map<String, Object> input, AiHeaders headers);

    JsonNode pick(Map<String, Object> input, AiHeaders headers);
}
