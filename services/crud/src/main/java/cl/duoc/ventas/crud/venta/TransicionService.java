package cl.duoc.ventas.crud.venta;

import cl.duoc.ventas.crud.config.Metricas.MotivoIgnorado;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Aplica los resultados del pipeline a la venta. Cada método es una transacción: el cambio de estado y su fila de
 * auditoría se confirman juntos, y solo después el listener deja que se confirme el offset de Kafka.
 *
 * <p>Solo se sale de {@code PENDING}. Un resultado sobre una venta ya terminada no cambia nada y se clasifica
 * para la métrica {@code eventos_ignorados_total{motivo}}.
 */
@Service
public class TransicionService {

    /** {@code motivo} es nulo si se aplicó. */
    public record Resultado(boolean aplicado, MotivoIgnorado motivo, String estadoActual) {
        static Resultado aplicado(String hacia) {
            return new Resultado(true, null, hacia);
        }
    }

    private final VentaRepository ventas;

    public TransicionService(VentaRepository ventas) {
        this.ventas = ventas;
    }

    @Transactional
    public Resultado procesada(UUID eventId, Instant processedAt, boolean late, long totalClp,
                               VentaRepository.Origen origen) {
        if (ventas.marcarProcesada(eventId, processedAt, late, totalClp) == 1) {
            ventas.insertarTransicion(eventId, "PENDING", "PROCESSED", null, origen);
            return Resultado.aplicado("PROCESSED");
        }
        return ignorado(eventId, "PROCESSED");
    }

    @Transactional
    public Resultado rechazada(UUID eventId, String reason, String stage, VentaRepository.Origen origen) {
        if (ventas.marcarRechazada(eventId, reason, stage) == 1) {
            ventas.insertarTransicion(eventId, "PENDING", "REJECTED", reason, origen);
            return Resultado.aplicado("REJECTED");
        }
        return ignorado(eventId, "REJECTED");
    }

    @Transactional
    public List<UUID> expirar(int minutos, int limite) {
        return ventas.expirar(minutos, limite);
    }

    private Resultado ignorado(UUID eventId, String hacia) {
        return ventas.estado(eventId)
                .map(actual -> new Resultado(false, clasificar(actual, hacia), actual.status()))
                .orElse(new Resultado(false, MotivoIgnorado.DESCONOCIDO, null));
    }

    private static MotivoIgnorado clasificar(VentaRepository.Estado actual, String hacia) {
        if ("EXPIRADA".equals(actual.reason())) {
            return MotivoIgnorado.TRAS_EXPIRAR;
        }
        return actual.status().equals(hacia) ? MotivoIgnorado.REPETIDO : MotivoIgnorado.CONTRADICTORIO;
    }
}
