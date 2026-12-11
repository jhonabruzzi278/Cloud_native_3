package cl.duoc.ventas.crud.outbox;

import cl.duoc.ventas.crud.config.Metricas;
import cl.duoc.ventas.crud.config.VentasProperties;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Publica el Outbox en Kafka. Cada lote es una transacción de PostgreSQL:
 * <ol>
 *   <li>bloquea las filas pendientes más antiguas ({@code FOR UPDATE SKIP LOCKED});</li>
 *   <li>las envía en orden de {@code id} con el productor idempotente ({@code acks=all});</li>
 *   <li>marca {@code published_at} solo en las que recibieron ack, y confirma.</li>
 * </ol>
 * Entrega <b>al menos una vez</b>: si el proceso muere entre el ack y el commit, la fila se vuelve a enviar. El
 * duplicado lo absorbe {@code ms-negocio} (idempotencia por {@code eventId}, va a la DLQ como
 * {@code EVENTO_DUPLICADO}) y el consumidor de resultados de este servicio (estados terminales).
 */
@Component
public class OutboxPublicador {

    private static final Logger LOG = LoggerFactory.getLogger(OutboxPublicador.class);
    /** Mayor que {@code delivery.timeout.ms} del productor: el futuro siempre termina antes por sí mismo. */
    private static final long ESPERA_ACK_MS = 20_000;

    public record Resultado(int publicadas, int fallidas) {
        public static final Resultado VACIO = new Resultado(0, 0);
    }

    private final OutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate tx;
    private final Metricas metricas;
    private final int lote;

    public OutboxPublicador(OutboxRepository outbox, KafkaTemplate<String, String> kafka, TransactionTemplate tx,
                            Metricas metricas, VentasProperties props) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.tx = tx;
        this.metricas = metricas;
        this.lote = props.outbox().lote();
    }

    public Resultado publicarLote() {
        Resultado resultado = tx.execute(estado -> publicarFilas(outbox.bloquearPendientes(lote)));
        metricas.outboxPendientes(outbox.contarPendientes());
        return resultado == null ? Resultado.VACIO : resultado;
    }

    private Resultado publicarFilas(List<OutboxRepository.Fila> filas) {
        if (filas.isEmpty()) {
            return Resultado.VACIO;
        }
        List<CompletableFuture<SendResult<String, String>>> envios = new ArrayList<>(filas.size());
        for (OutboxRepository.Fila fila : filas) {
            CompletableFuture<SendResult<String, String>> envio;
            try {
                envio = kafka.send(new ProducerRecord<>(fila.topic(), fila.key(), fila.payload()));
            } catch (RuntimeException e) {
                envio = CompletableFuture.failedFuture(e);
            }
            envios.add(envio);
            if (envio.isCompletedExceptionally()) {
                // Falló antes de salir (sin metadatos: Kafka no responde). El resto del lote espera al siguiente
                // intento, así no se bloquea max.block.ms por cada fila y se mantiene el orden.
                break;
            }
        }

        int publicadas = 0;
        int fallidas = 0;
        for (int i = 0; i < envios.size(); i++) {
            OutboxRepository.Fila fila = filas.get(i);
            MDC.put("eventId", fila.eventId().toString());
            try {
                RecordMetadata ack = envios.get(i).get(ESPERA_ACK_MS, TimeUnit.MILLISECONDS).getRecordMetadata();
                outbox.marcarPublicada(fila.id());
                metricas.outboxPublicado();
                publicadas++;
                LOG.info("venta publicada topic={} partition={} offset={} outboxId={}",
                        ack.topic(), ack.partition(), ack.offset(), fila.id());
            } catch (ExecutionException | TimeoutException e) {
                Throwable causa = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
                outbox.registrarFallo(fila.id(), causa.getClass().getSimpleName() + ": " + causa.getMessage());
                metricas.outboxFallo();
                fallidas++;
                LOG.warn("envío del outbox falló outboxId={} error={}", fila.id(), causa.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("publicador interrumpido", e);
            } finally {
                MDC.remove("eventId");
            }
        }
        return new Resultado(publicadas, fallidas);
    }
}
