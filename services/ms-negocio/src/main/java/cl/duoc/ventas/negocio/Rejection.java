package cl.duoc.ventas.negocio;

/**
 * Evidencia para la DLQ ({@code ventas-raw-dlq}), mismo formato que publica el MS 1 pero con
 * {@code stage = NEGOCIO}. Aquí caen los duplicados (EVENTO_DUPLICADO) y las ventas rechazadas por regla.
 */
public record Rejection(String originalValue, String key, String sourceTopic, Integer sourcePartition,
                        Long sourceOffset, String reason, String detail, String stage) {
    static final String STAGE = "NEGOCIO";
    static final String DUPLICATE = "EVENTO_DUPLICADO";
}
