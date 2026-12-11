package cl.duoc.ventas.negocio;

import java.time.Instant;

/**
 * Evento de {@code ventas-rechazadas} (contrato v1, el mismo que publica el MS 1) para ventas rechazadas por una
 * regla de negocio. Los duplicados NO generan este evento: repetir un eventId no puede cambiar el estado de una
 * venta que ya quedó PROCESSED, así que solo dejan evidencia en la DLQ.
 */
public record RejectionEvent(int schemaVersion, String eventId, String correlationId, String status, String stage,
                             String reason, String detail, String key, String sourceTopic, Integer sourcePartition,
                             Long sourceOffset, String rejectedAt) {

    static RejectionEvent from(Sale sale, Rejection rejection) {
        return new RejectionEvent(1, sale.eventId(), sale.eventId(), "REJECTED", rejection.stage(),
                rejection.reason(), rejection.detail(), rejection.key(), rejection.sourceTopic(),
                rejection.sourcePartition(), rejection.sourceOffset(), Instant.now().toString());
    }
}
