package cl.duoc.ventas.validador;

/**
 * Evidencia para la DLQ ({@code ventas-raw-dlq}): conserva el valor original tal como llegó, su origen exacto
 * (tópico, partición y offset) y el motivo, para poder inspeccionarlo y reinyectarlo corregido.
 */
public record Rejection(String originalValue, String key, String sourceTopic, Integer sourcePartition,
                        Long sourceOffset, String reason, String detail, String stage) {
    static final String STAGE = "VALIDACION";
}
