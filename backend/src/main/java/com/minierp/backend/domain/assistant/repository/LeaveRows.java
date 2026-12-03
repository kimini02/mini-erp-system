package com.minierp.backend.domain.assistant.repository;

import java.util.List;
import java.util.Map;

/** 상한까지 자른 행들, 자르기 전 전체 건수, 조회 범위인 질문자의 부서 이름. */
public record LeaveRows(List<Map<String, Object>> rows, long total, String department) {
}
