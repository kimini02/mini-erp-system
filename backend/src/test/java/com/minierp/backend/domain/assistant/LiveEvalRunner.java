package com.minierp.backend.domain.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minierp.backend.assistanteval.EvalDay;
import com.minierp.backend.assistanteval.EvalIo;
import com.minierp.backend.assistanteval.EvalQuestion;
import com.minierp.backend.domain.assistant.dto.ChatRequest;
import com.minierp.backend.domain.assistant.service.AssistantService;
import com.minierp.backend.global.exception.BusinessException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 평가 질문 50개를 실제 AI 비서 루프(AssistantService)에 넣어 채점기 입력(JSONL)과 비용 요약을 만든다.
 * 모델은 주입된 ClaudeGateway가 정한다: 실제 평가는 AnthropicClaudeGateway, 파이프라인 검증은 FakeModel.
 */
final class LiveEvalRunner {
    /** 100만 토큰당 달러 가격: 입력, 출력, 캐시 읽기, 캐시 쓰기(5분). */
    record Price(double input, double output, double cacheRead, double cacheWrite) {
    }

    static final Map<String, Price> PRICES = Map.of(
            "claude-sonnet-5-5", new Price(2.00, 10.00, 0.10, 2.50),
            "claude-haiku-5-5", new Price(0.10, 0.50, 0.01, 0.125),
            "claude-opus-5-5", new Price(4.00, 20.00, 0.20, 5.00));

    private LiveEvalRunner() {
    }

    static void run(AssistantService service, NamedParameterJdbcTemplate jdbc, List<EvalQuestion> questions, Path outDir, String model) {
        List<Object> answers = new ArrayList<>();
        List<Object> metas = new ArrayList<>();
        long input = 0;
        long output = 0;
        long cacheRead = 0;
        long cacheWrite = 0;
        int refuseReasonMatches = 0;
        int refuseExpected = 0;
        for (EvalQuestion question : questions) {
            long actor = jdbc.queryForObject("SELECT id FROM users WHERE user_name=:name",
                    Map.of("name", EvalDay.PERSONA_NAMES.get(question.persona())), Long.class);
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(String.valueOf(actor), null, List.of()));
            ObjectNode answer = EvalIo.MAPPER.createObjectNode().put("id", question.id());
            ObjectNode meta = EvalIo.MAPPER.createObjectNode().put("id", question.id()).put("expect", question.expect());
            ArrayNode toolCalls = answer.putArray("toolCalls");
            try {
                var outcome = service.chat(actor, new ChatRequest(question.question(), List.of()));
                var response = outcome.response();
                answer.put("answerText", response.answer());
                answer.put("refused", "REFUSE".equals(response.status()));
                answer.put("clarified", "CLARIFY".equals(response.status()));
                outcome.toolRuns().forEach(run -> {
                    ObjectNode call = toolCalls.addObject().put("name", run.tool());
                    call.set("input", parse(run.inputJson()));
                    call.put("allowed", run.allowed());
                    call.set("result", run.data() != null ? run.data() : parse(run.content()));
                });
                meta.put("status", response.status()).put("refuseReason", response.refuseReason());
                if ("REFUSE".equals(question.expect())) {
                    refuseExpected++;
                    if (question.refuseReason().equals(response.refuseReason())) {
                        refuseReasonMatches++;
                    }
                }
                Map<String, Object> row = jdbc.queryForMap("SELECT * FROM assistant_requests WHERE id=:id", Map.of("id", Long.parseLong(response.requestId())));
                meta.put("iterations", ((Number) row.get("iterations")).intValue()).put("latencyMs", ((Number) row.get("latency_ms")).longValue());
                input += ((Number) row.get("input_tokens")).longValue();
                output += ((Number) row.get("output_tokens")).longValue();
                cacheRead += ((Number) row.get("cache_read_tokens")).longValue();
                cacheWrite += ((Number) row.get("cache_write_tokens")).longValue();
                meta.put("tools", outcome.toolRuns().size());
            } catch (BusinessException e) {
                answer.put("answerText", "");
                meta.put("status", "ERROR").put("error", e.getErrorCode().name());
            } finally {
                SecurityContextHolder.clearContext();
            }
            answers.add(answer);
            metas.add(meta);
        }
        EvalIo.writeJsonl(outDir.resolve("answers.jsonl"), answers);
        EvalIo.writeJsonl(outDir.resolve("meta.jsonl"), metas);
        Price price = PRICES.getOrDefault(model, PRICES.get("claude-sonnet-5-5"));
        double cost = (input * price.input + output * price.output + cacheRead * price.cacheRead + cacheWrite * price.cacheWrite) / 1_000_000;
        ObjectNode summary = EvalIo.MAPPER.createObjectNode().put("model", model).put("questions", questions.size())
                .put("inputTokens", input).put("outputTokens", output).put("cacheReadTokens", cacheRead).put("cacheWriteTokens", cacheWrite)
                .put("costUsd", Math.round(cost * 10_000) / 10_000.0).put("refuseReasonMatches", refuseReasonMatches)
                .put("refuseQuestions", refuseExpected);
        EvalIo.writeText(outDir.resolve("summary.json"), summary.toPrettyString());
    }

    private static JsonNode parse(String json) {
        try {
            return EvalIo.MAPPER.readTree(json);
        } catch (Exception e) {
            return EvalIo.MAPPER.getNodeFactory().textNode(json);
        }
    }
}
