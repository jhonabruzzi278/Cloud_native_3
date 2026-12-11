package cl.duoc.ventas.bff;

import cl.duoc.ventas.bff.soporte.BffTestBase;
import cl.duoc.ventas.bff.soporte.CrudFalso;
import cl.duoc.ventas.bff.soporte.CrudFalso.Respuesta;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.concurrent.atomic.AtomicInteger;

import static cl.duoc.ventas.bff.soporte.TokensDePrueba.token;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * BFF-05: con el CRUD fallando el BFF responde 503 legible y sin traza. Un GET se reintenta ante fallos
 * transitorios; un POST nunca.
 */
class ResilienciaBffTest extends BffTestBase {

    private static final String NO_DISPONIBLE = "{\"title\":\"Base de datos no disponible\",\"status\":503,"
            + "\"detail\":\"No se pudo completar la operación.\"}";

    @Test
    void unGetSeReintentaYSiElCrudSeRecuperaResponde200() throws Exception {
        AtomicInteger llamadas = new AtomicInteger();
        CrudFalso.responder("GET", "/api/productos", p -> llamadas.incrementAndGet() == 1
                ? Respuesta.json(503, NO_DISPONIBLE)
                : Respuesta.json(200, CrudFalso.fixture("productos.json")));

        MvcResult r = mvc.perform(get("/bff/catalogo").header("Authorization", token().bearer())).andReturn();

        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(CrudFalso.peticiones("GET", "/api/productos")).hasSize(2);
    }

    @Test
    void unGetQueSigueFallandoDa503TrasTresIntentos() throws Exception {
        CrudFalso.responder("GET", "/api/ventas", Respuesta.json(503, NO_DISPONIBLE));

        MvcResult r = mvc.perform(get("/bff/mis-ventas").header("Authorization", token().bearer())).andReturn();

        assertNoDisponibleLegible(r);
        assertThat(CrudFalso.peticiones("GET", "/api/ventas")).hasSize(3);
    }

    @Test
    void unGetQueVencePorTiempoSeReintentaYDa503() throws Exception {
        CrudFalso.responder("GET", "/api/ventas", Respuesta.json(200, "{}").conDemora(1_500));

        MvcResult r = mvc.perform(get("/bff/mis-ventas").header("Authorization", token().bearer())).andReturn();

        assertNoDisponibleLegible(r);
        assertThat(CrudFalso.peticiones("GET", "/api/ventas")).hasSize(3);
    }

    @Test
    void unPostNuncaSeReintentaNiConErrorNiConTimeout() throws Exception {
        CrudFalso.responder("POST", "/api/ordenes", Respuesta.json(503, NO_DISPONIBLE));
        assertNoDisponibleLegible(checkout("clave-resiliencia-01"));
        assertThat(CrudFalso.peticiones("POST", "/api/ordenes")).hasSize(1);

        CrudFalso.reiniciar();
        CrudFalso.responder("POST", "/api/ordenes", Respuesta.json(202, CrudFalso.fixture("orden.json")).conDemora(1_500));
        assertNoDisponibleLegible(checkout("clave-resiliencia-02"));
        Thread.sleep(700);  // el CRUD falso termina su respuesta lenta; no debe llegar un segundo POST
        assertThat(CrudFalso.peticiones("POST", "/api/ordenes")).hasSize(1);
    }

    @Test
    void unErrorInternoDelCrudNoSeReintentaNiSeFiltra() throws Exception {
        CrudFalso.responder("GET", "/api/productos", Respuesta.json(500,
                "{\"title\":\"Internal Server Error\",\"status\":500,\"detail\":\"java.lang.NullPointerException at x\"}"));

        MvcResult r = mvc.perform(get("/bff/catalogo").header("Authorization", token().bearer())).andReturn();

        assertNoDisponibleLegible(r);
        assertThat(r.getResponse().getContentAsString()).doesNotContain("NullPointer");
        assertThat(CrudFalso.peticiones("GET", "/api/productos")).hasSize(1);
    }

    private MvcResult checkout(String clave) throws Exception {
        return mvc.perform(post("/bff/checkout").contentType(MediaType.APPLICATION_JSON).content(checkoutJson())
                .header("Authorization", token().bearer()).header("Idempotency-Key", clave)).andReturn();
    }

    static void assertNoDisponibleLegible(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus()).isEqualTo(503);
        assertThat(r.getResponse().getHeader("Retry-After")).isEqualTo("5");
        assertThat(r.getResponse().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        String cuerpo = r.getResponse().getContentAsString();
        assertThat(cuerpo).contains("Intente de nuevo en unos segundos")
                .doesNotContain("Exception").doesNotContain("at cl.").doesNotContain("localhost");
    }
}
