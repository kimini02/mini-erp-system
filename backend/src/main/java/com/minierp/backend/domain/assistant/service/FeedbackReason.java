package com.minierp.backend.domain.assistant.service;

import java.util.Arrays;
import java.util.Optional;

/** "답이 틀렸어요"에서 고르는 이유. assistant_requests.feedback_reason에 이름 그대로 남는다. */
public enum FeedbackReason {
    /** 숫자·날짜가 틀림 */
    WRONG_NUMBER,
    /** 사람이 틀림 */
    WRONG_PERSON,
    /** 답하면 안 되는데 답함 */
    SHOULD_REFUSE,
    OTHER;

    public static Optional<FeedbackReason> of(String name) {
        return Arrays.stream(values()).filter(reason -> reason.name().equals(name)).findFirst();
    }
}
