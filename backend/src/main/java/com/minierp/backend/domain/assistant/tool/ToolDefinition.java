package com.minierp.backend.domain.assistant.tool;

import java.util.List;
import java.util.Map;

/**
 * 도구 한 개의 선언. 모델에 보내는 이름·설명·입력 형식과, 서버가 지키는 권한·공개 수준·대응 화면 API를 한곳에 둔다.
 *
 * @param properties 입력 칸(이름 → JSON 스키마). 사용자 ID·사번 칸은 두지 않는다 — 질문한 사람은 서버가 로그인 정보로 정한다.
 * @param permission 실행 전에 PermissionAccess로 검사하는 메뉴 권한. 화면 API에 권한이 없으면 null.
 * @param screenApis 이 도구가 대신 보여 주는 화면 API(하나 이상)
 */
public record ToolDefinition(
        String name,
        String description,
        Map<String, Map<String, Object>> properties,
        List<String> required,
        ToolPermission permission,
        Visibility visibility,
        List<ScreenApi> screenApis) {
}
