package cl.duoc.ventas.crud.venta;

import cl.duoc.ventas.crud.config.Metricas;
import cl.duoc.ventas.crud.config.VentasProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Cierra como {@code REJECTED}/{@code EXPIRADA} las ventas sin resultado del pipeline tras
 * {@code VENTA_EXPIRA_MIN} minutos desde su publicación. Cubre los mensajes ilegibles que el validador rechaza sin
 * {@code eventId}. Límite conocido: si el resultado llega después, se ignora y suma
 * {@code resultado_tras_expirar_total} (por eso el plazo es holgado).
 */
@Component
@ConditionalOnProperty(name = "ventas.expiracion.habilitada", havingValue = "true", matchIfMissing = true)
public class ExpiracionScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(ExpiracionScheduler.class);
    private static final int LOTE = 500;

    private final TransicionService transiciones;
    private final Metricas metricas;
    private final int minutos;

    public ExpiracionScheduler(TransicionService transiciones, Metricas metricas, VentasProperties props) {
        this.transiciones = transiciones;
        this.metricas = metricas;
        this.minutos = props.expiracion().minutos();
    }

    @Scheduled(fixedDelayString = "${ventas.expiracion.intervalo-ms}", initialDelayString = "${ventas.expiracion.intervalo-ms}")
    void tick() {
        try {
            List<UUID> expiradas;
            do {
                expiradas = transiciones.expirar(minutos, LOTE);
                expiradas.forEach(id -> metricas.transicion("REJECTED"));
                if (!expiradas.isEmpty()) {
                    LOG.warn("ventas expiradas sin resultado del pipeline tras {} min: {}", minutos, expiradas);
                }
            } while (expiradas.size() == LOTE);
        } catch (RuntimeException e) {
            LOG.warn("expiración no se pudo ejecutar: {}", e.getMessage());
        }
    }
}
