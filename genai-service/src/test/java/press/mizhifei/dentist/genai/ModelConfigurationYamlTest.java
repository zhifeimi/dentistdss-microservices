package press.mizhifei.dentist.genai;

import java.io.IOException;
import java.util.List;

import com.openai.models.ReasoningEffort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

class ModelConfigurationYamlTest {

    private static final List<String> CONFIGURATIONS = List.of(
            "application.yml",
            "application-docker.yml",
            "application-prod.yml");

    @Test
    void openAiChatModelParametersAreConfiguredForEveryRuntimeProfile() throws IOException {
        var loader = new YamlPropertySourceLoader();

        for (String configuration : CONFIGURATIONS) {
            List<PropertySource<?>> sources =
                    loader.load(configuration, new ClassPathResource(configuration));

            assertThat(sources)
                    .as(configuration)
                    .isNotEmpty();

            PropertySource<?> base = sources.getFirst();
            assertThat(base.getProperty("spring.ai.openai.chat.model"))
                    .as("%s model", configuration)
                    .isEqualTo("${OPENAI_MODEL}");
            assertThat(base.getProperty("spring.ai.openai.chat.reasoning-effort"))
                    .as("%s reasoning-effort", configuration)
                    .isEqualTo("${OPENAI_REASONING_EFFORT:max}");
            assertThat(base.getProperty("spring.ai.openai.chat.temperature"))
                    .as("%s temperature", configuration)
                    .isEqualTo("${OPENAI_TEMPERATURE:1.0}");
            assertThat(base.getProperty("spring.ai.openai.chat.max-tokens"))
                    .as("%s max-tokens", configuration)
                    .isEqualTo("${OPENAI_MAX_TOKENS:32768}");
        }
    }

    @Test
    void sdkPassesMaxReasoningThrough() {
        assertThat(ReasoningEffort.of("max").asString()).isEqualTo("max");
    }
}
