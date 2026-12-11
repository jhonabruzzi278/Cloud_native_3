package cl.duoc.ventas.crud.venta;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class VentaRepository {

    /** Lo que se guarda al crear la venta en el checkout. */
    public record Nueva(UUID eventId, UUID ordenId, int linea, String customerId, Instant eventTime, String store,
                        String storeFormat, String city, String channel, long productoId, String category,
                        String product, int quantity, int unitPriceClp, long totalClp, String paymentMethod) { }

    /** Venta tal como la ven las consultas. */
    public record Vista(UUID eventId, UUID ordenId, int linea, String customerId, OffsetDateTime eventTime,
                        String store, String storeFormat, String city, String channel, long productoId,
                        String category, String product, int quantity, int unitPriceClp, long totalClp,
                        String paymentMethod, String status, String reason, String stage, Boolean late,
                        OffsetDateTime processedAt, OffsetDateTime createdAt, OffsetDateTime updatedAt) { }

    public record Transicion(String desde, String hacia, String fuente, String reason, String topic,
                             Integer partition, Long offset, OffsetDateTime at) { }

    /** Origen de un cambio de estado, para la auditoría. Nulos si no viene de Kafka. */
    public record Origen(String fuente, String topic, Integer partition, Long offset) {
        public static Origen checkout() {
            return new Origen("CHECKOUT", null, null, null);
        }
    }

    public record Estado(String status, String reason) { }

    public record Pagina<T>(List<T> items, int page, int size, long total) { }

    private static final String COLUMNAS = """
            event_id, orden_id, linea, customer_id, event_time, store, store_format, city, channel, producto_id,
            category, product, quantity, unit_price_clp, total_clp, payment_method, status, reason, stage, late,
            processed_at, created_at, updated_at""";

    private final JdbcClient jdbc;

    public VentaRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insertar(Nueva v) {
        jdbc.sql("""
                        INSERT INTO venta (event_id, orden_id, linea, customer_id, event_time, store, store_format, city,
                                           channel, producto_id, category, product, quantity, unit_price_clp, total_clp,
                                           payment_method)
                        VALUES (:eventId, :ordenId, :linea, :customerId, :eventTime, :store, :storeFormat, :city,
                                :channel, :productoId, :category, :product, :quantity, :unitPriceClp, :totalClp,
                                :paymentMethod)""")
                .param("eventId", v.eventId())
                .param("ordenId", v.ordenId())
                .param("linea", v.linea())
                .param("customerId", v.customerId())
                .param("eventTime", Timestamp.from(v.eventTime()))
                .param("store", v.store())
                .param("storeFormat", v.storeFormat())
                .param("city", v.city())
                .param("channel", v.channel())
                .param("productoId", v.productoId())
                .param("category", v.category())
                .param("product", v.product())
                .param("quantity", v.quantity())
                .param("unitPriceClp", v.unitPriceClp())
                .param("totalClp", v.totalClp())
                .param("paymentMethod", v.paymentMethod())
                .update();
    }

    public void insertarTransicion(UUID eventId, String desde, String hacia, String reason, Origen origen) {
        jdbc.sql("""
                        INSERT INTO venta_transicion (event_id, desde, hacia, fuente, reason, topic, "partition", "offset")
                        VALUES (:eventId, :desde, :hacia, :fuente, :reason, :topic, :partition, :offset)""")
                .param("eventId", eventId)
                .param("desde", desde)
                .param("hacia", hacia)
                .param("fuente", origen.fuente())
                .param("reason", reason)
                .param("topic", origen.topic())
                .param("partition", origen.partition())
                .param("offset", origen.offset())
                .update();
    }

    /** Solo cambia una venta PENDING: devuelve 0 si no existe o ya está en un estado terminal. */
    public int marcarProcesada(UUID eventId, Instant processedAt, boolean late, long totalClp) {
        return jdbc.sql("""
                        UPDATE venta SET status = 'PROCESSED', processed_at = :processedAt, late = :late,
                                         total_clp = :totalClp, reason = NULL, stage = NULL
                        WHERE event_id = :eventId AND status = 'PENDING'""")
                .param("eventId", eventId)
                .param("processedAt", Timestamp.from(processedAt))
                .param("late", late)
                .param("totalClp", totalClp)
                .update();
    }

    /** Solo cambia una venta PENDING: devuelve 0 si no existe o ya está en un estado terminal. */
    public int marcarRechazada(UUID eventId, String reason, String stage) {
        return jdbc.sql("""
                        UPDATE venta SET status = 'REJECTED', reason = :reason, stage = :stage
                        WHERE event_id = :eventId AND status = 'PENDING'""")
                .param("eventId", eventId)
                .param("reason", reason)
                .param("stage", stage)
                .update();
    }

    /**
     * Rechaza por {@code EXPIRADA} las ventas PENDING que se publicaron en Kafka hace más de {@code minutos} y no
     * tienen resultado. Se cuenta desde la publicación, no desde el checkout: una venta que espera en el Outbox
     * porque Kafka está caído no expira (eso lo muestra {@code outbox_pendientes}). Registra la transición en la
     * misma sentencia. {@code SKIP LOCKED}: no espera a un consumidor que está cerrando esa venta.
     */
    public List<UUID> expirar(int minutos, int limite) {
        return jdbc.sql("""
                        WITH candidatas AS (
                            SELECT v.event_id
                            FROM venta v
                            JOIN outbox o ON o.event_id = v.event_id
                            WHERE v.status = 'PENDING'
                              AND o.published_at IS NOT NULL
                              AND o.published_at <= now() - make_interval(mins => :minutos)
                            ORDER BY o.published_at
                            LIMIT :limite
                            FOR UPDATE OF v SKIP LOCKED
                        ), expiradas AS (
                            UPDATE venta v SET status = 'REJECTED', reason = 'EXPIRADA', stage = 'CRUD'
                            FROM candidatas c
                            WHERE v.event_id = c.event_id AND v.status = 'PENDING'
                            RETURNING v.event_id
                        )
                        INSERT INTO venta_transicion (event_id, desde, hacia, fuente, reason)
                        SELECT event_id, 'PENDING', 'REJECTED', 'EXPIRACION', 'EXPIRADA' FROM expiradas
                        RETURNING event_id""")
                .param("minutos", minutos)
                .param("limite", limite)
                .query(UUID.class).list();
    }

    public Optional<Estado> estado(UUID eventId) {
        return jdbc.sql("SELECT status, reason FROM venta WHERE event_id = :eventId")
                .param("eventId", eventId)
                .query(Estado.class).optional();
    }

    public Optional<Vista> porEventId(UUID eventId) {
        return jdbc.sql("SELECT " + COLUMNAS + " FROM venta WHERE event_id = :eventId")
                .param("eventId", eventId)
                .query(Vista.class).optional();
    }

    public List<Vista> porOrden(UUID ordenId) {
        return jdbc.sql("SELECT " + COLUMNAS + " FROM venta WHERE orden_id = :ordenId ORDER BY linea")
                .param("ordenId", ordenId)
                .query(Vista.class).list();
    }

    public List<Transicion> historial(UUID eventId) {
        return jdbc.sql("""
                        SELECT desde, hacia, fuente, reason, topic, "partition", "offset", at
                        FROM venta_transicion WHERE event_id = :eventId ORDER BY id""")
                .param("eventId", eventId)
                .query(Transicion.class).list();
    }

    /** Panel: solo PROCESSED. El estado no es un parámetro: está fijo en la consulta. */
    public Pagina<Vista> procesadas(String store, Instant desde, Instant hasta, int page, int size) {
        String filtro = """
                FROM venta
                WHERE status = 'PROCESSED'
                  AND (CAST(:store AS text) IS NULL OR store = :store)
                  AND (CAST(:desde AS timestamptz) IS NULL OR processed_at >= :desde)
                  AND (CAST(:hasta AS timestamptz) IS NULL OR processed_at < :hasta)""";
        var consulta = jdbc.sql("SELECT " + COLUMNAS + " " + filtro
                        + " ORDER BY processed_at DESC, event_id LIMIT :size OFFSET :offset")
                .param("store", store)
                .param("desde", desde == null ? null : Timestamp.from(desde))
                .param("hasta", hasta == null ? null : Timestamp.from(hasta))
                .param("size", size)
                .param("offset", (long) page * size);
        List<Vista> items = consulta.query(Vista.class).list();
        long total = jdbc.sql("SELECT count(*) " + filtro)
                .param("store", store)
                .param("desde", desde == null ? null : Timestamp.from(desde))
                .param("hasta", hasta == null ? null : Timestamp.from(hasta))
                .query(Long.class).single();
        return new Pagina<>(items, page, size, total);
    }

    /** Ventas propias del cliente, en cualquier estado, las más nuevas primero. */
    public Pagina<Vista> delCliente(String customerId, int page, int size) {
        List<Vista> items = jdbc.sql("SELECT " + COLUMNAS
                        + " FROM venta WHERE customer_id = :customerId ORDER BY created_at DESC, linea"
                        + " LIMIT :size OFFSET :offset")
                .param("customerId", customerId)
                .param("size", size)
                .param("offset", (long) page * size)
                .query(Vista.class).list();
        long total = jdbc.sql("SELECT count(*) FROM venta WHERE customer_id = :customerId")
                .param("customerId", customerId)
                .query(Long.class).single();
        return new Pagina<>(items, page, size, total);
    }
}
