package press.mizhifei.dentist.appointment.client;

import com.sun.net.httpserver.HttpServer;
import feign.codec.DecodeException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClinicServiceClientTest {

    private static final String BEARER = "Bearer test-token";
    private HttpServer server;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.AUTHORIZATION, BEARER);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void getClosuresSendsAuthenticatedDateRangeAndDecodesBothClosureTypes() {
        var received = startStub("""
                {"success":true,"message":"Success","dataObject":[
                  {"date":"2026-12-07","closed":true,"reason":"Holiday"},
                  {"date":"2026-12-14","closed":false,"openTime":"09:30","closeTime":"13:00","reason":"Short day"}
                ]}
                """);
        clientContext().run(context -> {
            var response = context.getBean(ClinicServiceClient.class)
                    .getClosures(3L, "2026-12-07", "2026-12-14");

            assertThat(received.get()).satisfies(request -> {
                assertThat(request.method()).isEqualTo("GET");
                assertThat(request.path()).isEqualTo("/clinic/3/holidays/closures");
                assertThat(request.query().split("&")).containsExactlyInAnyOrder("from=2026-12-07", "to=2026-12-14");
                assertThat(request.authorization()).isEqualTo(BEARER);
            });
            assertThat(response.isSuccess()).isTrue();
            assertThat(response.getDataObject()).containsExactly(
                    new ClinicClosureResponse(LocalDate.of(2026, 12, 7), true, null, null, "Holiday"),
                    new ClinicClosureResponse(LocalDate.of(2026, 12, 14), false,
                            LocalTime.of(9, 30), LocalTime.of(13, 0), "Short day"));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\"closed\":null,", "\"closed\":0,", "\"closed\":\"false\","})
    void rejectsResponseWithoutABooleanClosureFlag(String closedField) {
        startStub(responseWithClosure(closedField));
        clientContext().run(context -> assertThrows(DecodeException.class,
                () -> context.getBean(ClinicServiceClient.class).getClosures(3L, "2026-12-14", "2026-12-14")));
    }

    private ApplicationContextRunner clientContext() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FeignAutoConfiguration.class,
                        HttpMessageConvertersAutoConfiguration.class, JacksonAutoConfiguration.class))
                .withUserConfiguration(ClientConfig.class)
                .withPropertyValues("spring.cloud.openfeign.client.config.clinic-service.url=http://127.0.0.1:"
                        + server.getAddress().getPort());
    }

    private AtomicReference<Request> startStub(String body) {
        var received = new AtomicReference<Request>();
        server.createContext("/", exchange -> {
            try (exchange) {
                received.set(new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestURI().getRawQuery(), exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION)));
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        return received;
    }

    private static String responseWithClosure(String closedField) {
        return """
                {"success":true,"message":"Success","dataObject":[{
                  %s"date":"2026-12-14","openTime":"09:30","closeTime":"13:00","reason":"Short day"
                }]}
                """.formatted(closedField);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableFeignClients(clients = ClinicServiceClient.class)
    static class ClientConfig {
    }

    private record Request(String method, String path, String query, String authorization) {
    }
}
