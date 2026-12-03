package com.minierp.backend.domain.assistant;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * AI 비서 엔드포인트(/api/v1/assistant/**)만 open-in-view에서 뺀다. 전역 설정(spring.jpa.open-in-view)은 바꾸지 않는다.
 *
 * <p>문제: open-in-view가 켜져 있으면(Spring 기본값) EntityManager가 요청이 끝날 때까지 열려 있고, Spring이 Hibernate 연결을
 * "첫 사용 때 잡아서 EntityManager가 닫힐 때까지 유지"(DELAYED_ACQUISITION_AND_HOLD)로 설정하므로, 인터셉터의 사용자 조회(JPA) 한 번이
 * 잡은 DB 연결을 AI 응답을 기다리는 내내 쥐게 된다. 동시 질문 4개면 풀(10개)의 4개가 놀면서 묶인다(AssistantConnectionHoldTest로 측정).
 *
 * <p>해결: Boot가 자동으로 등록하는 인터셉터를 대신 직접 등록하되 이 경로만 제외한다. 다른 경로는 그대로 켜져 있다.
 * 사용자가 spring.jpa.open-in-view=false로 껐다면 이 설정은 아무것도 하지 않는다(다시 켜지 않는다). 기능이 꺼져 있으면 이 클래스도 없다.
 */
@AssistantEnabled
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "spring.jpa", name = "open-in-view", havingValue = "true", matchIfMissing = true)
public class AssistantOpenInViewConfig implements WebMvcConfigurer {
    private final OpenEntityManagerInViewInterceptor interceptor;

    public AssistantOpenInViewConfig(EntityManagerFactory entityManagerFactory) {
        // Boot의 자동 설정은 이 타입의 빈이 이미 있으면 물러나므로, 같은 인터셉터를 여기서 직접 만든다.
        this.interceptor = new OpenEntityManagerInViewInterceptor();
        this.interceptor.setEntityManagerFactory(entityManagerFactory);
    }

    @Bean
    OpenEntityManagerInViewInterceptor openEntityManagerInViewInterceptorWithoutAssistant() {
        return interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addWebRequestInterceptor(interceptor).excludePathPatterns("/api/v1/assistant/**");
    }
}
