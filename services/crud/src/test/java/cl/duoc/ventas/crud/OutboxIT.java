package cl.duoc.ventas.crud;

import cl.duoc.ventas.crud.outbox.OutboxPublicador;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** CRUD-05 (publicación con la forma que acepta ms-validador) y CRUD-08 (dos publicadores, cada fila una vez). */
class OutboxIT extends AbstractIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> TEXTOS = List.of("eventId", "store", "storeFormat", "city", "channel",
            "category", "product", "customerId", "paymentMethod");

    @Test
    void crud05_cadaFilaSePublicaEnVentasRawConClaveCustomerIdYFormaValida() throws Exception {
        String cliente = "cliente-outbox-" + UUID.randomUUID().toString().substring(0, 8);
        List<UUID> ids = comprar(cliente, new long[] {2, 3}, new long[] {6, 12});

        Instant inicio = Instant.now();
        OutboxPublicador.Resultado resultado = publicador.publicarLote();
        Duration demora = Duration.between(inicio, Instant.now());

        assertThat(resultado.publicadas()).isEqualTo(2);
        assertThat(demora).isLessThan(Duration.ofSeconds(5));
        assertThat(jdbc.sql("SELECT count(*) FROM outbox WHERE published_at IS NULL").query(Long.class).single()).isZero();

        List<ConsumerRecord<String, String>> mensajes = leer("ventas-raw", r -> cliente.equals(r.key()), 2,
                Duration.ofSeconds(20));
        assertThat(mensajes).hasSize(2);
        assertThat(mensajes).extracting(r -> JSON.readTree(r.value()).get("eventId").asString())
                .containsExactlyInAnyOrderElementsOf(ids.stream().map(UUID::toString).toList());
        for (ConsumerRecord<String, String> m : mensajes) {
            cumpleReglasDeMsValidador(m);
        }
    }

    @Test
    void crud08_dosPublicadoresConcurrentesPublicanCadaFilaExactamenteUnaVez() throws Exception {
        jdbc.sql("""
                INSERT INTO outbox (event_id, topic, key, payload)
                SELECT gen_random_uuid(), :topico, 'k' || (i % 10), jsonb_build_object('i', i)
                FROM generate_series(1, 1000) AS i""").param("topico", TOPICO_CONCURRENCIA).update();

        CountDownLatch salida = new CountDownLatch(1);
        ExecutorService hilos = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> trabajos = List.of(
                    hilos.submit(() -> vaciar(salida)),
                    hilos.submit(() -> vaciar(salida)));
            salida.countDown();
            int a = trabajos.get(0).get();
            int b = trabajos.get(1).get();

            assertThat(a + b).isEqualTo(1000);
            assertThat(a).as("publicador A").isPositive();
            assertThat(b).as("publicador B").isPositive();
        } finally {
            hilos.shutdownNow();
        }
        assertThat(jdbc.sql("SELECT count(*) FROM outbox WHERE published_at IS NULL").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT max(attempts) FROM outbox").query(Integer.class).single()).isEqualTo(1);

        List<ConsumerRecord<String, String>> mensajes = leer(TOPICO_CONCURRENCIA, r -> true, 1000, Duration.ofSeconds(60));
        Set<Integer> distintos = mensajes.stream().map(r -> JSON.readTree(r.value()).get("i").intValue())
                .collect(Collectors.toSet());
        assertThat(mensajes).hasSize(1000);
        assertThat(distintos).hasSize(1000);
    }

    private int vaciar(CountDownLatch salida) throws InterruptedException {
        salida.await();
        int total = 0;
        OutboxPublicador.Resultado r;
        do {
            r = publicador.publicarLote();
            total += r.publicadas();
        } while (r.publicadas() > 0);
        return total;
    }

    /** Las mismas reglas que aplica SaleValidationProcessor de ms-validador. */
    private static void cumpleReglasDeMsValidador(ConsumerRecord<String, String> m) {
        JsonNode json = JSON.readTree(m.value());
        for (String campo : TEXTOS) {
            assertThat(json.get(campo).isString()).as(campo).isTrue();
            assertThat(json.get(campo).asString()).as(campo).isNotBlank().isEqualTo(json.get(campo).asString().trim());
        }
        for (String campo : List.of("quantity", "unitPriceClp", "totalClp")) {
            assertThat(json.get(campo).isInt()).as(campo).isTrue();
            assertThat(json.get(campo).intValue()).as(campo).isPositive();
        }
        assertThat((long) json.get("quantity").intValue() * json.get("unitPriceClp").intValue())
                .isEqualTo(json.get("totalClp").intValue());
        assertThat(m.key()).isEqualTo(json.get("customerId").asString());
        assertThat(Instant.parse(json.get("eventTime").asString())).isBefore(Instant.now().plusSeconds(1));
    }
}
