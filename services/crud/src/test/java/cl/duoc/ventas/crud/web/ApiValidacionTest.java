package cl.duoc.ventas.crud.web;

import cl.duoc.ventas.crud.catalogo.CatalogoController;
import cl.duoc.ventas.crud.catalogo.CatalogoRepository;
import cl.duoc.ventas.crud.config.CorrelacionFilter;
import cl.duoc.ventas.crud.config.Metricas;
import cl.duoc.ventas.crud.orden.CheckoutService;
import cl.duoc.ventas.crud.orden.OrdenController;
import cl.duoc.ventas.crud.orden.OrdenRepository;
import cl.duoc.ventas.crud.venta.VentaController;
import cl.duoc.ventas.crud.venta.VentaRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Validación de entrada de la API sin base de datos (corre en {@code docker build}). Ningún caso inválido llega a
 * la capa que escribe: CRUD-03 (cantidades), CRUD-14 (sin parámetro status), CRUD-15 (404 si es de otro cliente).
 */
@WebMvcTest(controllers = {OrdenController.class, VentaController.class, CatalogoController.class})
@Import({ManejadorErrores.class, CorrelacionFilter.class})
class ApiValidacionTest {

    private static final String CLIENTE = "cliente-a";
    private static final String CLAVE = "clave-de-prueba-0001";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    CheckoutService checkout;
    @MockitoBean
    OrdenRepository ordenes;
    @MockitoBean
    VentaRepository ventas;
    @MockitoBean
    CatalogoRepository catalogo;
    @MockitoBean
    Metricas metricas;

    @Test
    void elPanelRechazaElParametroStatus() throws Exception {
        mvc.perform(get("/api/ventas/procesadas").param("status", "PENDING")).andExpect(status().isBadRequest());
        verify(ventas, never()).procesadas(any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    void elPanelLimitaElTamanoDePagina() throws Exception {
        mvc.perform(get("/api/ventas/procesadas").param("size", "101")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/ventas/procesadas").param("from", "no-es-fecha")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/ventas/procesadas")
                        .param("from", "2026-12-11T10:00:00Z").param("to", "2026-12-11T09:00:00Z"))
                .andExpect(status().isBadRequest());
        verify(ventas, never()).procesadas(any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    void lasConsultasPropiasExigenElCliente() throws Exception {
        mvc.perform(get("/api/ventas")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/ventas").header(Cabeceras.CLIENTE, "con espacio")).andExpect(status().isBadRequest());
    }

    @Test
    void cantidadFueraDeRangoEs400YNoSeEscribe() throws Exception {
        for (int cantidad : new int[] {0, 101, -1}) {
            mvc.perform(checkout("{\"tiendaId\":\"paris-online\",\"paymentMethod\":\"débito\","
                            + "\"items\":[{\"productoId\":1,\"quantity\":" + cantidad + "}]}"))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(checkout("{\"tiendaId\":\"paris-online\",\"paymentMethod\":\"débito\",\"items\":[]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(checkout("{\"tiendaId\":\"paris-online\",\"paymentMethod\":\"bitcoin\","
                        + "\"items\":[{\"productoId\":1,\"quantity\":1}]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(checkout("{no es json")).andExpect(status().isBadRequest());
        verify(checkout, never()).checkout(any(), any(), any());
    }

    @Test
    void elCheckoutExigeIdempotencyKeyYCliente() throws Exception {
        String cuerpo = "{\"tiendaId\":\"paris-online\",\"paymentMethod\":\"débito\","
                + "\"items\":[{\"productoId\":1,\"quantity\":1}]}";
        mvc.perform(post("/api/ordenes").contentType(MediaType.APPLICATION_JSON).content(cuerpo)
                        .header(Cabeceras.CLIENTE, CLIENTE))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/ordenes").contentType(MediaType.APPLICATION_JSON).content(cuerpo)
                        .header(Cabeceras.IDEMPOTENCIA, CLAVE))
                .andExpect(status().isBadRequest());
        verify(checkout, never()).checkout(any(), any(), any());
    }

    @Test
    void unaVentaDeOtroClienteEs404() throws Exception {
        UUID eventId = UUID.randomUUID();
        when(ventas.porEventId(eventId)).thenReturn(Optional.of(venta(eventId, "cliente-b")));

        mvc.perform(get("/api/ventas/{id}", eventId).header(Cabeceras.CLIENTE, CLIENTE))
                .andExpect(status().isNotFound());
        verify(ventas, never()).historial(any());
    }

    @Test
    void devuelveElCorrelationIdRecibido() throws Exception {
        when(catalogo.productosActivos()).thenReturn(java.util.List.of());
        mvc.perform(get("/api/productos").header(CorrelacionFilter.HEADER, "abc-123"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelacionFilter.HEADER, "abc-123"));
    }

    private static org.springframework.test.web.servlet.RequestBuilder checkout(String cuerpo) {
        return post("/api/ordenes").contentType(MediaType.APPLICATION_JSON).content(cuerpo)
                .header(Cabeceras.CLIENTE, CLIENTE).header(Cabeceras.IDEMPOTENCIA, CLAVE);
    }

    private static VentaRepository.Vista venta(UUID eventId, String cliente) {
        OffsetDateTime ahora = OffsetDateTime.now();
        return new VentaRepository.Vista(eventId, UUID.randomUUID(), 1, cliente, ahora, "Paris Online", "online",
                "Santiago", "web", 1, "ropa", "Polera algodón", 1, 14990, 14990, "débito", "PENDING", null, null,
                null, null, ahora, ahora);
    }
}
