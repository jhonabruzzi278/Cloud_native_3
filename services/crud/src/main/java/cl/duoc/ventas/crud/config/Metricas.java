package cl.duoc.ventas.crud.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Métricas de negocio del CRUD, expuestas en {@code /actuator/prometheus}. Los nombres con punto se exportan con
 * guion bajo y los contadores con sufijo {@code _total} ({@code ventas.creadas} → {@code ventas_creadas_total}).
 */
@Component
public class Metricas {

    /** Motivos por los que un resultado del pipeline no cambia ninguna venta. */
    public enum MotivoIgnorado { REPETIDO, CONTRADICTORIO, DESCONOCIDO, ILEGIBLE, TRAS_EXPIRAR }

    private final MeterRegistry registry;
    private final AtomicLong outboxPendientes = new AtomicLong();
    private final Counter ventasCreadas;
    private final Counter outboxPublicados;
    private final Counter outboxFallos;
    private final Counter rechazosSinEventId;
    private final Counter resultadoTrasExpirar;

    public Metricas(MeterRegistry registry) {
        this.registry = registry;
        Gauge.builder("outbox.pendientes", outboxPendientes, AtomicLong::get)
                .description("Filas del Outbox que aún no tienen ack de Kafka")
                .register(registry);
        ventasCreadas = Counter.builder("ventas.creadas").description("Ventas creadas en PENDING").register(registry);
        outboxPublicados = Counter.builder("outbox.publicados").description("Filas del Outbox con ack de Kafka")
                .register(registry);
        outboxFallos = Counter.builder("outbox.fallos").description("Envíos del Outbox fallidos (se reintentan)")
                .register(registry);
        rechazosSinEventId = Counter.builder("rechazos.sin.eventid")
                .description("Rechazos de mensajes ilegibles: no se pueden correlacionar; la venta expira por tiempo")
                .register(registry);
        resultadoTrasExpirar = Counter.builder("resultado.tras.expirar")
                .description("Resultados del pipeline que llegaron después de expirar la venta").register(registry);
        // Series en cero desde el arranque para que los paneles no muestren "sin datos".
        List.of("PENDING", "PROCESSED", "REJECTED").forEach(this::transicionContador);
        for (MotivoIgnorado motivo : MotivoIgnorado.values()) {
            ignoradoContador(motivo);
        }
    }

    public void ventasCreadas(int cantidad) {
        ventasCreadas.increment(cantidad);
    }

    public void outboxPendientes(long valor) {
        outboxPendientes.set(valor);
    }

    public void outboxPublicado() {
        outboxPublicados.increment();
    }

    public void outboxFallo() {
        outboxFallos.increment();
    }

    public void transicion(String hacia) {
        transicionContador(hacia).increment();
    }

    public void ignorado(MotivoIgnorado motivo) {
        ignoradoContador(motivo).increment();
        if (motivo == MotivoIgnorado.TRAS_EXPIRAR) {
            resultadoTrasExpirar.increment();
        }
    }

    public void rechazoSinEventId() {
        rechazosSinEventId.increment();
    }

    private Counter transicionContador(String hacia) {
        return Counter.builder("ventas.transicion").tag("hacia", hacia)
                .description("Cambios de estado de ventas").register(registry);
    }

    private Counter ignoradoContador(MotivoIgnorado motivo) {
        return Counter.builder("eventos.ignorados").tag("motivo", motivo.name())
                .description("Resultados del pipeline que no cambiaron ninguna venta").register(registry);
    }
}
