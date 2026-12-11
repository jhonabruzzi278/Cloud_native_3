package cl.duoc.ventas.crud;

import cl.duoc.ventas.crud.venta.TransicionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** CRUD-13: expiración de ventas sin resultado y resultado que llega tarde. */
class ExpiracionIT extends AbstractIT {

    private static final String CLIENTE = "cliente-expira";

    @Autowired
    TransicionService transiciones;

    @Test
    void crud13_expiraSoloPendingPublicadasYIgnoraElResultadoTardio() throws Exception {
        UUID sinRespuesta = comprar(CLIENTE, new long[] {1, 1}).getFirst();
        UUID terminada = comprar(CLIENTE, new long[] {2, 1}).getFirst();
        publicador.publicarLote();
        UUID enOutbox = comprar(CLIENTE, new long[] {3, 1}).getFirst();   // aún sin publicar en Kafka

        enviar("ventas-procesadas", terminada.toString(), processedSale(terminada, 34990, false));
        await().atMost(Duration.ofSeconds(45)).until(() -> estado(terminada).equals("PROCESSED"));

        List<UUID> expiradas = transiciones.expirar(0, 500);

        assertThat(expiradas).containsExactly(sinRespuesta);
        var fila = jdbc.sql("SELECT status, reason, stage FROM venta WHERE event_id = :id")
                .param("id", sinRespuesta).query().singleRow();
        assertThat(fila).containsEntry("status", "REJECTED").containsEntry("reason", "EXPIRADA")
                .containsEntry("stage", "CRUD");
        assertThat(jdbc.sql("SELECT fuente FROM venta_transicion WHERE event_id = :id AND hacia = 'REJECTED'")
                .param("id", sinRespuesta).query(String.class).single()).isEqualTo("EXPIRACION");
        assertThat(estado(terminada)).isEqualTo("PROCESSED");
        assertThat(estado(enOutbox)).isEqualTo("PENDING");

        double tardios = contador("resultado.tras.expirar");
        enviar("ventas-procesadas", sinRespuesta.toString(), processedSale(sinRespuesta, 14990, false));
        await().atMost(Duration.ofSeconds(45)).until(() -> contador("resultado.tras.expirar") >= tardios + 1);
        assertThat(estado(sinRespuesta)).isEqualTo("REJECTED");
        assertThat(contador("eventos.ignorados", "motivo", "TRAS_EXPIRAR")).isPositive();
    }
}
