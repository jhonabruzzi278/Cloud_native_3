package cl.duoc.ventas.crud;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** CRUD-01 a CRUD-04 y CRUD-16 contra PostgreSQL real. */
class CheckoutIT extends AbstractIT {

    private static final String CLIENTE = "cliente-checkout";

    @Test
    void crud01_catalogoSoloActivosConPrecioEnteroPositivo() throws Exception {
        MvcResult r = mvc.perform(get("/api/productos")).andExpect(status().isOk()).andReturn();
        List<Map<String, Object>> productos = JsonPath.read(r.getResponse().getContentAsString(), "$");

        assertThat(productos).hasSizeGreaterThanOrEqualTo(8);
        assertThat(productos).allSatisfy(p -> assertThat(p.get("precioClp")).isInstanceOf(Integer.class)
                .satisfies(precio -> assertThat((Integer) precio).isPositive()));
        assertThat(productos).extracting(p -> ((Number) p.get("id")).longValue()).doesNotContain(10L);
        mvc.perform(get("/api/tiendas")).andExpect(status().isOk()).andExpect(jsonPath("$[0].formato").exists());
    }

    @Test
    void crud02_tresLineasCreanTresVentasPendingConOutboxYAuditoria() throws Exception {
        MvcResult r = postCheckout(CLIENTE, "clave-crud02-0001", carrito("paris-online",
                new long[][] {{1, 2}, {5, 10}, {7, 1}}));

        assertThat(r.getResponse().getStatus()).isEqualTo(202);
        assertThat(r.getResponse().getHeader("Location")).startsWith("/api/ordenes/");
        String cuerpo = r.getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(cuerpo, "$.ventas[*].status")).containsOnly("PENDING");
        assertThat(JsonPath.<String>read(cuerpo, "$.status")).isEqualTo("PENDING");

        assertThat(jdbc.sql("SELECT count(*) FROM venta WHERE status = 'PENDING'").query(Long.class).single()).isEqualTo(3);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox WHERE published_at IS NULL").query(Long.class).single()).isEqualTo(3);
        assertThat(jdbc.sql("SELECT count(*) FROM venta_transicion WHERE fuente = 'CHECKOUT' AND hacia = 'PENDING'")
                .query(Long.class).single()).isEqualTo(3);
        // Cada fila del outbox corresponde a una venta y lleva la clave customerId.
        assertThat(jdbc.sql("SELECT count(*) FROM outbox o JOIN venta v USING (event_id) WHERE o.key = v.customer_id")
                .query(Long.class).single()).isEqualTo(3);
    }

    @Test
    void crud03_elPrecioSaleDelCatalogoYLosErroresNoEscribenNada() throws Exception {
        String conPreciosFalsos = "{\"tiendaId\":\"paris-online\",\"paymentMethod\":\"crédito\",\"items\":["
                + "{\"productoId\":2,\"quantity\":3,\"unitPriceClp\":1,\"totalClp\":3}],\"totalClp\":3}";
        MvcResult r = postCheckout(CLIENTE, "clave-crud03-0001", conPreciosFalsos);

        assertThat(r.getResponse().getStatus()).isEqualTo(202);
        assertThat(jdbc.sql("SELECT unit_price_clp FROM venta").query(Integer.class).single()).isEqualTo(34990);
        assertThat(jdbc.sql("SELECT total_clp FROM venta").query(Long.class).single()).isEqualTo(3L * 34990);
        assertThat(jdbc.sql("SELECT payload->>'totalClp' FROM outbox").query(String.class).single())
                .isEqualTo(String.valueOf(3 * 34990));

        limpiarTodo();
        assertThat(postCheckout(CLIENTE, "clave-crud03-0002", carrito("paris-online", new long[][] {{1, 1}, {999, 1}}))
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(postCheckout(CLIENTE, "clave-crud03-0003", carrito("paris-online", new long[][] {{10, 1}}))
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(postCheckout(CLIENTE, "clave-crud03-0004", carrito("no-existe", new long[][] {{1, 1}}))
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(postCheckout(CLIENTE, "clave-crud03-0005", carrito("paris-online", new long[][] {{1, 101}}))
                .getResponse().getStatus()).isEqualTo(400);
        assertThat(postCheckout(CLIENTE, "clave-crud03-0006", carrito("paris-online", new long[][] {{1, 0}}))
                .getResponse().getStatus()).isEqualTo(400);
        assertNadaEscrito();
    }

    @Test
    void crud04_mismaIdempotencyKeyDevuelveLaMismaOrdenSinFilasNuevas() throws Exception {
        String cuerpo = carrito("falabella-online", new long[][] {{3, 1}, {4, 2}});
        MvcResult primera = postCheckout(CLIENTE, "clave-crud04-0001", cuerpo);
        MvcResult segunda = postCheckout(CLIENTE, "clave-crud04-0001", cuerpo);

        assertThat(segunda.getResponse().getStatus()).isEqualTo(202);
        assertThat(segunda.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat(primera.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("false");
        List<String> ids1 = JsonPath.read(primera.getResponse().getContentAsString(), "$.ventas[*].eventId");
        List<String> ids2 = JsonPath.read(segunda.getResponse().getContentAsString(), "$.ventas[*].eventId");
        assertThat(ids2).isEqualTo(ids1);
        assertThat(contar("orden")).isEqualTo(1);
        assertThat(contar("venta")).isEqualTo(2);
        assertThat(contar("outbox")).isEqualTo(2);

        // Otro cliente con la misma clave es otra compra.
        assertThat(postCheckout("otro-cliente", "clave-crud04-0001", cuerpo).getResponse().getStatus()).isEqualTo(202);
        assertThat(contar("orden")).isEqualTo(2);

        // La misma clave con otro carrito es un error del cliente, no un reintento.
        MvcResult distinta = postCheckout(CLIENTE, "clave-crud04-0001", carrito("falabella-online", new long[][] {{3, 5}}));
        assertThat(distinta.getResponse().getStatus()).isEqualTo(422);
        assertThat(contar("venta")).isEqualTo(4);
    }

    @Test
    void crud16_elTriggerImpideSalirDeUnEstadoTerminal() throws Exception {
        UUID eventId = comprar(CLIENTE, new long[] {1, 1}).getFirst();
        jdbc.sql("UPDATE venta SET status = 'PROCESSED', processed_at = now() WHERE event_id = :id")
                .param("id", eventId).update();

        assertThatThrownBy(() -> jdbc.sql("UPDATE venta SET status = 'PENDING' WHERE event_id = :id")
                .param("id", eventId).update())
                .hasMessageContaining("estado terminal");
        assertThatThrownBy(() -> jdbc.sql("UPDATE venta SET status = 'REJECTED' WHERE event_id = :id")
                .param("id", eventId).update())
                .hasMessageContaining("estado terminal");
        assertThat(estado(eventId)).isEqualTo("PROCESSED");
    }

    @Test
    void elCuerpoSinJsonValidoEs400() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/ordenes")
                        .contentType(MediaType.APPLICATION_JSON).content("{")
                        .header("X-Customer-Id", CLIENTE).header("Idempotency-Key", "clave-json-0001"))
                .andExpect(status().isBadRequest());
        assertNadaEscrito();
    }

    private void limpiarTodo() {
        jdbc.sql("TRUNCATE venta_transicion, outbox, venta, orden RESTART IDENTITY CASCADE").update();
    }

    private void assertNadaEscrito() {
        assertThat(contar("orden")).isZero();
        assertThat(contar("venta")).isZero();
        assertThat(contar("outbox")).isZero();
        assertThat(contar("venta_transicion")).isZero();
    }
}
