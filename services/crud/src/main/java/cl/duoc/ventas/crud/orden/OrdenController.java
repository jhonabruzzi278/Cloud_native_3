package cl.duoc.ventas.crud.orden;

import cl.duoc.ventas.crud.config.Metricas;
import cl.duoc.ventas.crud.venta.VentaRepository;
import cl.duoc.ventas.crud.web.Errores;
import cl.duoc.ventas.crud.web.Cabeceras;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

/**
 * Órdenes del cliente. Este servicio no es público: solo lo alcanza el BFF por la red interna, y el BFF pone en
 * {@code X-Customer-Id} el {@code oid} del access token ya verificado.
 */
@RestController
@RequestMapping("/api/ordenes")
public class OrdenController {

    private final CheckoutService checkout;
    private final OrdenRepository ordenes;
    private final VentaRepository ventas;
    private final Metricas metricas;

    public OrdenController(CheckoutService checkout, OrdenRepository ordenes, VentaRepository ventas,
                           Metricas metricas) {
        this.checkout = checkout;
        this.ordenes = ordenes;
        this.ventas = ventas;
        this.metricas = metricas;
    }

    /**
     * 202: la compra quedó registrada en {@code PENDING}; el resultado llega después (consultar la orden). Un
     * reintento con la misma {@code Idempotency-Key} devuelve la misma orden con {@code Idempotent-Replayed: true}.
     */
    @PostMapping
    public ResponseEntity<OrdenRespuesta> crear(
            @RequestHeader(Cabeceras.CLIENTE) @Pattern(regexp = Cabeceras.PATRON_CLIENTE) String customerId,
            @RequestHeader(Cabeceras.IDEMPOTENCIA) @Pattern(regexp = Cabeceras.PATRON_IDEMPOTENCIA) String idempotencyKey,
            @Valid @RequestBody CheckoutRequest pedido) {
        CheckoutService.Resultado resultado = checkout.checkout(customerId, idempotencyKey, pedido);
        if (resultado.nueva()) {
            metricas.ventasCreadas(resultado.orden().ventas().size());
            resultado.orden().ventas().forEach(v -> metricas.transicion("PENDING"));
        }
        return ResponseEntity.accepted()
                .location(URI.create("/api/ordenes/" + resultado.orden().ordenId()))
                .header("Idempotent-Replayed", Boolean.toString(!resultado.nueva()))
                .body(resultado.orden());
    }

    @GetMapping("/{ordenId}")
    public OrdenRespuesta obtener(
            @RequestHeader(Cabeceras.CLIENTE) @Pattern(regexp = Cabeceras.PATRON_CLIENTE) String customerId,
            @PathVariable UUID ordenId) {
        OrdenRepository.Fila orden = ordenes.porId(ordenId)
                .filter(o -> o.customerId().equals(customerId))
                .orElseThrow(() -> new Errores.NoEncontrado("La orden " + ordenId + " no existe"));
        return OrdenRespuesta.de(orden, ventas.porOrden(ordenId));
    }
}
