package cl.duoc.ventas.crud.orden;

import cl.duoc.ventas.crud.catalogo.CatalogoRepository;
import cl.duoc.ventas.crud.config.VentasProperties;
import cl.duoc.ventas.crud.outbox.OutboxRepository;
import cl.duoc.ventas.crud.outbox.SaleV1;
import cl.duoc.ventas.crud.venta.VentaRepository;
import cl.duoc.ventas.crud.web.Errores;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Checkout del carrito. Todo ocurre en <b>una</b> transacción de PostgreSQL: la orden, una venta {@code PENDING}
 * por línea, su transición de auditoría y su fila Outbox. Si algo falla no queda nada escrito; si todo sale bien, el
 * publicador del Outbox lleva cada venta a {@code ventas-raw}. Este servicio nunca habla con Kafka.
 */
@Service
public class CheckoutService {

    private static final Logger LOG = LoggerFactory.getLogger(CheckoutService.class);

    /** @param nueva {@code false} si fue un reintento con la misma {@code Idempotency-Key} */
    public record Resultado(OrdenRespuesta orden, boolean nueva) { }

    private final CatalogoRepository catalogo;
    private final OrdenRepository ordenes;
    private final VentaRepository ventas;
    private final OutboxRepository outbox;
    private final JsonMapper json;
    private final String topicoRaw;

    public CheckoutService(CatalogoRepository catalogo, OrdenRepository ordenes, VentaRepository ventas,
                           OutboxRepository outbox, JsonMapper json, VentasProperties props) {
        this.catalogo = catalogo;
        this.ordenes = ordenes;
        this.ventas = ventas;
        this.outbox = outbox;
        this.json = json;
        this.topicoRaw = props.topicos().raw();
    }

    @Transactional
    public Resultado checkout(String customerId, String idempotencyKey, CheckoutRequest pedido) {
        String hash = huella(pedido);
        var previa = ordenes.porIdempotencia(customerId, idempotencyKey);
        if (previa.isPresent()) {
            return repetida(previa.get(), hash);
        }

        CatalogoRepository.Tienda tienda = catalogo.tiendaActiva(pedido.tiendaId())
                .orElseThrow(() -> new Errores.NoEncontrado("La tienda " + pedido.tiendaId() + " no existe o no está activa"));
        Map<Long, CatalogoRepository.Producto> productos = catalogo.productosActivos(
                pedido.items().stream().map(CheckoutRequest.Linea::productoId).collect(Collectors.toSet()));
        for (CheckoutRequest.Linea linea : pedido.items()) {
            if (!productos.containsKey(linea.productoId())) {
                throw new Errores.NoEncontrado("El producto " + linea.productoId() + " no existe o no está activo");
            }
        }

        UUID ordenId = UUID.randomUUID();
        int insertada = ordenes.insertarSiNoExiste(ordenId, customerId, tienda.id(), tienda.canal(),
                pedido.paymentMethod(), idempotencyKey, hash);
        if (insertada == 0) {
            // Otra petición con la misma clave ganó la carrera y ya confirmó: es un reintento.
            return repetida(ordenes.porIdempotencia(customerId, idempotencyKey).orElseThrow(), hash);
        }

        Instant eventTime = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        int numero = 0;
        for (CheckoutRequest.Linea linea : pedido.items()) {
            numero++;
            CatalogoRepository.Producto producto = productos.get(linea.productoId());
            // Precio autoritativo del catálogo. Con quantity <= 100 y precio <= 20 000 000 cabe en 32 bits (CHECK de BD).
            long total = (long) linea.quantity() * producto.precioClp();
            UUID eventId = UUID.randomUUID();
            SaleV1 sale = new SaleV1(eventId.toString(), eventTime.toString(), tienda.nombre(), tienda.formato(),
                    tienda.ciudad(), tienda.canal(), producto.categoria(), producto.nombre(), linea.quantity(),
                    producto.precioClp(), Math.toIntExact(total), customerId, pedido.paymentMethod());

            ventas.insertar(new VentaRepository.Nueva(eventId, ordenId, numero, customerId, eventTime, tienda.nombre(),
                    tienda.formato(), tienda.ciudad(), tienda.canal(), producto.id(), producto.categoria(),
                    producto.nombre(), linea.quantity(), producto.precioClp(), total, pedido.paymentMethod()));
            ventas.insertarTransicion(eventId, null, "PENDING", null, VentaRepository.Origen.checkout());
            // Clave = customerId: es lo que exige ms-validador y lo que pone los reenvíos en la misma partición.
            outbox.insertar(eventId, topicoRaw, customerId, json.writeValueAsString(sale));

            MDC.put("eventId", eventId.toString());
            LOG.info("venta creada PENDING ordenId={} linea={} producto={} quantity={} totalClp={}",
                    ordenId, numero, producto.id(), linea.quantity(), total);
            MDC.remove("eventId");
        }

        OrdenRepository.Fila orden = ordenes.porId(ordenId).orElseThrow();
        return new Resultado(OrdenRespuesta.de(orden, ventas.porOrden(ordenId)), true);
    }

    private Resultado repetida(OrdenRepository.Fila orden, String hash) {
        if (!orden.requestHash().equals(hash)) {
            throw new Errores.IdempotenciaConflicto(
                    "Esta Idempotency-Key ya se usó con otro carrito. Use una clave nueva para una compra distinta.");
        }
        LOG.info("checkout repetido con la misma Idempotency-Key ordenId={}", orden.id());
        return new Resultado(OrdenRespuesta.de(orden, ventas.porOrden(orden.id())), false);
    }

    /** Huella del contenido que importa del carrito (sin campos ignorados como precios del cliente). */
    static String huella(CheckoutRequest pedido) {
        String canonico = pedido.tiendaId() + "|" + pedido.paymentMethod() + "|" + pedido.items().stream()
                .map(l -> l.productoId() + "x" + l.quantity())
                .collect(Collectors.joining(","));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonico.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
