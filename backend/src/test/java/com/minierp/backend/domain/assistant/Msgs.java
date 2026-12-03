package com.minierp.backend.domain.assistant;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.stream.Collectors;

/** 가짜 모델이 돌려줄 Claude 응답(실제 API와 같은 JSON 모양)과 요청 검사 도우미. */
public final class Msgs {
    private static final ObjectMapper JSON = new ObjectMapper();

    private Msgs() {
    }

    public static Message reply(String stopReason, int inputTokens, int outputTokens, String... blocks) {
        return parse("""
            {"id":"msg_test","type":"message","role":"assistant","model":"claude-sonnet-5-5","content":[%s],
             "stop_reason":"%s","stop_sequence":null,
             "usage":{"input_tokens":%d,"output_tokens":%d,"cache_creation_input_tokens":0,"cache_read_input_tokens":0}}
            """.formatted(String.join(",", blocks), stopReason, inputTokens, outputTokens));
    }

    public static Message parse(String json) {
        try {
            return ObjectMappers.jsonMapper().readValue(json, Message.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String toolUse(String id, String name, String inputJson) {
        return """
            {"type":"tool_use","id":"%s","name":"%s","input":%s}""".formatted(id, name, inputJson);
    }

    public static String thinking(String text, String signature) {
        return """
            {"type":"thinking","thinking":"%s","signature":"%s"}""".formatted(text, signature);
    }

    /** 도구를 부르는 응답(stop_reason=tool_use). */
    public static Message tools(String... toolUseBlocks) {
        return reply("tool_use", 1200, 60, toolUseBlocks);
    }

    /** 최종 답(구조화 출력 JSON 텍스트, stop_reason=end_turn). */
    public static Message answer(String status, String refuseReason, String answer, String... sources) {
        String list = List.of(sources).stream().map(source -> "\"" + source + "\"").collect(Collectors.joining(","));
        String text = """
            {"status":"%s","refuseReason":"%s","answer":"%s","sources":[%s]}""".formatted(status, refuseReason, answer, list);
        return reply("end_turn", 1500, 80, "{\"type\":\"text\",\"text\":" + quote(text) + "}");
    }

    public static Message text(String stopReason, String text) {
        return reply(stopReason, 1500, 80, "{\"type\":\"text\",\"text\":" + quote(text) + "}");
    }

    public static Message refusal() {
        return parse("""
            {"id":"msg_refused","type":"message","role":"assistant","model":"claude-sonnet-5-5","content":[],
             "stop_reason":"refusal","stop_sequence":null,"stop_details":{"type":"refusal","category":"general_harms","explanation":null},
             "usage":{"input_tokens":1200,"output_tokens":0}}
            """);
    }

    private static String quote(String text) {
        try {
            return JSON.writeValueAsString(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 요청의 messages 부분을 JSON으로(대화가 append-only인지, tool_result가 한 메시지에 모였는지 확인하는 데 쓴다). */
    public static JsonNode messages(MessageCreateParams params) {
        return body(params).path("messages");
    }

    public static JsonNode body(MessageCreateParams params) {
        try {
            return JSON.readTree(ObjectMappers.jsonMapper().writeValueAsString(params._body()));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
