package cl.duoc.ventas.crud.orden;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OrdenRespuestaTest {

    @Test
    void elEstadoDeLaOrdenResumeElDeSusVentas() {
        assertThat(OrdenRespuesta.resumen(lineas("PENDING", "PROCESSED"))).isEqualTo("PENDING");
        assertThat(OrdenRespuesta.resumen(lineas("PROCESSED", "PROCESSED"))).isEqualTo("PROCESSED");
        assertThat(OrdenRespuesta.resumen(lineas("REJECTED", "REJECTED"))).isEqualTo("REJECTED");
        assertThat(OrdenRespuesta.resumen(lineas("PROCESSED", "REJECTED"))).isEqualTo("PARTIAL");
    }

    @Test
    void laHuellaIgnoraCamposQueNoDefinenLaCompra() {
        var a = new CheckoutRequest("paris-online", "débito", List.of(new CheckoutRequest.Linea(1L, 2)));
        var b = new CheckoutRequest("paris-online", "débito", List.of(new CheckoutRequest.Linea(1L, 2)));
        var c = new CheckoutRequest("paris-online", "débito", List.of(new CheckoutRequest.Linea(1L, 3)));
        assertThat(CheckoutService.huella(a)).isEqualTo(CheckoutService.huella(b));
        assertThat(CheckoutService.huella(a)).isNotEqualTo(CheckoutService.huella(c));
    }

    private static List<OrdenRespuesta.Linea> lineas(String... estados) {
        return java.util.Arrays.stream(estados)
                .map(e -> new OrdenRespuesta.Linea(UUID.randomUUID(), 1, 1, "p", 1, 1, 1, e, null, null))
                .toList();
    }
}
