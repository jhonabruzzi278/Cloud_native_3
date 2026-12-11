package cl.duoc.ventas.crud.outbox;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public class OutboxRepository {

    public record Fila(long id, UUID eventId, String topic, String key, String payload) { }

    private final JdbcClient jdbc;

    public OutboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Se llama dentro de la transacción del checkout: la fila existe si y solo si la venta existe. */
    public void insertar(UUID eventId, String topic, String key, String payloadJson) {
        jdbc.sql("INSERT INTO outbox (event_id, topic, key, payload) VALUES (:eventId, :topic, :key, CAST(:payload AS jsonb))")
                .param("eventId", eventId)
                .param("topic", topic)
                .param("key", key)
                .param("payload", payloadJson)
                .update();
    }

    /**
     * Bloquea hasta {@code limite} filas pendientes, en orden de creación, hasta que termine la transacción.
     * {@code SKIP LOCKED}: otra instancia del publicador salta las filas bloqueadas y toma las siguientes, así que
     * dos instancias nunca envían la misma fila a la vez.
     */
    public List<Fila> bloquearPendientes(int limite) {
        return jdbc.sql("""
                        SELECT id, event_id, topic, key, payload::text AS payload
                        FROM outbox
                        WHERE published_at IS NULL
                        ORDER BY id
                        LIMIT :limite
                        FOR UPDATE SKIP LOCKED""")
                .param("limite", limite)
                .query(Fila.class).list();
    }

    public void marcarPublicada(long id) {
        jdbc.sql("UPDATE outbox SET published_at = now(), attempts = attempts + 1, last_error = NULL WHERE id = :id")
                .param("id", id).update();
    }

    public void registrarFallo(long id, String error) {
        jdbc.sql("UPDATE outbox SET attempts = attempts + 1, last_error = :error WHERE id = :id")
                .param("id", id)
                .param("error", error == null ? "desconocido" : error.substring(0, Math.min(error.length(), 500)))
                .update();
    }

    public long contarPendientes() {
        return jdbc.sql("SELECT count(*) FROM outbox WHERE published_at IS NULL").query(Long.class).single();
    }
}
