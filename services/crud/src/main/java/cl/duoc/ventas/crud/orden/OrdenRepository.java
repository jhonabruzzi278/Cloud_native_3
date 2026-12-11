package cl.duoc.ventas.crud.orden;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
public class OrdenRepository {

    public record Fila(UUID id, String customerId, String tiendaId, String channel, String paymentMethod,
                       String requestHash, OffsetDateTime createdAt) { }

    private static final String COLUMNAS = "id, customer_id, tienda_id, channel, payment_method, request_hash, created_at";

    private final JdbcClient jdbc;

    public OrdenRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Inserta la orden o no hace nada si el cliente ya usó esa {@code Idempotency-Key}. Con dos peticiones
     * simultáneas, la segunda espera el índice único y luego no inserta. Devuelve 1 si la insertó.
     */
    public int insertarSiNoExiste(UUID id, String customerId, String tiendaId, String channel, String paymentMethod,
                                  String idempotencyKey, String requestHash) {
        return jdbc.sql("""
                        INSERT INTO orden (id, customer_id, tienda_id, channel, payment_method, idempotency_key, request_hash)
                        VALUES (:id, :customerId, :tiendaId, :channel, :paymentMethod, :key, :hash)
                        ON CONFLICT ON CONSTRAINT orden_idempotencia DO NOTHING""")
                .param("id", id)
                .param("customerId", customerId)
                .param("tiendaId", tiendaId)
                .param("channel", channel)
                .param("paymentMethod", paymentMethod)
                .param("key", idempotencyKey)
                .param("hash", requestHash)
                .update();
    }

    public Optional<Fila> porIdempotencia(String customerId, String idempotencyKey) {
        return jdbc.sql("SELECT " + COLUMNAS + " FROM orden WHERE customer_id = :customerId AND idempotency_key = :key")
                .param("customerId", customerId)
                .param("key", idempotencyKey)
                .query(Fila.class).optional();
    }

    public Optional<Fila> porId(UUID id) {
        return jdbc.sql("SELECT " + COLUMNAS + " FROM orden WHERE id = :id")
                .param("id", id)
                .query(Fila.class).optional();
    }
}
