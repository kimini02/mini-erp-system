package com.minierp.backend.domain.assistant.gateway;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minierp.backend.domain.assistant.AssistantEnabled;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 로컬 화면 개발용 가짜 모델(workflow.ai.provider=fake, local·test 프로필 전용 — AssistantProviderGuard). 외부로 아무것도 보내지 않는다.
 *
 * <p>실제 모델처럼 두 번에 나눠 답한다: 질문의 낱말로 도구를 골라 tool_use를 돌려주고, 서버가 실제 권한 검사·조회를 거쳐 만든
 * tool_result를 받으면 그 값으로 최종 답을 만든다. 그래서 루프·도구·권한·기록·근거 링크는 실제와 같은 코드를 지난다.
 * 낱말 고르기는 화면 확인에 필요한 만큼만 있고 AI의 판단을 흉내 내지 않는다.
 *
 * <p>화면 상태를 만드는 낱말: "실패"(도구만 계속 불러 FAILED), "장애"(503), "천천히"(12초 뒤 답).
 */
@Slf4j
@AssistantEnabled
@ConditionalOnProperty(name = "workflow.ai.provider", havingValue = "fake")
@Component
public class FakeClaudeGateway implements ClaudeGateway {
    private static final Duration SLOW = Duration.ofSeconds(12);
    private static final Pattern TODAY = Pattern.compile("오늘: (\\d{4}-\\d{2}-\\d{2})");
    private static final Pattern WEEK = Pattern.compile("이번 주: (\\d{4}-\\d{2}-\\d{2})");
    /** "윤지호 연차", "박서준 팀장님이 결재"처럼 다른 사람 이름 뒤에 개인 기록을 묻는 모양 */
    private static final Pattern OTHER_PERSON = Pattern.compile(
            "(?<![가-힣])([가-힣]{3})(?:\\s?(?:팀장님|팀장|님|씨|사원|대리))?(?:이|가|의)?\\s+(?:남은\\s*)?(?:연차|근태|출근|지각|결재)");
    private static final Set<String> NOT_NAMES = Set.of("올해는", "올해도", "우리팀", "그리고", "그러면", "지금은", "오늘은");

    private final ObjectMapper mapper = new ObjectMapper();

    public FakeClaudeGateway() {
        log.warn("AI 비서가 가짜 모델(workflow.ai.provider=fake)을 씁니다. 답은 정해 둔 문장이며 Claude를 부르지 않습니다.");
    }

    @Override
    public Message create(MessageCreateParams params, Duration timeout) {
        String turn = lastQuestionTurn(params.messages());
        String question = turn.substring(turn.lastIndexOf("[질문]\n") + "[질문]\n".length());
        List<ToolResultBlockParam> results = toolResults(params.messages().get(params.messages().size() - 1));
        if (question.contains("장애")) {
            throw new ModelCallException(ModelCallException.Kind.REQUEST_ERROR, 0, "가짜 모델이 흉내 낸 장애", null);
        }
        if (question.contains("실패")) {
            return toolUse("get_my_leave_balance", mapper.createObjectNode());
        }
        if (!results.isEmpty()) {
            return answerFrom(results.get(0));
        }
        if (question.contains("천천히")) {
            sleep(SLOW.compareTo(timeout) < 0 ? SLOW : timeout);
        }
        return firstReply(question, turn);
    }

    private Message firstReply(String question, String turn) {
        if (matches(question, "승인해|반려해|신청해|써 ?줘|올려 ?줘")) {
            return finalAnswer("REFUSE", "ACTION", "저는 조회만 할 수 있어요. 신청과 승인은 해당 화면에서 직접 해 주세요.");
        }
        if (matches(question, "급여|월급|연봉|날씨|점심")) {
            return finalAnswer("REFUSE", "SCOPE", "그 질문은 지원하지 않아요. 연차·근태·결재·휴가자·공휴일을 물어봐 주세요.");
        }
        if (matches(question, "전 ?직원|모든 직원|순위")) {
            return finalAnswer("REFUSE", "SCOPE", "전 직원 표나 순위는 지원하지 않아요. 내 정보와 우리 부서 휴가자를 알려 드릴 수 있어요.");
        }
        Matcher person = OTHER_PERSON.matcher(question);
        if (question.contains("사유") || (person.find() && !NOT_NAMES.contains(person.group(1)))) {
            return finalAnswer("REFUSE", "PERMISSION", "다른 분의 개인 기록은 알려 드릴 수 없어요. 본인이 볼 수 있는 정보만 답해요.");
        }
        if (matches(question, "그거|그 사람|그때")) {
            return finalAnswer("CLARIFY", "NONE", "어떤 것을 말씀하시는지 알려 주세요. 연차, 결재, 휴가자, 공휴일 중 무엇이 궁금하세요?");
        }
        if (matches(question, "휴가자|휴가인|휴가 ?중|휴가 ?간")) {
            LocalDate today = date(TODAY, turn);
            LocalDate from = today;
            LocalDate to = today;
            if (question.contains("주")) {
                LocalDate monday = date(WEEK, turn);
                from = question.contains("다음") ? monday.plusWeeks(1) : monday;
                to = from.plusDays(6);
            }
            return toolUse("list_leaves_on", mapper.createObjectNode().put("from", from.toString()).put("to", to.toString()));
        }
        if (matches(question, "공휴일|쉬는 ?날")) {
            LocalDate today = date(TODAY, turn);
            return toolUse("list_holidays",
                    mapper.createObjectNode().put("from", today.toString()).put("to", today.plusDays(365).toString()));
        }
        if (question.contains("결재")) {
            return toolUse("list_my_pending_approvals", mapper.createObjectNode());
        }
        if (matches(question, "지각|출근|퇴근|근태|조퇴")) {
            return toolUse("get_my_attendance", mapper.createObjectNode());
        }
        if (matches(question, "연차|휴가")) {
            return toolUse("get_my_leave_balance", mapper.createObjectNode());
        }
        return finalAnswer("CLARIFY", "NONE", "무엇을 알려 드릴까요? 연차, 근태, 결재, 휴가자, 공휴일을 물어볼 수 있어요.");
    }

    /** 서버가 돌려준 도구 결과로 답을 만든다. 권한 거절이면 거절로 답한다. */
    private Message answerFrom(ToolResultBlockParam result) {
        JsonNode body = read(result.content().flatMap(content -> content.string()).orElse("{}"));
        if ("tool_error".equals(body.path("type").asText())) {
            return "PERMISSION_DENIED".equals(body.path("error").asText())
                    ? finalAnswer("REFUSE", "PERMISSION", "이 정보를 볼 권한이 없어요.")
                    : finalAnswer("ANSWER", "NONE", "지금은 조회하지 못했어요.");
        }
        JsonNode data = body.path("data");
        List<String> sources = new ArrayList<>();
        body.path("sources").forEach(source -> sources.add(source.path("path").asText()));
        String text = switch (body.path("tool").asText()) {
            case "get_my_leave_balance" -> "올해 남은 연차는 " + data.path("available").asText() + "일이에요. 부여 "
                    + data.path("granted").asText() + "일 중 " + data.path("used").asText() + "일을 썼고, 결재 중인 "
                    + data.path("reserved").asText() + "일은 미리 빼 두었어요.";
            case "get_my_attendance" -> "오늘 출근 기록은 " + data.path("today").path("clockIn").asText("없음").replace("null", "없음")
                    + "이에요. 이번 달 지각 " + data.path("month").path("late").asText() + "번, 조퇴 "
                    + data.path("month").path("early").asText() + "번이에요.";
            case "list_my_pending_approvals" -> data.path("total").asInt() == 0 ? "지금 결재할 문서가 없어요."
                    : "결재할 문서가 " + data.path("total").asText() + "건 있어요." + lines(data.path("items"),
                            item -> item.path("docNo").asText() + " " + item.path("title").asText() + " ("
                                    + item.path("drafter").path("name").asText() + ")");
            case "list_leaves_on" -> data.path("leaves").isEmpty()
                    ? data.path("scopeDepartment").asText() + "에는 그 기간에 승인된 휴가자가 없어요."
                    : data.path("scopeDepartment").asText() + "의 승인된 휴가자는 " + data.path("total").asText() + "건이에요."
                            + lines(data.path("leaves"), item -> item.path("name").asText() + " · " + item.path("leaveType").asText()
                                    + " (" + item.path("startDate").asText() + " ~ " + item.path("endDate").asText() + ")");
            case "list_holidays" -> data.path("holidays").isEmpty() ? "등록된 다음 공휴일이 없어요."
                    : "다음 공휴일은 " + data.path("holidays").get(0).path("date").asText() + " "
                            + data.path("holidays").get(0).path("name").asText() + "이에요.";
            default -> "확인했어요.";
        };
        return finalAnswer("ANSWER", "NONE", text, sources.toArray(String[]::new));
    }

    private static String lines(JsonNode items, java.util.function.Function<JsonNode, String> line) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < Math.min(items.size(), 5); i++) {
            text.append("\n• ").append(line.apply(items.get(i)));
        }
        return text.toString();
    }

    private static String lastQuestionTurn(List<MessageParam> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            String text = messages.get(i).content().string().orElse("");
            if (text.contains("[질문]\n")) {
                return text;
            }
        }
        throw new ModelCallException(ModelCallException.Kind.REQUEST_ERROR, 0, "가짜 모델이 질문을 찾지 못했습니다.", null);
    }

    private static List<ToolResultBlockParam> toolResults(MessageParam last) {
        return last.content().contentBlockParams().orElse(List.<ContentBlockParam>of()).stream()
                .flatMap(block -> block.toolResult().stream()).toList();
    }

    private Message toolUse(String name, ObjectNode input) {
        ObjectNode block = mapper.createObjectNode().put("type", "tool_use")
                .put("id", "toolu_fake_" + System.nanoTime()).put("name", name);
        block.set("input", input);
        return message("tool_use", block);
    }

    private Message finalAnswer(String status, String refuseReason, String answer, String... sources) {
        ObjectNode body = mapper.createObjectNode().put("status", status).put("refuseReason", refuseReason).put("answer", answer);
        ArrayNode list = body.putArray("sources");
        for (String source : sources) {
            list.add(source);
        }
        return message("end_turn", mapper.createObjectNode().put("type", "text").put("text", body.toString()));
    }

    private Message message(String stopReason, ObjectNode block) {
        ObjectNode message = mapper.createObjectNode().put("id", "msg_fake").put("type", "message").put("role", "assistant")
                .put("model", "fake").put("stop_reason", stopReason);
        message.putNull("stop_sequence");
        message.putArray("content").add(block);
        message.putObject("usage").put("input_tokens", 0).put("output_tokens", 0)
                .put("cache_creation_input_tokens", 0).put("cache_read_input_tokens", 0);
        try {
            return ObjectMappers.jsonMapper().readValue(message.toString(), Message.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode read(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean matches(String text, String regex) {
        return Pattern.compile(regex).matcher(text).find();
    }

    private static LocalDate date(Pattern pattern, String turn) {
        Matcher matcher = pattern.matcher(turn);
        if (!matcher.find()) {
            throw new ModelCallException(ModelCallException.Kind.REQUEST_ERROR, 0, "가짜 모델이 날짜를 찾지 못했습니다.", null);
        }
        return LocalDate.parse(matcher.group(1));
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelCallException(ModelCallException.Kind.CONNECTION, 0, "중단됨", e);
        }
    }
}
