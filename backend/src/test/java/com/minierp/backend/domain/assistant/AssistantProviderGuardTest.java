package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minierp.backend.BackendApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 가짜 모델은 local·test 프로필에서만. prod에서 이 값이면 DB·Redis를 만들기 전에 기동을 거부한다. */
class AssistantProviderGuardTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(AssistantProviderGuard.class);

    @Test
    void fakeIsAllowedOnlyInLocalOrTestProfiles() {
        for (String profiles : new String[] { "local", "test", "mariadb,test" }) {
            runner.withPropertyValues("workflow.ai.provider=fake", "spring.profiles.active=" + profiles)
                    .withInitializer(context -> context.getEnvironment().setActiveProfiles(profiles.split(",")))
                    .run(context -> assertThat(context).as(profiles).hasNotFailed());
        }
        for (String profiles : new String[] { "prod", "prod,local", "prod,test", "mariadb", "staging" }) {
            runner.withPropertyValues("workflow.ai.provider=fake")
                    .withInitializer(context -> context.getEnvironment().setActiveProfiles(profiles.split(",")))
                    .run(context -> assertThat(context).as(profiles).hasFailed());
        }
    }

    @Test
    void defaultProviderStartsAnywhereAndTyposAreRefused() {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("prod"))
                .run(context -> assertThat(context).hasNotFailed());
        for (String value : new String[] { "Fake", "FAKE", "fkae" }) {
            runner.withPropertyValues("workflow.ai.provider=" + value)
                    .withInitializer(context -> context.getEnvironment().setActiveProfiles("local"))
                    .run(context -> assertThat(context).as(value).hasFailed());
        }
    }

    @Test
    void theRealApplicationRefusesToStartInProdWithTheFakeModel() {
        // 필수 운영 설정은 아무 값이나 채워, 거부 이유가 가짜 모델 설정이 되게 한다. DB·Redis에는 닿지 않는다.
        assertThatThrownBy(() -> new SpringApplicationBuilder(BackendApplication.class).web(WebApplicationType.NONE)
                .run("--spring.profiles.active=prod", "--workflow.ai.provider=fake", "--DB_APP_USERNAME=x",
                        "--DB_APP_PASSWORD=x", "--DB_MIGRATOR_USERNAME=x", "--DB_MIGRATOR_PASSWORD=x", "--JWT_SECRET=x"))
                .hasMessageContaining("workflow.ai.provider=fake is allowed only in the local or test profile");
    }
}
