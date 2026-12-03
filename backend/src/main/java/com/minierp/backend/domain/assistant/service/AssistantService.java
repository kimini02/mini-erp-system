package com.minierp.backend.domain.assistant.service;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUnion;
import com.anthropic.models.messages.ToolUseBlock;
import com.anthropic.models.messages.Usage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minierp.backend.domain.assistant.AssistantEnabled;
import com.minierp.backend.domain.assistant.AssistantProperties;
import com.minierp.backend.domain.assistant.dto.ChatRequest;
import com.minierp.backend.domain.assistant.dto.ChatResponse;
import com.minierp.backend.domain.assistant.dto.FeedbackRequest;
import com.minierp.backend.domain.assistant.dto.HistoryTurn;
import com.minierp.backend.domain.assistant.gateway.ClaudeGateway;
import com.minierp.backend.domain.assistant.gateway.ModelCallException;
import com.minierp.backend.domain.assistant.repository.AssistantLogStore;
import com.minierp.backend.domain.assistant.repository.AssistantQueries;
import com.minierp.backend.domain.assistant.tool.ToolRegistry;
import com.minierp.backend.domain.assistant.tool.ToolRun;
import com.minierp.backend.domain.assistant.tool.ToolSource;
import com.minierp.backend.global.exception.BusinessException;
import com.minierp.backend.global.exception.ErrorCode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * AI 비서 질문 처리: 한도 → Claude 호출과 도구 실행 반복 → 최종 답 → 기록.
 *
 * <p>트랜잭션을 걸지 않는다. Claude 응답을 기다리는 동안 DB 연결을 잡고 있지 않도록, DB는 도구 실행(각 서비스의 짧은 읽기 트랜잭션)과
 * 마지막 기록 저장(짧은 쓰기 트랜잭션)에서만 쓴다.
 *
 * <p>루프 규칙: 응답 내용(thinking 블록 포함)을 고치지 않고 그대로 대화에 붙이고, 대화 기록을 잘라내거나 바꾸지 않는다(append-only).
 * 한 응답의 도구 호출이 여러 개면 결과를 한 user 메시지에 모아 돌려준다.
 */
@Slf4j
@AssistantEnabled
@Service
@RequiredArgsConstructor
public class AssistantService {
    static final String ITERATION_LIMIT = "ITERATION_LIMIT";
    static final String TIMEOUT = "TIMEOUT";
    static final String MAX_TOKENS = "MAX_TOKENS";
    static final String MODEL_REFUSAL = "MODEL_REFUSAL";
    static final String BAD_OUTPUT = "BAD_OUTPUT";
    static final String UPSTREAM_ERROR = "UPSTREAM_ERROR";
    private static final Map<String, String> FAILED_MESSAGES = Map.of(
            ITERATION_LIMIT, "질문이 복잡해서 끝까지 확인하지 못했어요. 질문을 나누어 다시 물어봐 주세요.",
            TIMEOUT, "답을 만드는 데 시간이 너무 오래 걸려 멈췄어요. 잠시 뒤에 다시 물어봐 주세요.",
            MAX_TOKENS, "답이 너무 길어져 끝까지 만들지 못했어요. 질문을 더 좁혀서 물어봐 주세요.",
            MODEL_REFUSAL, "AI가 이 질문에는 답하지 않았어요. 질문을 바꾸거나 해당 화면에서 직접 확인해 주세요.",
            BAD_OUTPUT, "답을 정리하지 못했어요. 다시 한 번 물어봐 주세요.");

    private final AssistantProperties properties;
    private final ClaudeGateway gateway;
    private final ToolRegistry registry;
    private final AssistantPrompt prompt;
    private final AssistantQueries queries;
    private final AssistantLimitStore limits;
    private final AssistantLogStore logs;
    private final ObjectMapper mapper;

    /** 컨트롤러가 돌려줄 응답과, 평가 러너가 쓰는 도구 호출 기록. */
    public record Outcome(ChatResponse response, List<ToolRun> toolRuns) {
    }

    public Outcome chat(long actor, ChatRequest request) {
        String question = validQuestion(request);
        List<MessageParam> history = validHistory(request);
        String slot = limits.acquireSlot(actor);
        try {
            limits.countToday(actor);
            return run(actor, question, history);
        } finally {
            limits.release(slot);
        }
    }

    /**
     * "답이 틀렸어요" 표시. 이유 코드만 남기고 답·질문은 새로 저장하지 않는다.
     * 없는 번호와 남의 번호는 똑같이 404로 답해 다른 사람 요청이 있는지 알려 주지 않는다.
     */
    public void feedback(long actor, FeedbackRequest request) {
        long id = validRequestId(request);
        FeedbackReason reason = FeedbackReason.of(request.reason())
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT_VALUE, "이유를 골라 주세요."));
        if (!logs.markWrong(id, actor, reason)) {
            if (logs.existsFor(id, actor)) {
                throw new BusinessException(ErrorCode.DUPLICATE_RESOURCE, "이미 알려 주신 답이에요.");
            }
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "표시할 답을 찾을 수 없어요.");
        }
    }

    private static long validRequestId(FeedbackRequest request) {
        String raw = request == null ? null : request.requestId();
        if (raw == null || !raw.matches("[1-9][0-9]{0,17}")) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE, "답 번호가 올바르지 않아요.");
        }
        return Long.parseLong(raw);
    }

    private Outcome run(long actor, String question, List<MessageParam> history) {
        long started = System.nanoTime();
        long deadline = started + properties.getTimeout().toNanos();
        Map<String, Object> asker = queries.findAskerProfile(actor);
        List<MessageParam> messages = new ArrayList<>(history);
        messages.add(MessageParam.ofUser(prompt.userTurn(asker, question)));
        List<ToolUnion> tools = registry.sdkTools();
        var outputConfig = prompt.outputConfig(properties.getEffort());
        Totals totals = new Totals();
        List<ToolRun> toolRuns = new ArrayList<>();
        Map<String, String> seenSources = new LinkedHashMap<>();
        Result result = null;
        while (result == null) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                result = Result.failed(TIMEOUT);
                break;
            }
            MessageCreateParams params = MessageCreateParams.builder()
                    .model(properties.getModel())
                    .maxTokens(properties.getMaxTokens())
                    // 매번 같은 지시문만 시스템에 둔다. cache_control은 도구 목록(앞)과 시스템까지를 한 덩어리로 캐시한다.
                    .systemOfTextBlockParams(List.of(TextBlockParam.builder().text(AssistantPrompt.SYSTEM)
                            .cacheControl(CacheControlEphemeral.builder().build()).build()))
                    .tools(tools)
                    .outputConfig(outputConfig)
                    .messages(messages)
                    .build();
            Message reply;
            try {
                reply = callModel(params, deadline);
            } catch (ModelCallException e) {
                // 429·529·5xx·시간 초과·연결 오류: 재시도까지 해도 안 됐다. 사용자에게는 "잠시 뒤 다시"로 안내하고 오류 코드를 남긴다.
                log.warn("AI 비서 모델 호출 실패: code={}, status={}", e.errorCode(), e.status());
                save(actor, question, Result.failed(e.errorCode()), totals, toolRuns, started);
                throw new BusinessException(ErrorCode.ASSISTANT_UNAVAILABLE);
            } catch (RuntimeException e) {
                log.warn("AI 비서 모델 호출 중 예상하지 못한 오류", e);
                save(actor, question, Result.failed(UPSTREAM_ERROR), totals, toolRuns, started);
                throw new BusinessException(ErrorCode.ASSISTANT_UNAVAILABLE);
            }
            totals.add(reply.usage());
            String stop = reply.stopReason().map(reason -> reason.asString()).orElse("");
            switch (stop) {
                case "end_turn" -> result = finish(reply, seenSources);
                case "tool_use" -> {
                    if (totals.iterations >= properties.getMaxIterations()) {
                        // 결과를 돌려줘도 더 부를 수 없으므로 도구를 실행하지 않고 멈춘다.
                        result = Result.failed(ITERATION_LIMIT);
                        break;
                    }
                    // 응답을 고치지 않고 그대로 붙인다(thinking 블록 포함).
                    messages.add(reply.toParam());
                    messages.add(MessageParam.ofUserOfContentBlockParams(runTools(actor, reply, toolRuns, seenSources)));
                }
                case "max_tokens" -> result = Result.failed(MAX_TOKENS);
                case "refusal" -> {
                    log.warn("AI 비서 모델 거절: category={}", reply.stopDetails().map(details -> String.valueOf(details.category())).orElse("null"));
                    result = Result.failed(MODEL_REFUSAL);
                }
                default -> {
                    log.warn("AI 비서 예상하지 못한 stop_reason: {}", stop);
                    result = Result.failed(BAD_OUTPUT);
                }
            }
        }
        return new Outcome(save(actor, question, result, totals, toolRuns, started), toolRuns);
    }

    /**
     * Claude 호출 한 번(필요하면 재시도 포함). 시도마다 제한 시간 = min(요청당 제한, 남은 전체 시간)이라서
     * 재시도까지 포함해도 질문 전체 제한 시간(30초)을 넘지 않는다. 재시도는 다시 해도 되는 실패(429·529·5xx·시간 초과·연결 오류)에만,
     * 대기 뒤에도 최소 시간이 남아 있을 때만 한다.
     */
    private Message callModel(MessageCreateParams params, long deadline) {
        int retries = 0;
        while (true) {
            long remaining = deadline - System.nanoTime();
            Duration timeout = Duration.ofNanos(Math.max(1, remaining));
            if (timeout.compareTo(properties.getRequestTimeout()) > 0) {
                timeout = properties.getRequestTimeout();
            }
            try {
                return gateway.create(params, timeout);
            } catch (ModelCallException e) {
                long left = deadline - System.nanoTime() - properties.getRetryBackoff().toNanos();
                if (!e.retryable() || retries >= properties.getMaxRetries() || left < properties.getMinAttemptTime().toNanos()) {
                    throw e;
                }
                retries++;
                log.info("AI 비서 모델 호출 재시도 {}/{}: code={}", retries, properties.getMaxRetries(), e.errorCode());
                try {
                    Thread.sleep(properties.getRetryBackoff().toMillis());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** 응답 안의 도구 호출을 모두 실행해 tool_result 블록 목록(한 user 메시지에 들어갈 것)으로 만든다. */
    private List<ContentBlockParam> runTools(long actor, Message reply, List<ToolRun> toolRuns, Map<String, String> seenSources) {
        List<ContentBlockParam> results = new ArrayList<>();
        for (ContentBlock block : reply.content()) {
            ToolUseBlock use = block.toolUse().orElse(null);
            if (use == null) {
                continue;
            }
            JsonNode input = ObjectMappers.jsonMapper().valueToTree(use._input());
            ToolRun run;
            if (toolRuns.size() >= properties.getMaxToolCalls()) {
                run = registry.rejected(use.name(), input, "TOOL_LIMIT",
                        "이번 질문에서 쓸 수 있는 도구 호출 횟수(" + properties.getMaxToolCalls() + "회)를 모두 썼습니다. 지금까지 얻은 결과로 답하세요.");
            } else {
                run = registry.execute(actor, use.name(), input);
            }
            toolRuns.add(run);
            run.sources().forEach(source -> seenSources.putIfAbsent(source.path(), source.label()));
            results.add(ContentBlockParam.ofToolResult(ToolResultBlockParam.builder().toolUseId(use.id())
                    .content(run.content()).isError(run.error()).build()));
        }
        return results;
    }

    /** 정상 종료: 마지막 턴의 텍스트를 구조화된 답으로 읽는다. */
    private Result finish(Message reply, Map<String, String> seenSources) {
        String text = reply.content().stream().flatMap(block -> block.text().stream()).map(block -> block.text())
                .reduce("", String::concat);
        FinalAnswer answer;
        try {
            answer = mapper.readValue(text, FinalAnswer.class);
        } catch (Exception e) {
            log.warn("AI 비서 최종 답 형식 오류: {}", e.toString());
            return Result.failed(BAD_OUTPUT);
        }
        if (answer.status() == null || !AssistantPrompt.STATUSES.contains(answer.status())
                || answer.answer() == null || answer.answer().isBlank()) {
            return Result.failed(BAD_OUTPUT);
        }
        String reason = "REFUSE".equals(answer.status()) && AssistantPrompt.REFUSE_REASONS.contains(answer.refuseReason())
                && !"NONE".equals(answer.refuseReason()) ? answer.refuseReason() : null;
        // 근거 링크는 모델이 지어내지 못한다: 이번 질문에서 도구가 실제로 돌려준 경로만 남긴다.
        List<ChatResponse.Link> links = new ArrayList<>();
        Set<String> added = new java.util.HashSet<>();
        for (String path : answer.sources() == null ? List.<String>of() : answer.sources()) {
            if (seenSources.containsKey(path) && added.add(path)) {
                links.add(new ChatResponse.Link(seenSources.get(path), path));
            }
        }
        return new Result(answer.status(), reason, answer.answer(), links, null);
    }

    private ChatResponse save(long actor, String question, Result result, Totals totals, List<ToolRun> toolRuns, long started) {
        long latency = (System.nanoTime() - started) / 1_000_000;
        String requestId = null;
        try {
            long id = logs.save(new AssistantRecord(actor, question, result.status, result.refuseReason, properties.getModel(),
                    properties.getEffort(), totals.iterations, totals.input, totals.output, totals.cacheRead, totals.cacheWrite,
                    latency, result.errorCode), toolRuns);
            requestId = Long.toString(id);
        } catch (RuntimeException e) {
            // 기록 실패가 사용자 답을 막지 않게 한다. 운영에서는 이 로그로 알아챈다.
            log.error("AI 비서 기록 저장 실패", e);
        }
        return new ChatResponse(result.status, result.refuseReason, result.answer, result.links, requestId);
    }

    private String validQuestion(ChatRequest request) {
        String question = request == null || request.question() == null ? "" : request.question().strip();
        if (question.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE, "질문을 입력해 주세요.");
        }
        if (question.length() > properties.getMaxQuestionLength()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE,
                    "질문은 " + properties.getMaxQuestionLength() + "자까지 쓸 수 있어요.");
        }
        return question;
    }

    /** 이전 대화는 클라이언트가 보낸 값이라 믿지 않는다. 역할·길이만 확인하고 최근 몇 개만 쓴다. */
    private List<MessageParam> validHistory(ChatRequest request) {
        List<HistoryTurn> turns = request.history() == null ? List.of() : request.history();
        List<MessageParam> result = new ArrayList<>();
        int from = Math.max(0, turns.size() - properties.getHistoryMessages());
        for (HistoryTurn turn : turns.subList(from, turns.size())) {
            if (turn == null || turn.content() == null || turn.content().isBlank()
                    || turn.content().length() > properties.getMaxHistoryMessageLength()
                    || !("user".equals(turn.role()) || "assistant".equals(turn.role()))) {
                throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE, "이전 대화 형식이 올바르지 않아요.");
            }
            // 맨 앞은 사용자 메시지여야 한다.
            if (result.isEmpty() && "assistant".equals(turn.role())) {
                continue;
            }
            result.add("user".equals(turn.role()) ? MessageParam.ofUser(turn.content()) : MessageParam.ofAssistant(turn.content()));
        }
        return result;
    }

    private record Result(String status, String refuseReason, String answer, List<ChatResponse.Link> links, String errorCode) {
        static Result failed(String errorCode) {
            return new Result("FAILED", null, FAILED_MESSAGES.getOrDefault(errorCode, FAILED_MESSAGES.get(BAD_OUTPUT)), List.of(), errorCode);
        }
    }

    /** 질문 하나에서 모델 호출 전체의 토큰 합. */
    private static final class Totals {
        int iterations;
        long input;
        long output;
        long cacheRead;
        long cacheWrite;

        void add(Usage usage) {
            iterations++;
            input += usage.inputTokens();
            output += usage.outputTokens();
            cacheRead += usage.cacheReadInputTokens().orElse(0L);
            cacheWrite += usage.cacheCreationInputTokens().orElse(0L);
        }
    }
}
