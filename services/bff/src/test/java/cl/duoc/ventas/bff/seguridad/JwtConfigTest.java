package cl.duoc.ventas.bff.seguridad;

import cl.duoc.ventas.bff.config.BffProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** El issuer y el JWKS salen del tenant; sin tenant o sin audiencia el arranque falla con un mensaje claro. */
class JwtConfigTest {

    private static final String TENANT = "11111111-2222-4333-8444-555555555555";
    private static final String API = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee";

    @Test
    void derivaIssuerYJwksDelTenantDeEntra() {
        var v = JwtConfig.resolver(new BffProperties.Jwt(TENANT, API, "", " "));
        assertThat(v.issuer()).isEqualTo("https://login.microsoftonline.com/" + TENANT + "/v2.0");
        assertThat(v.jwksUri()).isEqualTo("https://login.microsoftonline.com/" + TENANT + "/discovery/v2.0/keys");
        assertThat(v.audiencia()).isEqualTo(API);
    }

    @Test
    void sinAudienciaOSinTenantNoArranca() {
        assertThatThrownBy(() -> JwtConfig.resolver(new BffProperties.Jwt(TENANT, "", null, null)))
                .hasMessageContaining("ENTRA_API_CLIENT_ID");
        assertThatThrownBy(() -> JwtConfig.resolver(new BffProperties.Jwt("", API, null, null)))
                .hasMessageContaining("ENTRA_TENANT_ID");
        assertThatThrownBy(() -> JwtConfig.resolver(new BffProperties.Jwt("contoso.onmicrosoft.com", API, null, null)))
                .hasMessageContaining("GUID");
    }

    @Test
    void elProveedorLocalDePruebasReemplazaIssuerYJwks() {
        var v = JwtConfig.resolver(new BffProperties.Jwt("", API, "http://idp-dev/dev/v2.0", "http://idp-dev/jwks.json"));
        assertThat(v.issuer()).isEqualTo("http://idp-dev/dev/v2.0");
        assertThat(v.jwksUri()).isEqualTo("http://idp-dev/jwks.json");
    }
}
