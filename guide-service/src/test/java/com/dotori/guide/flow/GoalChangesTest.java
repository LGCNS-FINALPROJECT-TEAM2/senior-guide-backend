package com.dotori.guide.flow;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** C2 뜻 검사 S5와 같은 판정인지(한 값 → 목록만 너그럽게). 앞 · 뒤 slots와 changes를 JSON으로 적는다. */
class GoalChangesTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', value = {
            // 한 값 칸
            "true  | {'a':'대전'} | {'a':'울산'} | [{'slot':'a','op':'set','before':'대전','value':'울산'}]",
            "true  | {} | {'a':2} | [{'slot':'a','op':'add','value':2}]",
            "true  | {'a':2} | {'a':null} | [{'slot':'a','op':'remove','before':2}]",
            "true  | {'a':null} | {} | []",
            "false | {'a':'대전'} | {'a':'부산'} | [{'slot':'a','op':'set','before':'대전','value':'울산'}]",
            "false | {'a':'대전'} | {'a':'울산'} | [{'slot':'a','op':'set','before':'서울','value':'울산'}]",
            "false | {'a':'대전'} | {'a':'울산'} | [{'slot':'a','op':'set','value':'울산'}]",
            "false | {'a':'대전'} | {'a':'울산'} | [{'slot':'a','op':'add','before':'대전','value':'울산'}]",
            "false | {'a':'대전'} | {'a':'울산'} | [{'slot':'a','op':'set','before':'대전','value':'울산'},{'slot':'a','op':'set','before':'대전','value':'울산'}]",
            "false | {'a':'대전','d':1} | {'a':'울산','d':2} | [{'slot':'a','op':'set','before':'대전','value':'울산'}]",
            "false | {'a':'대전'} | {'a':'대전'} | [{'slot':'a','op':'set','before':'대전','value':'대전'}]",
            // 목록 칸
            "true  | {'m':['밥']} | {'m':['밥','국']} | [{'slot':'m','op':'add','value':'국'}]",
            "true  | {'m':['밥','국']} | {'m':['면','국']} | [{'slot':'m','op':'add','value':'면'},{'slot':'m','op':'remove','before':'밥'}]",
            "true  | {} | {'m':['밥','밥']} | [{'slot':'m','op':'add','value':'밥'},{'slot':'m','op':'add','value':'밥'}]",
            // AI-02는 하나일 때 글자, 더하면 목록(시나리오 v0.5 「탕수육 추가」)
            "true  | {'m':'밥','q':1} | {'m':['밥','국'],'q':[1,1]} | [{'slot':'m','op':'add','value':'국'},{'slot':'q','op':'add','value':1}]",
            "false | {'m':'밥'} | {'m':['면','국']} | [{'slot':'m','op':'add','value':'국'}]",
            "false | {} | {'m':['밥','밥']} | [{'slot':'m','op':'add','value':'밥'}]",
            "false | {'m':['밥']} | {'m':['국']} | [{'slot':'m','op':'set','before':['밥'],'value':['국']}]",
            "false | {'m':['밥']} | {'m':'국'} | [{'slot':'m','op':'set','before':['밥'],'value':'국'}]",
    })
    @SuppressWarnings("unchecked")
    void sameRuleAsContractS5(boolean ok, String before, String after, String changes) throws Exception {
        String wrong = GoalChanges.mismatch(mapper, mapper.readValue(q(before), Map.class),
                mapper.readValue(q(after), Map.class), mapper.readTree(q(changes)));
        assertThat(wrong == null).isEqualTo(ok);
        if (!ok) {
            // 이유는 로그에 남으므로 어르신이 말한 값이 없어야 함
            assertThat(wrong).doesNotContain("대전", "울산", "부산", "밥");
        }
    }

    private static String q(String s) {
        return s.trim().replace('\'', '"');
    }
}
