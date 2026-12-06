package press.mizhifei.dentist.notification.config;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * {@code app.email.*}: configured outbound mail sender address, validated at
 * startup so missing or malformed SMTP sender configuration fails fast.
 *
 * @param fromEmail outbound sender address bound from {@code MAIL_USERNAME}
 */
@Validated
@ConfigurationProperties("app.email")
public record EmailProperties(
        @NotBlank(message = "app.email.from-email (MAIL_USERNAME) must be configured")
        @Email(message = "app.email.from-email (MAIL_USERNAME) must be a valid email address")
        String fromEmail) {
}
