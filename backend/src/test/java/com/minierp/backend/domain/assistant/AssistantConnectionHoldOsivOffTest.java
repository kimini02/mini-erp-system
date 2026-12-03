package com.minierp.backend.domain.assistant;

import org.springframework.test.context.TestPropertySource;

/** 같은 측정을 spring.jpa.open-in-view=false로 한 번 더: open-in-view가 결과에 영향이 있는지 비교한다(전역 설정은 바꾸지 않는다). */
@TestPropertySource(properties = { "spring.jpa.open-in-view=false" })
class AssistantConnectionHoldOsivOffTest extends AssistantConnectionHoldTest {
}
