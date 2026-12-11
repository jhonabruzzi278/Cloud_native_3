package cl.duoc.ventas.bff.seguridad;

import cl.duoc.ventas.bff.config.BffProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Collection;
import java.util.regex.Pattern;

/**
 * Verificación del access token de Entra ID (defensa en profundidad: API Gateway ya lo validó). Se comprueban la
 * firma con el JWKS del tenant, {@code iss}, {@code aud} (= client id de la API, así un ID token de la SPA no sirve),
 * {@code exp} y {@code nbf} con 60 s de tolerancia.
 *
 * <p>Sin tenant o sin audiencia el arranque se corta con un mensaje que dice qué variable falta.
 */
@Configuration
public class JwtConfig {

    private static final Logger LOG = LoggerFactory.getLogger(JwtConfig.class);
    private static final Pattern GUID = Pattern.compile("[0-9a-fA-F]{8}-([0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}");
    private static final String ENTRA = "https://login.microsoftonline.com/";

    /** Emisor, JWKS y audiencia efectivos. */
    public record Verificacion(String issuer, String jwksUri, String audiencia) { }

    @Bean
    Verificacion verificacionJwt(BffProperties props) {
        Verificacion v = resolver(props.jwt());
        LOG.info("access token: issuer={} jwks={} audiencia={}", v.issuer(), v.jwksUri(), v.audiencia());
        return v;
    }

    @Bean
    JwtDecoder jwtDecoder(Verificacion v) {
        // Con tiempos máximos: un JWKS que no responde no puede colgar las peticiones.
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(http);
        fabrica.setReadTimeout(Duration.ofSeconds(5));
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(v.jwksUri())
                .restOperations(new RestTemplate(fabrica))
                .build();
        OAuth2TokenValidator<Jwt> audiencia = new JwtClaimValidator<Collection<String>>(JwtClaimNames.AUD,
                aud -> aud != null && aud.contains(v.audiencia()));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(v.issuer()), audiencia));
        return decoder;
    }

    static Verificacion resolver(BffProperties.Jwt jwt) {
        String tenant = vacio(jwt.tenantId()) ? null : jwt.tenantId().trim();
        String issuer = vacio(jwt.issuer()) ? null : jwt.issuer().trim();
        String jwks = vacio(jwt.jwksUri()) ? null : jwt.jwksUri().trim();
        if (vacio(jwt.audiencia())) {
            throw new IllegalStateException("Falta ENTRA_API_CLIENT_ID: el client id (GUID) del registro de la API "
                    + "en Entra ID. Es el valor del claim aud de los access tokens v2.");
        }
        if (tenant == null && (issuer == null || jwks == null)) {
            throw new IllegalStateException("Falta ENTRA_TENANT_ID: el id (GUID) del tenant de Entra ID. De él salen "
                    + "el issuer https://login.microsoftonline.com/<tenant>/v2.0 y el JWKS.");
        }
        if (tenant != null && !GUID.matcher(tenant).matches()) {
            throw new IllegalStateException("ENTRA_TENANT_ID debe ser el GUID del tenant (el issuer v2 usa el GUID, "
                    + "no el dominio): " + tenant);
        }
        return new Verificacion(
                issuer != null ? issuer : ENTRA + tenant + "/v2.0",
                jwks != null ? jwks : ENTRA + tenant + "/discovery/v2.0/keys",
                jwt.audiencia().trim());
    }

    private static boolean vacio(String valor) {
        return valor == null || valor.isBlank();
    }
}
