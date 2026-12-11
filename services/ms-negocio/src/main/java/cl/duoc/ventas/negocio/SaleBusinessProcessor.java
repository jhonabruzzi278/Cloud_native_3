package cl.duoc.ventas.negocio;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.streams.processor.api.ContextualFixedKeyProcessor;
import org.apache.kafka.streams.processor.api.FixedKeyProcessorContext;
import org.apache.kafka.streams.processor.api.FixedKeyRecord;
import org.apache.kafka.streams.state.WindowStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;

/**
 * Decisión de negocio del MS procesador 2, en este orden:
 *
 * <ol>
 *   <li><b>Idempotencia por eventId.</b> exactly_once_v2 evita procesar dos veces el mismo offset, pero si el
 *       origen envía dos veces la misma venta Kafka guarda dos offsets distintos. El eventId se recuerda en un
 *       WindowStore persistente (RocksDB + changelog con RF 2) durante la retención configurada; una repetición
 *       va solo a la DLQ (no a ventas-rechazadas: no debe cambiar el estado de la venta original).</li>
 *   <li><b>Reglas de negocio y total final.</b> Recalcula el total (cantidad × precio, en 64 bits) sin fiarse del
 *       declarado por el origen y rechaza montos sobre {@code maxTotalClp}. Un rechazo por regla se registra en la
 *       DLQ y en ventas-rechazadas (REJECTED), y NO se guarda como visto: puede reintentarse si la regla cambia.</li>
 * </ol>
 */
final class SaleBusinessProcessor
        extends ContextualFixedKeyProcessor<String, Sale, SaleBusinessProcessor.Outcome> {
    static final String STORE = "event-ids-vistos";
    static final String AMOUNT_RULE = "MONTO_SOBRE_LIMITE";
    private static final Logger LOG = LoggerFactory.getLogger(SaleBusinessProcessor.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** {@code sale} no nulo = aceptada; si no, {@code rejection} y (salvo duplicado) {@code event}. */
    record Outcome(ProcessedSale sale, Rejection rejection, RejectionEvent event) { }

    private final long retentionMs;
    private final long maxTotalClp;
    private WindowStore<String, String> seen;

    SaleBusinessProcessor(Duration retention, long maxTotalClp) {
        this.retentionMs = retention.toMillis();
        this.maxTotalClp = maxTotalClp;
    }

    @Override
    public void init(FixedKeyProcessorContext<String, Outcome> context) {
        super.init(context);
        seen = context.getStateStore(STORE);
    }

    @Override
    public void process(FixedKeyRecord<String, Sale> record) {
        Sale sale = record.value();
        if (sale == null) {
            return;
        }
        long timestamp = record.timestamp();
        var metadata = context().recordMetadata();
        String here = metadata.map(m -> m.topic() + "-" + m.partition() + "@" + m.offset()).orElse("desconocido");

        String first = null;
        try (var previous = seen.fetch(sale.eventId(), timestamp - retentionMs, timestamp + retentionMs)) {
            if (previous.hasNext()) {
                first = previous.next().value;
            }
        }
        if (first != null) {
            var duplicate = rejection(sale, record.key(), Rejection.DUPLICATE,
                    "eventId " + sale.eventId() + " ya fue contado en " + first);
            LOG.warn("venta duplicada reason={} eventId={} primero={} repetido={} key={}",
                    duplicate.reason(), sale.eventId(), first, here, record.key());
            context().forward(record.withValue(new Outcome(null, duplicate, null)));
            return;
        }

        long finalTotal = (long) sale.quantity() * sale.unitPriceClp();
        if (finalTotal > maxTotalClp) {
            var rejected = rejection(sale, record.key(), AMOUNT_RULE,
                    "total final " + finalTotal + " supera el máximo permitido " + maxTotalClp);
            LOG.warn("venta rechazada por regla reason={} eventId={} total={} maximo={} key={}",
                    rejected.reason(), sale.eventId(), finalTotal, maxTotalClp, record.key());
            context().forward(record.withValue(new Outcome(null, rejected, RejectionEvent.from(sale, rejected))));
            return;
        }

        seen.put(sale.eventId(), here, timestamp);
        context().forward(record.withValue(
                new Outcome(ProcessedSale.of(sale, finalTotal, Instant.now().toString()), null, null)));
    }

    private Rejection rejection(Sale sale, String key, String reason, String detail) {
        var metadata = context().recordMetadata();
        return new Rejection(json(sale), key, metadata.map(m -> m.topic()).orElse(null),
                metadata.map(m -> m.partition()).orElse(null), metadata.map(m -> m.offset()).orElse(null),
                reason, detail, Rejection.STAGE);
    }

    private static String json(Sale sale) {
        try {
            return MAPPER.writeValueAsString(sale);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudo serializar la venta", e);
        }
    }
}
