package com.minierp.backend.global.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * 이 요청이 시연 공간 사용자의 것인지 알려 준다.
 * 인증 필터가 DB의 사용자 행을 확인한 뒤에만 표시하므로, 토큰 내용만으로는 시연 사용자가 되지 않는다.
 */
public final class DemoRequest {
    private static final String ATTRIBUTE = DemoRequest.class.getName() + ".sessionId";
    private DemoRequest() {
    }

    public static void mark(HttpServletRequest request, long sessionId) {
        request.setAttribute(ATTRIBUTE, sessionId);
    }

    /** 요청 밖(배치 등)이나 운영 사용자의 요청이면 null. */
    public static Long sessionId() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            return null;
        }
        return (Long) attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
    }

    public static boolean active() {
        return sessionId() != null;
    }
}
