package com.minierp.backend.domain.assistant.gateway;

/**
 * Claude 호출 실패. 게이트웨이가 SDK 예외를 이 형태로 바꿔 던지므로, 서비스는 SDK 예외 종류를 몰라도
 * '다시 시도해도 되는가'와 기록에 남길 오류 코드를 정할 수 있다.
 */
public class ModelCallException extends RuntimeException {
    public enum Kind {
        /** 429 */
        RATE_LIMITED(true),
        /** 529 */
        OVERLOADED(true),
        /** 그 밖의 5xx */
        SERVER_ERROR(true),
        /** 이 호출의 제한 시간 초과 */
        TIMEOUT(true),
        /** 연결 오류 */
        CONNECTION(true),
        /** 키 없음·잘못된 요청·권한 오류 등 다시 해도 같은 결과인 실패 */
        REQUEST_ERROR(false);
        private final boolean retryable;

        Kind(boolean retryable) {
            this.retryable = retryable;
        }
    }

    private final Kind kind;
    private final int status;

    public ModelCallException(Kind kind, int status, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.status = status;
    }

    public Kind kind() {
        return kind;
    }

    public int status() {
        return status;
    }

    public boolean retryable() {
        return kind.retryable;
    }

    /** assistant_requests.error_code에 남기는 값 */
    public String errorCode() {
        return "UPSTREAM_" + kind.name();
    }
}
