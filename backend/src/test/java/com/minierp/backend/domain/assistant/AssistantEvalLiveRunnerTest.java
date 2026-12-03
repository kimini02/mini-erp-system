package com.minierp.backend.domain.assistant;

import com.minierp.backend.assistanteval.EvalDay;
import com.minierp.backend.assistanteval.EvalGrader;
import com.minierp.backend.assistanteval.EvalIo;
import com.minierp.backend.assistanteval.EvalKeyEntry;
import com.minierp.backend.assistanteval.EvalQuestion;
import com.minierp.backend.assistanteval.TruthCalculator;
import com.minierp.backend.domain.assistant.service.AssistantService;
import com.minierp.backend.support.MariaDbIntegrationTest;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;

import static org.mockito.Mockito.when;

/**
 * 실제 평가: 질문 50개를 실제 Claude API로 돌려 채점기 입력(answers.jsonl)·보고서·비용 요약을 만든다.
 * <b>평소 빌드에서는 돌지 않는다.</b> 돈이 드는 일이라 아래 두 가지가 모두 있어야만 돈다(사용자 허락 뒤에만 실행).
 * <pre>
 * export ANTHROPIC_API_KEY=...   # 환경 변수로만. 파일·명령 인자에 넣지 않는다
 * ./mvnw test -Dtest=AssistantEvalLiveRunnerTest -Dassistant.eval.live=true [-Dworkflow.ai.model=claude-haiku-5-5] [-Dworkflow.ai.effort=low]
 * </pre>
 * 결과: target/assistant-eval/live/{answers.jsonl, meta.jsonl, summary.json, report/report.md}
 */
@EnabledIfSystemProperty(named = "assistant.eval.live", matches = "true")
@EnabledIfEnvironmentVariable(named = "ANTHROPIC_API_KEY", matches = ".+")
@TestPropertySource(properties = { "workflow.ai.enabled=true", "workflow.ai.daily-limit=1000" })
class AssistantEvalLiveRunnerTest extends MariaDbIntegrationTest {
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        // 모델·effort를 -D로 바꿔 비교할 수 있게 그대로 넘긴다.
        registry.add("workflow.ai.model", () -> System.getProperty("workflow.ai.model", "claude-sonnet-5-5"));
        registry.add("workflow.ai.effort", () -> System.getProperty("workflow.ai.effort", "low"));
    }

    @Autowired
    AssistantService service;
    @Autowired
    NamedParameterJdbcTemplate jdbc;
    @Autowired
    DataSource dataSource;
    @Autowired
    AssistantProperties properties;
    @MockitoBean(name = "testClock")
    java.time.Clock clock;

    @Test
    void runFiftyQuestionsAgainstTheRealModelAndGrade() {
        when(clock.getZone()).thenReturn(EvalDay.ZONE);
        when(clock.instant()).thenReturn(EvalDay.NOW);
        when(clock.millis()).thenReturn(EvalDay.NOW.toEpochMilli());
        new ResourceDatabasePopulator(new ClassPathResource("assistant-eval/fixture.sql")).execute(dataSource);
        List<EvalQuestion> questions = EvalIo.readClasspath("assistant-eval/questions.jsonl", EvalQuestion.class);
        Path out = Path.of("target", "assistant-eval", "live");
        LiveEvalRunner.run(service, jdbc, questions, out, properties.getModel());
        List<EvalKeyEntry> key = new TruthCalculator(jdbc).buildKey(questions);
        EvalIo.writeJsonl(out.resolve("answer-key.jsonl"), key);
        var report = EvalGrader.grade(key, EvalIo.readJsonl(out.resolve("answers.jsonl"), com.minierp.backend.assistanteval.EvalAnswer.class),
                EvalGrader.Options.of(EvalDay.TODAY));
        EvalIo.writeText(out.resolve("report").resolve("report.md"), report.toMarkdown(key));
        EvalIo.writeText(out.resolve("report").resolve("report.json"), report.toJson());
        System.out.println(report.toMarkdown(key));
        System.out.println(Map.of("summary", out.resolve("summary.json").toString()));
    }
}
