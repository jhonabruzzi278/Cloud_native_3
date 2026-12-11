package cl.duoc.ventas.bff.seguridad;

import cl.duoc.ventas.bff.config.BffProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;

/**
 * Reglas de acceso. Los scopes salen del claim {@code scp} del access token (autoridad {@code SCOPE_...}):
 * <ul>
 *   <li>{@code POST /bff/checkout} exige {@code ventas.crear};</li>
 *   <li>los {@code GET /bff/**} exigen {@code ventas.leer};</li>
 *   <li>todo lo demás se niega.</li>
 * </ul>
 * Sin sesión ni cookies (solo {@code Authorization: Bearer}), por eso CSRF no aplica.
 */
@Configuration
public class SeguridadConfig {

    public static final String CREAR = "SCOPE_ventas.crear";
    public static final String LEER = "SCOPE_ventas.leer";

    @Bean
    SecurityFilterChain seguridad(HttpSecurity http, BffProperties props, JsonMapper json,
                                  JwtConfig.Verificacion verificacion) throws Exception {
        RespuestasSeguridad respuestas = new RespuestasSeguridad(json);
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(a -> a
                        // Solo existen en el puerto de administración (MANAGEMENT_PORT), que no se publica.
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**",
                                "/actuator/prometheus", "/actuator/info").permitAll()
                        .requestMatchers(HttpMethod.POST, "/bff/checkout").hasAuthority(CREAR)
                        .requestMatchers(HttpMethod.GET, "/bff/**").hasAuthority(LEER)
                        .anyRequest().denyAll())
                .oauth2ResourceServer(o -> o
                        .jwt(Customizer.withDefaults())
                        // Metadatos RFC 9728 (/.well-known/oauth-protected-resource, los publica Spring Security 7):
                        // por defecto anuncian tokens ligados a certificado, que aquí no se usan.
                        .protectedResourceMetadata(m -> m.protectedResourceMetadataCustomizer(b -> b
                                .resourceName("API de ventas (BFF)")
                                .authorizationServer(verificacion.issuer())
                                .scope("ventas.crear").scope("ventas.leer")
                                .tlsClientCertificateBoundAccessTokens(false)))
                        .authenticationEntryPoint(respuestas)
                        .accessDeniedHandler(respuestas))
                .exceptionHandling(e -> e.authenticationEntryPoint(respuestas).accessDeniedHandler(respuestas))
                .addFilterAfter(new ClaimsLogFilter(), BearerTokenAuthenticationFilter.class);
        if (!props.corsOrigins().isEmpty()) {
            http.cors(c -> c.configurationSource(cors(props.corsOrigins())));
        } else {
            http.cors(c -> c.disable());
        }
        return http.build();
    }

    private static UrlBasedCorsConfigurationSource cors(List<String> origenes) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(origenes);
        config.setAllowedMethods(List.of("GET", "POST"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key", "X-Correlation-Id"));
        config.setExposedHeaders(List.of("Location", "X-Correlation-Id", "Retry-After"));
        config.setMaxAge(Duration.ofMinutes(10));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/bff/**", config);
        return source;
    }
}
