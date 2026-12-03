package com.minierp.backend.domain.assistant;

import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.minierp.backend.domain.assistant.gateway.ClaudeGateway;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/**
 * 가짜 모델: 정해 둔 응답을 순서대로 돌려준다. 실제 API는 부르지 않는다.
 * 호출마다 받은 요청(params)과 남은 시간(timeout)을 기록해, 요청이 규칙대로 만들어졌는지 확인할 수 있다.
 */
public class FakeModel implements ClaudeGateway {
    @FunctionalInterface
    public interface Step {
        Message apply(MessageCreateParams params, Duration timeout) throws Exception;
    }

    private final Deque<Step> script = new ArrayDeque<>();
    public final List<MessageCreateParams> requests = Collections.synchronizedList(new ArrayList<>());
    public final List<Duration> timeouts = Collections.synchronizedList(new ArrayList<>());

    public synchronized FakeModel reset() {
        script.clear();
        requests.clear();
        timeouts.clear();
        return this;
    }

    public synchronized FakeModel then(Message message) {
        script.add((params, timeout) -> message);
        return this;
    }

    public synchronized FakeModel thenDo(Step step) {
        script.add(step);
        return this;
    }

    public synchronized FakeModel thenThrow(RuntimeException error) {
        script.add((params, timeout) -> {
            throw error;
        });
        return this;
    }

    private synchronized Step next() {
        Step step = script.poll();
        if (step == null) {
            throw new AssertionError("가짜 모델의 준비된 응답이 모자랍니다(요청 " + requests.size() + "번째).");
        }
        return step;
    }

    @Override
    public Message create(MessageCreateParams params, Duration timeout) {
        requests.add(params);
        timeouts.add(timeout);
        try {
            return next().apply(params, timeout);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
