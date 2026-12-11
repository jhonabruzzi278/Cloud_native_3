package cl.duoc.ventas.bff.crud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Lo que el BFF lee y envía al MS CRUD ({@code services/crud}). Son copias propias con solo los campos que usa:
 * el BFF y el CRUD se despliegan por separado y no comparten librería. Los campos que el CRUD agregue se ignoran.
 */
public final class CrudDtos {

    private CrudDtos() { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Producto(long id, String nombre, String categoria, int precioClp) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Tienda(String id, String nombre, String formato, String ciudad) { }

    /** Cuerpo de {@code POST /api/ordenes}. */
    public record Checkout(String tiendaId, String paymentMethod, List<Linea> items) {
        public record Linea(long productoId, int quantity) { }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Orden(UUID ordenId, String tiendaId, String store, String channel, String paymentMethod,
                        OffsetDateTime createdAt, long totalClp, String status, List<LineaOrden> ventas) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LineaOrden(UUID eventId, int linea, long productoId, String product, int quantity,
                             int unitPriceClp, long totalClp, String status, String reason, String stage) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Venta(UUID eventId, UUID ordenId, int linea, String customerId, String store, String city,
                        String channel, String category, String product, int quantity, int unitPriceClp,
                        long totalClp, String paymentMethod, String status, String reason, String stage,
                        Boolean late, OffsetDateTime processedAt, OffsetDateTime createdAt) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PaginaVentas(List<Venta> items, int page, int size, long total) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Transicion(String desde, String hacia, String fuente, String reason, OffsetDateTime at) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record VentaConHistorial(Venta venta, List<Transicion> historial) { }

    /** Respuesta del checkout con la cabecera {@code Idempotent-Replayed} del CRUD. */
    public record OrdenCreada(Orden orden, boolean repetida) { }
}
