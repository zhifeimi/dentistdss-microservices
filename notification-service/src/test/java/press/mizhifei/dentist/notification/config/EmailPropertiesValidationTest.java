package press.mizhifei.dentist.notification.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class EmailPropertiesValidationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "not-an-address", "alerts@mx_local.test", "büro@example.test",
            "alerts@-clinic.example", "alerts@clinic-.example",
            "Sender <sender@clinic.test>", "sender@clinic.test,other@clinic.test"})
    void invalidSmtpUsernameFailsStartup(String username) {
        runner.withPropertyValues("spring.mail.username=" + username)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("spring.mail.username (MAIL_USERNAME)");
                });
    }

    @Test
    void missingSmtpUsernameFailsStartup() {
        runner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("spring.mail.username (MAIL_USERNAME)");
        });
    }

    @Test
    void unresolvedSmtpUsernameFailsStartup() {
        runner.withPropertyValues("spring.mail.username=$" + "{DENTISTDSS_TEST_UNSET_SENDER}")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void validSenderComesFromSmtpUsernameEvenWithLegacyOverride() {
        runner.withPropertyValues("spring.mail.username=sender@clinic.test",
                        "app.email.from-email=wrong@clinic.test")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(EmailProperties.class).username())
                            .isEqualTo("sender@clinic.test");
                });
    }

    @EnableConfigurationProperties(EmailProperties.class)
    static class PropertiesConfig {
    }
}
