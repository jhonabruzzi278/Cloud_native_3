package cl.duoc.ventas.validador;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;

/**
 * Evento correlacionable de {@code ventas-rechazadas} (contrato v1). Es lo que consume el MS CRUD para pasar la
 * venta de PENDING a REJECTED. No lleva el payload original: ese queda en la DLQ, con la misma
 * referencia tópico-partición-offset.
 *
 * <p>{@code eventId}/{@code correlationId} pueden ser nulos si el mensaje era ilegible (por ejemplo JSON cortado):
 * en ese caso solo existe la evidencia de la DLQ y el CRUD debe expirar la venta PENDING por tiempo.
 */
public record RejectionEvent(int schemaVersion, String eventId, String correlationId, String status, String stage,
                             String reason, String detail, String key, String sourceTopic, Integer sourcePartition,
                             Long sourceOffset, String rejectedAt) {

    private static final ObjectMapper LENIENT = new ObjectMapper();

    static RejectionEvent from(Rejection rejection) {
        String eventId = extractEventId(rejection.originalValue());
        return new RejectionEvent(1, eventId, eventId, "REJECTED", rejection.stage(), rejection.reason(),
                rejection.detail(), rejection.key(), rejection.sourceTopic(), rejection.sourcePartition(),
                rejection.sourceOffset(), Instant.now().toString());
    }

    /** Lectura tolerante: intenta recuperar el eventId aunque el mensaje no cumpla el esquema completo. */
    static String extractEventId(String originalValue) {
        try {
            JsonNode id = LENIENT.readTree(originalValue).get("eventId");
            return id != null && id.isTextual() && !id.textValue().isBlank() ? id.textValue().trim() : null;
        } catch (Exception e) {
            return null;
        }
    }
}
