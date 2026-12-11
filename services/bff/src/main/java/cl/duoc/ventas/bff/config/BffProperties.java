package cl.duoc.ventas.bff.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/** Configuración propia del BFF ({@code bff.*} en {@code application.yaml}). */
@ConfigurationProperties("bff")
public record BffProperties(Jwt jwt, Crud crud, List<String> corsOrigins) {

    public BffProperties {
        corsOrigins = corsOrigins == null ? List.of()
                : corsOrigins.stream().map(String::trim).filter(o -> !o.isEmpty()).toList();
    }

    /**
     * @param tenantId  tenant de Entra ID; de él salen el issuer y el JWKS
     * @param audiencia client id de la API (claim {@code aud} del access token v2)
     * @param issuer    reemplaza al issuer derivado del tenant (solo pruebas locales)
     * @param jwksUri   reemplaza al JWKS derivado del tenant (solo pruebas locales)
     */
    public record Jwt(String tenantId, String audiencia, String issuer, String jwksUri) { }

    public record Crud(String url, Duration connectTimeout, Duration readTimeout, int intentosGet) { }
}
