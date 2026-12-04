package com.minierp.backend.domain.assistant;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * workflow.ai.provider 확인. 가짜 모델(fake)은 local·test 프로필에서만 허용하고, prod가 섞여 있으면 기동을 거부한다.
 * 운영에서 정해 둔 답이 실제 AI의 답처럼 나가지 않게 하려는 것이라, 기능 스위치(workflow.ai.enabled)가 꺼져 있어도 검사한다.
 */
@Configuration(proxyBeanMethods = false)
public class AssistantProviderGuard {
    @Bean
    static BeanFactoryPostProcessor assistantProviderCheck(Environment environment) {
        return factory -> {
            String provider = environment.getProperty("workflow.ai.provider", "anthropic");
            if (provider.equals("anthropic")) {
                return;
            }
            if (!provider.equals("fake")) {
                throw new IllegalStateException("Invalid setting: workflow.ai.provider must be anthropic or fake");
            }
            if (environment.acceptsProfiles(Profiles.of("prod")) || !environment.acceptsProfiles(Profiles.of("local", "test"))) {
                throw new IllegalStateException("workflow.ai.provider=fake is allowed only in the local or test profile");
            }
        };
    }
}
