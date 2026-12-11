package ch.uetlib.job.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static java.nio.charset.StandardCharsets.UTF_8;

import ch.uetlib.monitoring.check.suppression.CheckSuppressionService;
import ch.uetlib.monitoring.controller.CheckSuppressionController;

import com.nimbusds.jose.jwk.source.ImmutableSecret;

import jakarta.servlet.Filter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurationSupport;

import java.time.Instant;
import java.util.UUID;

import javax.crypto.spec.SecretKeySpec;

class UetlibJobSecurityConfigTest {

    private static final String SECRET = "status-interface-secret-für-tests-0123456789";

    @Test
    void statusDecoderAcceptsTokensSignedWithTheUtf8SecretBytes() {
        final var jwt =
                new UetlibJobSecurityConfig(SECRET, "/check")
                        .uetlibJobStatusJwtDecoder()
                        .decode(token());

        assertEquals("status", jwt.getSubject());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/check", "/monitoring/check"})
    void checkSuppressionsNeedAStatusInterfaceToken(final String checkEndpoint) {
        final var service = mock(CheckSuppressionService.class);
        when(service.revoke(any())).thenReturn(true);
        new WebApplicationContextRunner()
                .withUserConfiguration(
                        WebMvcConfigurationSupport.class,
                        UetlibJobSecurityConfig.class,
                        CheckSuppressionController.class)
                .withBean(CheckSuppressionService.class, () -> service)
                .withPropertyValues(
                        // The build runs all tests with the no-security profile
                        "spring.profiles.active=test",
                        "ch.uetlib.job.interface.secret=" + SECRET,
                        "ch.uetlib.monitoring.check-endpoint=" + checkEndpoint,
                        CheckSuppressionController.ENABLED_PROPERTY + "=true")
                .run(context -> {
                    final var mvc =
                            MockMvcBuilders.webAppContextSetup(context)
                                    .addFilters(
                                            context.getBean(
                                                    "springSecurityFilterChain", Filter.class))
                                    .build();
                    final var collection = checkEndpoint + "/suppressions";
                    final var single = collection + "/" + UUID.randomUUID();
                    final var body =
                            """
                            {"checkName": "MyCheck", "until": "PASSED", "expiresAt": "2030-01-01T00:00:00Z"}
                            """;

                    mvc.perform(get(collection)).andExpect(status().isUnauthorized());
                    mvc.perform(
                                    post(collection)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(body))
                            .andExpect(status().is4xxClientError());
                    mvc.perform(delete(single)).andExpect(status().is4xxClientError());
                    verifyNoInteractions(service);

                    final var bearer = "Bearer " + token();
                    mvc.perform(get(collection).header(HttpHeaders.AUTHORIZATION, bearer))
                            .andExpect(status().isOk());
                    mvc.perform(
                                    post(collection)
                                            .header(HttpHeaders.AUTHORIZATION, bearer)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(body))
                            .andExpect(status().isCreated());
                    mvc.perform(delete(single).header(HttpHeaders.AUTHORIZATION, bearer))
                            .andExpect(status().isNoContent());

                    // The browser sends preflight requests without a token
                    mvc.perform(
                                    options(collection)
                                            .header(
                                                    HttpHeaders.ORIGIN,
                                                    "https://status.systems.ubique.ch")
                                            .header(
                                                    HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD,
                                                    "POST"))
                            .andExpect(status().isOk());
                });
    }

    private static String token() {
        final var key = new SecretKeySpec(SECRET.getBytes(UTF_8), "HmacSHA256");
        return new NimbusJwtEncoder(new ImmutableSecret<>(key))
                .encode(
                        JwtEncoderParameters.from(
                                JwsHeader.with(MacAlgorithm.HS256).build(),
                                JwtClaimsSet.builder()
                                        .subject("status")
                                        .expiresAt(Instant.now().plusSeconds(60))
                                        .build()))
                .getTokenValue();
    }
}
