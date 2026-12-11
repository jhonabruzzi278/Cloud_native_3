package cl.duoc.ventas.crud;

import cl.duoc.ventas.crud.outbox.OutboxPublicador;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * CRUD-06: con Kafka sin responder el checkout sigue aceptando ventas (quedan en el Outbox y el gauge sube); al
 * volver Kafka se publican todas, en orden de id.
 *
 * <p>Puede haber duplicados y la prueba lo acepta: con el broker pausado el envío vence por tiempo, pero la petición
 * ya estaba en el socket y el broker la escribe al reanudarse; el reenvío del Outbox la repite. Es la entrega
 * "al menos una vez" de CRUD-07: {@code ms-negocio} descarta el duplicado por {@code eventId}.
 */
class OutboxKafkaCaidoIT extends AbstractIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void crud06_kafkaCaidoNoPierdeVentas() throws Exception {
        String cliente = "cliente-caido-" + UUID.randomUUID().toString().substring(0, 8);
        var docker = KAFKA.getDockerClient();
        docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
        try {
            List<UUID> ids = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                ids.addAll(comprar(cliente, new long[] {1, 1}, new long[] {5, 2}));  // 202 con Kafka caído
            }
            OutboxPublicador.Resultado sinKafka = publicador.publicarLote();

            assertThat(sinKafka.publicadas()).isZero();
            assertThat(sinKafka.fallidas()).isPositive();
            assertThat(metricas.get("outbox.pendientes").gauge().value()).isEqualTo(6.0);
            assertThat(jdbc.sql("SELECT count(*) FROM outbox WHERE last_error IS NOT NULL").query(Long.class).single())
                    .isPositive();
            assertThat(ids).hasSize(6);
        } finally {
            docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }

        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofSeconds(1)).until(() -> {
            publicador.publicarLote();
            return metricas.get("outbox.pendientes").gauge().value() == 0.0;
        });

        List<String> esperado = jdbc.sql("SELECT event_id::text FROM outbox ORDER BY id").query(String.class).list();
        // Mismo cliente = misma clave = misma partición: el orden del tópico es comparable con el del Outbox.
        List<ConsumerRecord<String, String>> mensajes = leer("ventas-raw", r -> cliente.equals(r.key()), 6,
                Duration.ofSeconds(30));
        List<String> publicado = mensajes.stream()
                .map(r -> JSON.readTree(r.value()).get("eventId").asString()).toList();
        // Ninguna venta perdida y la primera aparición de cada una respeta el orden del Outbox.
        assertThat(publicado.stream().distinct().toList()).containsExactlyElementsOf(esperado);
        System.out.printf("CRUD-06: %d filas de outbox, %d mensajes en ventas-raw (%d duplicados por timeout ambiguo)%n",
                esperado.size(), publicado.size(), publicado.size() - esperado.size());
    }
}
