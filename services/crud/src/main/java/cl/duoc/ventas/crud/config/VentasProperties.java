package cl.duoc.ventas.crud.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuración propia del servicio ({@code ventas.*} en {@code application.yaml}). */
@ConfigurationProperties("ventas")
public record VentasProperties(Topicos topicos, Outbox outbox, Expiracion expiracion) {

    public record Topicos(String raw, String procesadas, String rechazadas) { }

    /**
     * @param intervaloMs  pausa entre lotes cuando todo va bien
     * @param lote         filas por lote (cada lote es una transacción con las filas bloqueadas)
     * @param backoffMaxMs pausa máxima tras fallos seguidos de Kafka (se duplica desde {@code intervaloMs})
     */
    public record Outbox(boolean habilitado, long intervaloMs, int lote, long backoffMaxMs) { }

    /** @param minutos tiempo máximo sin resultado desde que la venta se publicó en Kafka */
    public record Expiracion(boolean habilitada, int minutos, long intervaloMs) { }
}
