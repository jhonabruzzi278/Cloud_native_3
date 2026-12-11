package cl.duoc.ventas.crud.orden;

import cl.duoc.ventas.crud.venta.VentaRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Una orden con sus ventas (una por línea del carrito). {@code status} resume el de sus ventas:
 * {@code PENDING} si alguna sigue pendiente; si no, {@code PROCESSED} o {@code REJECTED} si todas terminaron igual,
 * o {@code PARTIAL} si hay de ambos.
 */
public record OrdenRespuesta(UUID ordenId, String tiendaId, String store, String channel, String paymentMethod,
                             OffsetDateTime createdAt, long totalClp, String status, List<Linea> ventas) {

    public record Linea(UUID eventId, int linea, long productoId, String product, int quantity, int unitPriceClp,
                        long totalClp, String status, String reason, String stage) {

        static Linea de(VentaRepository.Vista v) {
            return new Linea(v.eventId(), v.linea(), v.productoId(), v.product(), v.quantity(), v.unitPriceClp(),
                    v.totalClp(), v.status(), v.reason(), v.stage());
        }
    }

    static OrdenRespuesta de(OrdenRepository.Fila orden, List<VentaRepository.Vista> ventas) {
        List<Linea> lineas = ventas.stream().map(Linea::de).toList();
        long total = lineas.stream().mapToLong(Linea::totalClp).sum();
        String store = ventas.isEmpty() ? null : ventas.getFirst().store();
        return new OrdenRespuesta(orden.id(), orden.tiendaId(), store, orden.channel(), orden.paymentMethod(),
                orden.createdAt(), total, resumen(lineas), lineas);
    }

    static String resumen(List<Linea> lineas) {
        if (lineas.stream().anyMatch(l -> "PENDING".equals(l.status()))) {
            return "PENDING";
        }
        boolean procesadas = lineas.stream().anyMatch(l -> "PROCESSED".equals(l.status()));
        boolean rechazadas = lineas.stream().anyMatch(l -> "REJECTED".equals(l.status()));
        if (procesadas && rechazadas) {
            return "PARTIAL";
        }
        return procesadas ? "PROCESSED" : "REJECTED";
    }
}
