package cl.duoc.ventas.validador;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.Topology;
import org.apache.kafka.streams.errors.StreamsUncaughtExceptionHandler;
import org.apache.kafka.streams.kstream.Consumed;
import org.apache.kafka.streams.kstream.KStream;
import org.apache.kafka.streams.kstream.Named;
import org.apache.kafka.streams.kstream.Produced;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Properties;

/**
 * MS procesador 1 · validación.
 *
 * <pre>
 *  ventas-raw ──▶ validar-venta ──┬─ válida   ─▶ ventas-validadas   (Sale, timestamp = eventTime)
 *                                 └─ inválida ─▶ ventas-raw-dlq     (evidencia: original + origen + motivo)
 *                                              ▶ ventas-rechazadas  (evento correlacionable por eventId)
 * </pre>
 *
 * Servicio sin estado: no tiene state stores ni tópicos internos, así que se puede escalar y reiniciar sin
 * restauración. Escala hasta el número de particiones de {@code ventas-raw}.
 */
public final class ValidadorApp {

    private static final Logger LOG = LoggerFactory.getLogger(ValidadorApp.class);

    public static void main(String[] args) {
        String bootstrap = env("KAFKA_BOOTSTRAP", "localhost:9092");
        String rawTopic = env("RAW_TOPIC", "ventas-raw");
        String validatedTopic = env("VALIDATED_TOPIC", "ventas-validadas");
        String dlqTopic = env("DLQ_TOPIC", "ventas-raw-dlq");
        String rejectedTopic = env("REJECTED_TOPIC", "ventas-rechazadas");
        String applicationId = env("GROUP_ID", "ms-validador");

        var props = new Properties();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, applicationId);
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        props.put(StreamsConfig.DEFAULT_KEY_SERDE_CLASS_CONFIG, Serdes.StringSerde.class);
        props.put(StreamsConfig.DEFAULT_VALUE_SERDE_CLASS_CONFIG, Serdes.StringSerde.class);
        props.put(StreamsConfig.PROCESSING_GUARANTEE_CONFIG, StreamsConfig.EXACTLY_ONCE_V2);
        props.put(StreamsConfig.REPLICATION_FACTOR_CONFIG, 2);
        props.put(StreamsConfig.topicPrefix(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG), 1);
        props.put(StreamsConfig.COMMIT_INTERVAL_MS_CONFIG, 1000);
        props.put(StreamsConfig.STATE_DIR_CONFIG, env("STREAMS_STATE_DIR", "/tmp/kafka-streams"));
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

        var streams = new KafkaStreams(buildTopology(rawTopic, validatedTopic, dlqTopic, rejectedTopic), props);
        streams.setStateListener((now, before) -> LOG.info("estado Kafka Streams {} -> {}", before, now));
        streams.setUncaughtExceptionHandler(e -> {
            LOG.error("fallo inesperado del hilo de Streams; se reemplaza el hilo", e);
            return StreamsUncaughtExceptionHandler.StreamThreadExceptionResponse.REPLACE_THREAD;
        });
        Runtime.getRuntime().addShutdownHook(new Thread(() -> streams.close(Duration.ofSeconds(30))));

        LOG.info("ms-validador app={} raw={} validadas={} dlq={} rechazadas={}",
                applicationId, rawTopic, validatedTopic, dlqTopic, rejectedTopic);
        streams.start();
    }

    public static Topology buildTopology(String rawTopic, String validatedTopic, String dlqTopic,
                                         String rejectedTopic) {
        StreamsBuilder builder = new StreamsBuilder();

        KStream<String, SaleValidationProcessor.Outcome> checked = builder
                .stream(rawTopic, Consumed.with(Serdes.String(), Serdes.String()))
                .processValues(SaleValidationProcessor::new, Named.as("validar-venta"));

        checked.filter((key, outcome) -> outcome.sale() != null, Named.as("validas"))
                .mapValues(SaleValidationProcessor.Outcome::sale)
                .to(validatedTopic, Produced.with(Serdes.String(), new JsonSerde<>(Sale.class)));

        KStream<String, Rejection> rejected = checked
                .filter((key, outcome) -> outcome.rejection() != null, Named.as("invalidas"))
                .mapValues(SaleValidationProcessor.Outcome::rejection);
        rejected.to(dlqTopic, Produced.with(Serdes.String(), new JsonSerde<>(Rejection.class)));
        rejected.mapValues(RejectionEvent::from, Named.as("evento-rechazo"))
                .to(rejectedTopic, Produced.with(Serdes.String(), new JsonSerde<>(RejectionEvent.class)));

        return builder.build();
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
