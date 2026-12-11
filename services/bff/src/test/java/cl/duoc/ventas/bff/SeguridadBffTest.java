package cl.duoc.ventas.bff;

import cl.duoc.ventas.bff.soporte.BffTestBase;
import cl.duoc.ventas.bff.soporte.CrudFalso;
import cl.duoc.ventas.bff.soporte.TokensDePrueba;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.stream.Stream;

import static cl.duoc.ventas.bff.soporte.TokensDePrueba.token;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * BFF-03: matriz de tokens. Firma, emisor, audiencia y vigencia se verifican en el BFF aunque API Gateway ya lo
 * haya hecho; los scopes se exigen por operación. Ningún token rechazado llega al CRUD.
 */
class SeguridadBffTest extends BffTestBase {

    static Stream<Arguments> tokensRechazados() {
        return Stream.of(
                Arguments.of("sin token", null),
                Arguments.of("token vencido", token().vencido().bearer()),
                Arguments.of("firma con otra clave", token().firmaAjena().bearer()),
                Arguments.of("aud de otra API", token().aud("ffffffff-0000-4000-8000-000000000000").bearer()),
                Arguments.of("ID token (aud = client id de la SPA)", token().aud(TokensDePrueba.SPA).bearer()),
                Arguments.of("iss de otro tenant", token().iss(
                        "https://login.microsoftonline.com/22222222-0000-4000-8000-000000000000/v2.0").bearer()),
                Arguments.of("iss v1 (sts.windows.net)", token().iss(
                        "https://sts.windows.net/" + TokensDePrueba.TENANT + "/").bearer()),
                Arguments.of("no es un JWT", "Bearer esto-no-es-un-jwt"));
    }

    @ParameterizedTest(name = "{0} -> 401")
    @MethodSource("tokensRechazados")
    void tokensInvalidosDan401SinLlegarAlCrud(String caso, String authorization) throws Exception {
        for (var peticion : new org.springframework.test.web.servlet.RequestBuilder[] {
                conToken(get("/bff/catalogo"), authorization),
                conToken(checkout(), authorization)}) {
            MvcResult r = mvc.perform(peticion).andReturn();
            assertThat(r.getResponse().getStatus()).as(caso).isEqualTo(401);
            assertThat(r.getResponse().getHeader("WWW-Authenticate")).as(caso).startsWith("Bearer");
            assertThat(MediaType.parseMediaType(r.getResponse().getContentType())
                    .isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).as(caso).isTrue();
            assertThat(r.getResponse().getContentAsString()).contains("No autenticado").doesNotContain("Exception");
        }
        assertThat(CrudFalso.peticiones()).as(caso).isEmpty();
    }

    @Test
    void sinScopeOConElScopeEquivocadoDa403() throws Exception {
        String soloLeer = token().scp("ventas.leer").bearer();
        String soloCrear = token().scp("ventas.crear").bearer();
        String sinScp = token().sin("scp").bearer();

        assertStatus(conToken(checkout(), soloLeer), 403);
        assertStatus(conToken(get("/bff/catalogo"), soloCrear), 403);
        assertStatus(conToken(get("/bff/mis-ventas"), soloCrear), 403);
        assertStatus(conToken(get("/bff/panel/ventas"), soloCrear), 403);
        assertStatus(conToken(get("/bff/catalogo"), sinScp), 403);
        assertStatus(conToken(checkout(), sinScp), 403);

        MvcResult r = mvc.perform(conToken(checkout(), soloLeer)).andReturn();
        assertThat(r.getResponse().getHeader("WWW-Authenticate")).contains("insufficient_scope");
        assertThat(r.getResponse().getContentAsString()).contains("ventas.crear");
        assertThat(CrudFalso.peticiones()).isEmpty();
    }

    @Test
    void unTokenSinOidValidoNoIdentificaAUnCliente() throws Exception {
        assertStatus(conToken(get("/bff/mis-ventas"), token().sin("oid").bearer()), 403);
        assertStatus(conToken(checkout(), token().oid("cliente-0001").bearer()), 403);
        assertThat(CrudFalso.peticiones()).isEmpty();
    }

    @Test
    void conElScopeCorrectoPasa() throws Exception {
        CrudFalso.responder("POST", "/api/ordenes", CrudFalso.Respuesta.json(202, CrudFalso.fixture("orden.json")));

        assertStatus(conToken(get("/bff/catalogo"), token().scp("ventas.leer").bearer()), 200);
        assertStatus(conToken(checkout(), token().scp("ventas.crear").bearer()), 202);
    }

    @Test
    void losMetadatosDelRecursoDescribenLaVerificacionReal() throws Exception {
        String cuerpo = mvc.perform(get("/.well-known/oauth-protected-resource")).andReturn().getResponse()
                .getContentAsString();
        assertThat(com.jayway.jsonpath.JsonPath.<java.util.List<String>>read(cuerpo, "$.authorization_servers"))
                .containsExactly(TokensDePrueba.ISSUER);
        assertThat(com.jayway.jsonpath.JsonPath.<java.util.List<String>>read(cuerpo, "$.scopes_supported"))
                .containsExactly("ventas.crear", "ventas.leer");
        assertThat(com.jayway.jsonpath.JsonPath.<Boolean>read(cuerpo, "$.tls_client_certificate_bound_access_tokens"))
                .isFalse();
    }

    @Test
    void lasRutasNoPrevistasSeNieganYActuatorNoEstaEnElPuertoPublico() throws Exception {
        String valido = token().bearer();
        assertStatus(conToken(post("/bff/catalogo"), valido), 403);
        assertStatus(conToken(get("/bff/no-existe"), valido), 404);
        assertStatus(conToken(get("/api/productos"), valido), 403);
        assertStatus(get("/actuator/prometheus"), 404);
        assertThat(CrudFalso.peticiones()).isEmpty();
    }

    private void assertStatus(org.springframework.test.web.servlet.RequestBuilder peticion, int esperado)
            throws Exception {
        assertThat(mvc.perform(peticion).andReturn().getResponse().getStatus()).isEqualTo(esperado);
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder checkout() {
        return post("/bff/checkout").contentType(MediaType.APPLICATION_JSON).content(checkoutJson())
                .header("Idempotency-Key", "clave-seguridad-0001");
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder conToken(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder peticion, String authorization) {
        return authorization == null ? peticion : peticion.header("Authorization", authorization);
    }
}
