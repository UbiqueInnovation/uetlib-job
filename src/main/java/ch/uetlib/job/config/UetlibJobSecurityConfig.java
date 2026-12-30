package ch.uetlib.job.config;

import static java.nio.charset.StandardCharsets.UTF_8;

import ch.uetlib.job.websocket.WebSocketSubProtocolBearerTokenResolver;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

import java.util.LinkedHashSet;
import java.util.List;

import javax.crypto.spec.SecretKeySpec;

@Profile("!no-security")
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@ConditionalOnWebApplication
public class UetlibJobSecurityConfig {

    private final String statusInterfaceSecret;
    private final String checkEndpoint;

    public UetlibJobSecurityConfig(
            @Value("${ch.uetlib.job.interface.secret:${ch.ubique.backend.job.interface.secret}}")
                    final String statusInterfaceSecret,
            @Value("${ch.uetlib.monitoring.check-endpoint:/check}") final String checkEndpoint) {
        this.statusInterfaceSecret = statusInterfaceSecret;
        this.checkEndpoint = checkEndpoint;
    }

    /** Requires {@code ch.uetlib.monitoring.check-suppression.endpoints.enabled=true}. */
    static String[] securedPaths(final String checkEndpoint) {
        final var paths = new LinkedHashSet<String>();
        paths.add("/v1/status/**");
        for (final var base : List.of("/check", checkEndpoint)) {
            paths.add(base + "/suppressions");
            paths.add(base + "/suppressions/**");
        }
        return paths.toArray(String[]::new);
    }

    public JwtDecoder uetlibJobStatusJwtDecoder() {
        return NimbusJwtDecoder.withSecretKey(
                        new SecretKeySpec(statusInterfaceSecret.getBytes(UTF_8), "HmacSHA256"))
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public SecurityFilterChain uetlibJobBearerFilterChain(final HttpSecurity http) {
        final var securedPaths = securedPaths(checkEndpoint);
        http.securityMatcher(securedPaths)
                .authorizeHttpRequests(authorize ->
                        authorize
                                .requestMatchers(HttpMethod.OPTIONS, securedPaths)
                                .permitAll()
                                .requestMatchers(securedPaths)
                                .authenticated())
                .oauth2ResourceServer(customizer ->
                        customizer
                                .bearerTokenResolver(new WebSocketSubProtocolBearerTokenResolver())
                                .jwt(jwt -> jwt.decoder(uetlibJobStatusJwtDecoder())));

        return http.build();
    }
}
