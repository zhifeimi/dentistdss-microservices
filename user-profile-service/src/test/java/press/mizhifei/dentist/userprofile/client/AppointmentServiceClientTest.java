package press.mizhifei.dentist.userprofile.client;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.cloud.openfeign.FeignAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class AppointmentServiceClientTest {

    private static final String BEARER = "Bearer caller-token";
    private HttpServer server;

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void clinicHasPatientRelaysTheCallersBearerAndDecodesTheFlag() throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.AUTHORIZATION, BEARER);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        var path = new AtomicReference<String>();
        var authorization = new AtomicReference<String>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                path.set(exchange.getRequestURI().getPath());
                authorization.set(exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION));
                byte[] body = "{\"success\":true,\"message\":null,\"dataObject\":false}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FeignAutoConfiguration.class,
                        HttpMessageConvertersAutoConfiguration.class, JacksonAutoConfiguration.class))
                .withUserConfiguration(ClientConfig.class)
                .withPropertyValues("spring.cloud.openfeign.client.config.appointment-service.url=http://127.0.0.1:"
                        + server.getAddress().getPort())
                .run(context -> {
                    var response = context.getBean(AppointmentServiceClient.class).clinicHasPatient(7L, 9L);

                    assertThat(path.get()).isEqualTo("/appointment/clinic/7/patients/9/exists");
                    assertThat(authorization.get()).isEqualTo(BEARER);
                    assertThat(response.isSuccess()).isTrue();
                    assertThat(response.getDataObject()).isFalse();
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableFeignClients(clients = AppointmentServiceClient.class)
    static class ClientConfig {
    }
}
