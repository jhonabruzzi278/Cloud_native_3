package cl.duoc.ventas.crud.outbox;

import cl.duoc.ventas.crud.config.VentasProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Corre el publicador cada {@code ventas.outbox.intervalo-ms}. Si un lote trae fallos (Kafka caído), espera el
 * doble antes del siguiente intento, hasta {@code backoff-max-ms}; el primer lote sin fallos vuelve al ritmo normal.
 * Mientras tanto el checkout sigue aceptando ventas: quedan en el Outbox y el gauge {@code outbox_pendientes} sube.
 */
@Component
@ConditionalOnProperty(name = "ventas.outbox.habilitado", havingValue = "true", matchIfMissing = true)
public class OutboxScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(OutboxScheduler.class);

    private final OutboxPublicador publicador;
    private final long intervaloMs;
    private final long backoffMaxMs;
    private long esperaMs;
    private long proximoIntento;

    public OutboxScheduler(OutboxPublicador publicador, VentasProperties props) {
        this.publicador = publicador;
        this.intervaloMs = props.outbox().intervaloMs();
        this.backoffMaxMs = props.outbox().backoffMaxMs();
        this.esperaMs = intervaloMs;
    }

    @Scheduled(fixedDelayString = "${ventas.outbox.intervalo-ms}")
    void tick() {
        long ahora = System.currentTimeMillis();
        if (ahora < proximoIntento) {
            return;
        }
        try {
            OutboxPublicador.Resultado resultado;
            do {
                resultado = publicador.publicarLote();
            } while (resultado.fallidas() == 0 && resultado.publicadas() > 0);  // vacía el atraso sin esperar
            if (resultado.fallidas() > 0) {
                esperar();
            } else {
                esperaMs = intervaloMs;
            }
        } catch (RuntimeException e) {
            LOG.warn("lote del outbox no se pudo procesar: {}", e.getMessage());
            esperar();
        }
    }

    private void esperar() {
        esperaMs = Math.min(esperaMs * 2, backoffMaxMs);
        proximoIntento = System.currentTimeMillis() + esperaMs;
        LOG.warn("outbox en espera {} ms antes del próximo intento", esperaMs);
    }
}
