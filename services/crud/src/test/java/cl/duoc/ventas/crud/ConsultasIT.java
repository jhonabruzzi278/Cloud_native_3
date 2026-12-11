package cl.duoc.ventas.crud;

import cl.duoc.ventas.crud.venta.TransicionService;
import cl.duoc.ventas.crud.venta.VentaRepository;
import cl.duoc.ventas.crud.web.Cabeceras;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** CRUD-14 (el panel solo ve PROCESSED) y CRUD-15 (cada cliente solo ve lo suyo). */
class ConsultasIT extends AbstractIT {

    private static final String CLIENTE_A = "cliente-a";
    private static final String CLIENTE_B = "cliente-b";

    @Autowired
    TransicionService transiciones;

    @Test
    void crud14_elPanelDevuelveSoloProcesadasOrdenadasYFiltradas() throws Exception {
        List<UUID> a = comprar(CLIENTE_A, new long[] {1, 1}, new long[] {2, 1}, new long[] {3, 1}, new long[] {4, 1});
        Instant t0 = Instant.parse("2026-12-11T10:00:00Z");
        transiciones.procesada(a.get(0), t0, false, 14990, origen());
        transiciones.procesada(a.get(1), t0.plusSeconds(60), false, 34990, origen());
        transiciones.rechazada(a.get(2), "MONTO_SOBRE_LIMITE", "NEGOCIO", origen());
        // a.get(3) queda PENDING.

        String cuerpo = mvc.perform(get("/api/ventas/procesadas")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(cuerpo, "$.items[*].status")).containsOnly("PROCESSED");
        assertThat(JsonPath.<List<String>>read(cuerpo, "$.items[*].eventId"))
                .containsExactly(a.get(1).toString(), a.get(0).toString());
        assertThat(JsonPath.<Integer>read(cuerpo, "$.total")).isEqualTo(2);

        mvc.perform(get("/api/ventas/procesadas").param("from", t0.plusSeconds(30).toString()))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].eventId").value(a.get(1).toString()));
        mvc.perform(get("/api/ventas/procesadas").param("to", t0.plusSeconds(30).toString()))
                .andExpect(jsonPath("$.items[0].eventId").value(a.get(0).toString()));
        mvc.perform(get("/api/ventas/procesadas").param("store", "Otra tienda"))
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/ventas/procesadas").param("size", "1").param("page", "1"))
                .andExpect(jsonPath("$.items[0].eventId").value(a.get(0).toString()));
        mvc.perform(get("/api/ventas/procesadas").param("status", "PENDING")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/ventas/procesadas").param("size", "101")).andExpect(status().isBadRequest());
    }

    @Test
    void crud15_cadaClienteVeSoloSusVentasYSuHistorial() throws Exception {
        UUID deA = comprar(CLIENTE_A, new long[] {5, 3}).getFirst();
        UUID deB = comprar(CLIENTE_B, new long[] {6, 1}).getFirst();
        transiciones.procesada(deA, Instant.now(), false, 3L * 1690, origen());

        mvc.perform(get("/api/ventas/{id}", deA).header(Cabeceras.CLIENTE, CLIENTE_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.venta.status").value("PROCESSED"))
                .andExpect(jsonPath("$.historial.length()").value(2))
                .andExpect(jsonPath("$.historial[0].hacia").value("PENDING"))
                .andExpect(jsonPath("$.historial[1].hacia").value("PROCESSED"));
        mvc.perform(get("/api/ventas/{id}", deA).header(Cabeceras.CLIENTE, CLIENTE_B))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/ventas/{id}", UUID.randomUUID()).header(Cabeceras.CLIENTE, CLIENTE_A))
                .andExpect(status().isNotFound());

        String misVentas = mvc.perform(get("/api/ventas").header(Cabeceras.CLIENTE, CLIENTE_B))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(misVentas, "$.items[*].eventId")).containsExactly(deB.toString());

        String ordenId = jdbc.sql("SELECT orden_id::text FROM venta WHERE event_id = :id").param("id", deA)
                .query(String.class).single();
        mvc.perform(get("/api/ordenes/{id}", ordenId).header(Cabeceras.CLIENTE, CLIENTE_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROCESSED"))
                .andExpect(jsonPath("$.totalClp").value(3 * 1690));
        mvc.perform(get("/api/ordenes/{id}", ordenId).header(Cabeceras.CLIENTE, CLIENTE_B))
                .andExpect(status().isNotFound());
    }

    private static VentaRepository.Origen origen() {
        return new VentaRepository.Origen("ventas-procesadas", "ventas-procesadas", 0, 0L);
    }
}
