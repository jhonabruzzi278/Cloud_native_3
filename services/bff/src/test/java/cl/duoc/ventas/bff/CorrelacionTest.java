package cl.duoc.ventas.bff;

import cl.duoc.ventas.bff.soporte.BffTestBase;
import cl.duoc.ventas.bff.soporte.CrudFalso;
import cl.duoc.ventas.bff.soporte.CrudFalso.Respuesta;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Arrays;
import java.util.List;

import static cl.duoc.ventas.bff.soporte.TokensDePrueba.OID_A;
import static cl.duoc.ventas.bff.soporte.TokensDePrueba.token;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * BFF-06: {@code X-Correlation-Id} entra, sale en la respuesta, llega al CRUD en cada llamada (también en los
 * reintentos) y aparece en los logs JSON del BFF junto a los claims del token (nunca el token).
 */
@ExtendWith(OutputCaptureExtension.class)
class CorrelacionTest extends BffTestBase {

    @Test
    void elCorrelationIdSePropagaAlCrudYQuedaEnLosLogs(CapturedOutput salida) throws Exception {
        CrudFalso.responder("POST", "/api/ordenes", Respuesta.json(202, CrudFalso.fixture("orden.json")));
        String jwt = token().jwt();

        MvcResult r = mvc.perform(post("/bff/checkout").contentType(MediaType.APPLICATION_JSON).content(checkoutJson())
                        .header("Authorization", "Bearer " + jwt).header("Idempotency-Key", "clave-correlacion-1")
                        .header("X-Correlation-Id", "corr-prueba-123"))
                .andReturn();

        assertThat(r.getResponse().getStatus()).isEqualTo(202);
        assertThat(r.getResponse().getHeader("X-Correlation-Id")).isEqualTo("corr-prueba-123");
        assertThat(CrudFalso.peticiones("POST", "/api/ordenes").getFirst().cabecera("X-Correlation-Id"))
                .isEqualTo("corr-prueba-123");

        List<String> lineas = Arrays.stream(salida.getOut().split("\n"))
                .filter(l -> l.contains("corr-prueba-123")).toList();
        assertThat(lineas).anySatisfy(l -> assertThat(l.trim()).startsWith("{")
                .contains("\"correlationId\":\"corr-prueba-123\"")
                .contains("token aceptado")
                .contains("oid=" + OID_A)
                .contains("scp=ventas.crear ventas.leer"));
        assertThat(salida.getOut()).doesNotContain(jwt);
    }

    @Test
    void sinCabeceraSeGeneraUnoYSeUsaEnTodosLosReintentos() throws Exception {
        CrudFalso.responder("GET", "/api/productos", Respuesta.json(503, "{}"));

        MvcResult r = mvc.perform(get("/bff/catalogo").header("Authorization", token().bearer())).andReturn();

        String generado = r.getResponse().getHeader("X-Correlation-Id");
        assertThat(generado).matches("[0-9a-f-]{36}");
        assertThat(CrudFalso.peticiones("GET", "/api/productos")).hasSize(3)
                .allSatisfy(p -> assertThat(p.cabecera("X-Correlation-Id")).isEqualTo(generado));
    }

    @Test
    void tambienVieneEnUn401YUnValorConCaracteresRarosSeReemplaza() throws Exception {
        MvcResult r = mvc.perform(get("/bff/catalogo").header("X-Correlation-Id", "corr-401")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(r.getResponse().getHeader("X-Correlation-Id")).isEqualTo("corr-401");

        MvcResult raro = mvc.perform(get("/bff/catalogo").header("X-Correlation-Id", "a\"b} {inyectado")).andReturn();
        assertThat(raro.getResponse().getHeader("X-Correlation-Id")).matches("[0-9a-f-]{36}");
    }
}
