package cl.duoc.ventas.crud;

import cl.duoc.ventas.crud.outbox.OutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

/** CRUD-02 con fallo inyectado: si falla la 3.ª fila del Outbox no queda nada de la orden. */
@TestPropertySource(properties = "spring.kafka.listener.auto-startup=false")
class CheckoutAtomicoIT extends AbstractIT {

    @MockitoSpyBean
    OutboxRepository outbox;

    @Test
    void crud02_unFalloEnLaTerceraFilaDeOutboxDejaCeroFilasNuevas() throws Exception {
        AtomicInteger llamadas = new AtomicInteger();
        doAnswer(inv -> {
            if (llamadas.incrementAndGet() == 3) {
                throw new DataIntegrityViolationException("fallo inyectado en la 3.ª fila de outbox");
            }
            return inv.callRealMethod();
        }).when(outbox).insertar(any(), anyString(), anyString(), anyString());

        MvcResult r = postCheckout("cliente-atomico", "clave-atomico-0001",
                carrito("paris-online", new long[][] {{1, 1}, {2, 1}, {3, 1}}));

        assertThat(llamadas.get()).isEqualTo(3);
        assertThat(r.getResponse().getStatus()).isEqualTo(503);
        assertThat(r.getResponse().getContentAsString()).doesNotContain("Exception").doesNotContain("at cl.duoc");
        assertThat(contar("orden")).isZero();
        assertThat(contar("venta")).isZero();
        assertThat(contar("outbox")).isZero();
        assertThat(contar("venta_transicion")).isZero();
    }
}
