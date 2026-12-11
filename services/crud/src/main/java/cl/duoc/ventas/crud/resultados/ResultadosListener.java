package cl.duoc.ventas.crud.resultados;

import cl.duoc.ventas.crud.config.Metricas;
import cl.duoc.ventas.crud.config.Metricas.MotivoIgnorado;
import cl.duoc.ventas.crud.venta.TransicionService;
import cl.duoc.ventas.crud.venta.VentaRepository;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;

/**
 * Consume los resultados del pipeline y cierra la venta. Lectura {@code read_committed} (los procesadores escriben
 * con {@code exactly_once_v2}) y confirmación del offset por registro, después de que {@link TransicionService}
 * confirma en PostgreSQL. Si PostgreSQL falla, la excepción sale del método, el offset no se confirma y el
 * {@code DefaultErrorHandler} reintenta.
 *
 * <p>Un mensaje que nunca podrá aplicarse (ilegible, venta desconocida, venta ya terminada) se registra con WARN y
 * métrica y se deja pasar: reintentarlo bloquearía la partición para siempre.
 */
@Component
public class ResultadosListener {

    private static final Logger LOG = LoggerFactory.getLogger(ResultadosListener.class);
    private static final Set<String> ETAPAS = Set.of("VALIDACION", "NEGOCIO");
    private static final String FUENTE_PROCESADAS = "ventas-procesadas";
    private static final String FUENTE_RECHAZADAS = "ventas-rechazadas";

    /** Campos de {@code ProcessedSale} v1 que usa el CRUD. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ProcessedSale(String eventId, String status, String processedAt, Long totalClp, Boolean late) { }

    /** Campos de {@code RejectionEvent} v1 que usa el CRUD. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record RejectionEvent(String eventId, String stage, String reason, String detail, String sourceTopic,
                          Integer sourcePartition, Long sourceOffset) { }

    private final TransicionService transiciones;
    private final Metricas metricas;
    private final JsonMapper json;

    public ResultadosListener(TransicionService transiciones, Metricas metricas, JsonMapper json) {
        this.transiciones = transiciones;
        this.metricas = metricas;
        this.json = json;
    }

    // idIsGroup = false: sin esto Spring usa el id como group.id e ignora GROUP_ID (spring.kafka.consumer.group-id).
    @KafkaListener(id = "crud-procesadas", idIsGroup = false, topics = "${ventas.topicos.procesadas}")
    public void procesada(ConsumerRecord<String, String> registro) {
        ProcessedSale msg = leer(registro, ProcessedSale.class);
        UUID eventId = msg == null ? null : uuid(msg.eventId());
        Instant processedAt = msg == null ? null : instante(msg.processedAt());
        if (eventId == null || !"PROCESSED".equals(msg.status()) || processedAt == null || msg.totalClp() == null
                || msg.totalClp() <= 0) {
            ilegible(registro, "ProcessedSale sin eventId, status, processedAt o totalClp válidos");
            return;
        }
        MDC.put("eventId", eventId.toString());
        try {
            var resultado = transiciones.procesada(eventId, processedAt, Boolean.TRUE.equals(msg.late()),
                    msg.totalClp(), origen(registro, FUENTE_PROCESADAS));
            registrar(resultado, registro, "PROCESSED");
        } finally {
            MDC.remove("eventId");
        }
    }

    @KafkaListener(id = "crud-rechazadas", idIsGroup = false, topics = "${ventas.topicos.rechazadas}")
    public void rechazada(ConsumerRecord<String, String> registro) {
        RejectionEvent msg = leer(registro, RejectionEvent.class);
        if (msg == null || !ETAPAS.contains(msg.stage())) {
            ilegible(registro, "RejectionEvent ilegible o con stage desconocido");
            return;
        }
        if (msg.eventId() == null) {
            // El mensaje original era ilegible (JSON cortado): no hay a qué venta asociarlo. Esa venta expira por
            // tiempo; la evidencia completa está en la DLQ con el mismo topic/partition/offset.
            metricas.rechazoSinEventId();
            LOG.warn("rechazo sin eventId reason={} origen={}/{}/{}", msg.reason(), msg.sourceTopic(),
                    msg.sourcePartition(), msg.sourceOffset());
            return;
        }
        UUID eventId = uuid(msg.eventId());
        if (eventId == null) {
            ilegible(registro, "RejectionEvent con eventId que no es UUID");
            return;
        }
        String reason = msg.reason() == null || msg.reason().isBlank() ? "SIN_MOTIVO" : msg.reason();
        MDC.put("eventId", eventId.toString());
        try {
            var resultado = transiciones.rechazada(eventId, reason, msg.stage(), origen(registro, FUENTE_RECHAZADAS));
            registrar(resultado, registro, "REJECTED");
        } finally {
            MDC.remove("eventId");
        }
    }

    private void registrar(TransicionService.Resultado resultado, ConsumerRecord<String, String> registro,
                           String hacia) {
        if (resultado.aplicado()) {
            metricas.transicion(hacia);
            LOG.info("venta {} desde {}/{}/{}", hacia, registro.topic(), registro.partition(), registro.offset());
        } else {
            metricas.ignorado(resultado.motivo());
            LOG.warn("resultado ignorado motivo={} estadoActual={} resultado={} origen={}/{}/{}", resultado.motivo(),
                    resultado.estadoActual(), hacia, registro.topic(), registro.partition(), registro.offset());
        }
    }

    private <T> T leer(ConsumerRecord<String, String> registro, Class<T> tipo) {
        if (registro.value() == null) {
            return null;
        }
        try {
            return json.readValue(registro.value(), tipo);
        } catch (JacksonException e) {
            return null;
        }
    }

    private void ilegible(ConsumerRecord<String, String> registro, String detalle) {
        metricas.ignorado(MotivoIgnorado.ILEGIBLE);
        LOG.warn("resultado ilegible {} origen={}/{}/{}", detalle, registro.topic(), registro.partition(),
                registro.offset());
    }

    /** {@code fuente} es el nombre lógico (CHECK de BD); {@code topic} el tópico real, que se puede configurar. */
    private static VentaRepository.Origen origen(ConsumerRecord<String, String> registro, String fuente) {
        return new VentaRepository.Origen(fuente, registro.topic(), registro.partition(), registro.offset());
    }

    private static UUID uuid(String valor) {
        try {
            return valor == null ? null : UUID.fromString(valor);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Instant instante(String valor) {
        try {
            return valor == null ? null : Instant.parse(valor);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
