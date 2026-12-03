package com.minierp.backend.domain.assistant.tool;

import com.minierp.backend.global.permission.Action;

/** 메뉴 권한(메뉴 코드 + 동작). 화면 API의 @RequirePermission과 같은 값이어야 한다. */
public record ToolPermission(String menu, Action action) {
}
