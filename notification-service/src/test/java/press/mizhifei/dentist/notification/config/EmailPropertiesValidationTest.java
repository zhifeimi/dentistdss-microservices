package press.mizhifei.dentist.notification.config;

import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class EmailPropertiesValidationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void blankSenderFailsStartup() {
        runner.withPropertyValues("app.email.from-email=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    String trace = Throwables.getStackTrace(context.getStartupFailure());
                    assertThat(trace).contains("fromEmail").contains("from-email");
                });
    }

    @Test
    void missingSenderFailsStartup() {
        runner.run(context -> {
            assertThat(context).hasFailed();
            String trace = Throwables.getStackTrace(context.getStartupFailure());
            assertThat(trace).contains("fromEmail").contains("from-email");
        });
    }

    @Test
    void whitespaceSenderFailsStartup() {
        runner.withPropertyValues("app.email.from-email=   ")
                .run(context -> {
                    assertThat(context).hasFailed();
                    String trace = Throwables.getStackTrace(context.getStartupFailure());
                    assertThat(trace).contains("fromEmail").contains("from-email");
                });
    }

    @Test
    void unresolvedPlaceholderSenderFailsStartup() {
        runner.withPropertyValues("app.email.from-email=$" + "{DENTISTDSS_TEST_UNSET_SENDER}")
                .run(context -> {
                    assertThat(context).hasFailed();
                    String trace = Throwables.getStackTrace(context.getStartupFailure());
                    assertThat(trace).containsAnyOf("DENTISTDSS_TEST_UNSET_SENDER", "fromEmail", "from-email");
                });
    }

    @Test
    void invalidSenderFailsStartup() {
        runner.withPropertyValues("app.email.from-email=not-an-address")
                .run(context -> {
                    assertThat(context).hasFailed();
                    String trace = Throwables.getStackTrace(context.getStartupFailure());
                    assertThat(trace).contains("fromEmail").contains("from-email");
                });
    }

    @Test
    void validSenderBinds() {
        runner.withPropertyValues("app.email.from-email=sender@clinic.test")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(EmailProperties.class).fromEmail())
                            .isEqualTo("sender@clinic.test");
                });
    }

    @EnableConfigurationProperties(EmailProperties.class)
    static class PropertiesConfig {
    }
}
