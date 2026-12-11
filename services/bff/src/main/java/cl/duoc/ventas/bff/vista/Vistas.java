package cl.duoc.ventas.bff.vista;

import cl.duoc.ventas.bff.crud.CrudDtos;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Contrato de vistas del BFF (docs en {@code src/main/resources/openapi-bff.yaml}). No son los DTO del CRUD: nombres
 * en español para la SPA, textos legibles de estado y motivo, el catálogo agrupado por categoría, el detalle de una
 * venta junto a su historial y el panel sin datos del cliente. Totales y estados vienen del CRUD tal cual: aquí no se
 * calculan.
 */
public final class Vistas {

    private Vistas() { }

    // ---------- Catálogo ----------

    public record Catalogo(List<Tienda> tiendas, List<Categoria> categorias) { }

    public record Tienda(String id, String nombre, String formato, String ciudad) { }

    public record Categoria(String nombre, List<Producto> productos) { }

    public record Producto(long id, String nombre, int precioClp) { }

    // ---------- Checkout y orden ----------

    /**
     * @param seguimiento ruta del BFF para consultar el avance (la SPA la consulta cada pocos segundos)
     * @param repetida    {@code true} si fue un reintento con la misma {@code Idempotency-Key}
     */
    public record Orden(UUID ordenId, String estado, String estadoTexto, String tiendaId, String tienda,
                        String medioPago, OffsetDateTime creadaEn, long totalClp, boolean repetida,
                        String seguimiento, List<LineaOrden> lineas) { }

    public record LineaOrden(UUID eventId, String producto, int cantidad, int precioUnitarioClp, long totalClp,
                             String estado, String estadoTexto, String motivo, String motivoTexto) { }

    // ---------- Mis compras ----------

    public record MisVentas(List<Venta> ventas, int pagina, int tamano, long total) { }

    public record Venta(UUID eventId, UUID ordenId, OffsetDateTime creadaEn, String tienda, String producto,
                        int cantidad, long totalClp, String estado, String estadoTexto, String motivo,
                        String motivoTexto, OffsetDateTime procesadaEn) { }

    /** Estado actual e historial en una sola vista. */
    public record VentaDetalle(Venta venta, List<Paso> historial) { }

    public record Paso(OffsetDateTime en, String desde, String hacia, String origen, String motivo) { }

    // ---------- Panel ----------

    /** Solo ventas confirmadas. Sin {@code customerId}: el panel no necesita saber quién compró. */
    public record Panel(List<VentaPanel> ventas, int pagina, int tamano, long total) { }

    public record VentaPanel(UUID eventId, OffsetDateTime procesadaEn, String tienda, String ciudad, String canal,
                             String categoria, String producto, int cantidad, int precioUnitarioClp, long totalClp,
                             boolean tardia) { }

    // ---------- Conversión desde el CRUD ----------

    static Catalogo catalogo(List<CrudDtos.Tienda> tiendas, List<CrudDtos.Producto> productos) {
        Map<String, List<Producto>> porCategoria = new LinkedHashMap<>();
        for (CrudDtos.Producto p : productos) {
            porCategoria.computeIfAbsent(p.categoria(), c -> new java.util.ArrayList<>())
                    .add(new Producto(p.id(), p.nombre(), p.precioClp()));
        }
        return new Catalogo(
                tiendas.stream().map(t -> new Tienda(t.id(), t.nombre(), t.formato(), t.ciudad())).toList(),
                porCategoria.entrySet().stream().map(e -> new Categoria(e.getKey(), List.copyOf(e.getValue()))).toList());
    }

    static Orden orden(CrudDtos.Orden o, boolean repetida) {
        return new Orden(o.ordenId(), o.status(), Textos.estado(o.status()), o.tiendaId(), o.store(),
                o.paymentMethod(), o.createdAt(), o.totalClp(), repetida, "/bff/ordenes/" + o.ordenId(),
                o.ventas().stream().map(l -> new LineaOrden(l.eventId(), l.product(), l.quantity(), l.unitPriceClp(),
                        l.totalClp(), l.status(), Textos.estado(l.status()), l.reason(), Textos.motivo(l.reason())))
                        .toList());
    }

    static Venta venta(CrudDtos.Venta v) {
        return new Venta(v.eventId(), v.ordenId(), v.createdAt(), v.store(), v.product(), v.quantity(), v.totalClp(),
                v.status(), Textos.estado(v.status()), v.reason(), Textos.motivo(v.reason()), v.processedAt());
    }

    static MisVentas misVentas(CrudDtos.PaginaVentas p) {
        return new MisVentas(p.items().stream().map(Vistas::venta).toList(), p.page(), p.size(), p.total());
    }

    static VentaDetalle detalle(CrudDtos.VentaConHistorial v) {
        return new VentaDetalle(venta(v.venta()), v.historial().stream()
                .map(t -> new Paso(t.at(), t.desde(), t.hacia(), Textos.origen(t.fuente()), Textos.motivo(t.reason())))
                .toList());
    }

    static Panel panel(CrudDtos.PaginaVentas p) {
        return new Panel(p.items().stream().map(v -> new VentaPanel(v.eventId(), v.processedAt(), v.store(), v.city(),
                v.channel(), v.category(), v.product(), v.quantity(), v.unitPriceClp(), v.totalClp(),
                Boolean.TRUE.equals(v.late()))).toList(), p.page(), p.size(), p.total());
    }
}
