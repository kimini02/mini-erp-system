package com.minierp.backend.domain.assistant.tool;

/**
 * 도구가 대신 보여 주는 기존 화면 API. 이 API가 없으면 도구를 만들 수 없다(테스트가 매핑 존재를 확인한다).
 *
 * @param serviceGate <b>선언</b>: 화면 API에 @RequirePermission은 없지만 서비스 안에서 메뉴 권한을 확인하는 경우의 그 권한(없으면 null).
 *                    예: GET /api/v1/home 의 '팀 주간' 위젯은 HomeService가 MY_ATTENDANCE 조회 권한을 본다.
 *                    도구가 스스로 적은 값이라 증거가 아니다. 같은지는 행동 비교 테스트(AssistantToolSecurityTest의 homeWeek…)가 확인한다.
 */
public record ScreenApi(String method, String path, ToolPermission serviceGate) {
    public ScreenApi(String method, String path) {
        this(method, path, null);
    }
}
