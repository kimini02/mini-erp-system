package com.minierp.backend.domain.assistant.tool;

/** 도구가 돌려주는 정보의 공개 수준. */
public enum Visibility {
    /** 질문한 사람 본인의 정보만(서버가 로그인 정보로 정한다) */
    SELF,
    /** 로그인한 전 직원에게 공개된 정보(공휴일) */
    PUBLIC_ALL,
    /** 질문한 사람의 부서 범위를 따르는 정보(같은 부서 동료의 승인된 휴가자 이름·종류). 홈 '팀 주간'과 같은 범위다. */
    SCOPED
}
