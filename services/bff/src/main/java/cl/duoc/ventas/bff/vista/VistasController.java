package cl.duoc.ventas.bff.vista;

import cl.duoc.ventas.bff.crud.CrudClient;
import cl.duoc.ventas.bff.crud.CrudDtos;
import cl.duoc.ventas.bff.seguridad.Cliente;
import cl.duoc.ventas.bff.web.ParametrosPermitidos;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Endpoints de vista. La identidad del cliente sale siempre del token ({@link Cliente#id}); ningún endpoint acepta
 * un id de cliente en el cuerpo, la URL ni los parámetros (un parámetro no previsto es 400).
 */
@RestController
@RequestMapping("/bff")
public class VistasController {

    /** Cuerpo del checkout tal como lo arma la SPA. Precios y totales no van: los pone el CRUD. */
    public record CheckoutPedido(
            @NotBlank @Size(max = 64) String tiendaId,
            @NotNull @Pattern(regexp = "débito|crédito|efectivo", message = "debe ser débito, crédito o efectivo")
            String medioPago,
            @NotNull @Size(min = 1, max = 20) List<@NotNull @Valid Item> items) {

        public record Item(@NotNull Long productoId, @NotNull @Min(1) @Max(100) Integer cantidad) { }
    }

    private final CrudClient crud;

    public VistasController(CrudClient crud) {
        this.crud = crud;
    }

    @GetMapping("/catalogo")
    public Vistas.Catalogo catalogo(HttpServletRequest request) {
        ParametrosPermitidos.exigir(request);
        return Vistas.catalogo(crud.tiendas(), crud.productos());
    }

    /**
     * 202 con la orden en {@code PENDING} y {@code Location} para seguirla. Si responde 503, la SPA puede repetir
     * con la <b>misma</b> {@code Idempotency-Key}: si el CRUD alcanzó a registrarla, devuelve la misma orden.
     */
    @PostMapping("/checkout")
    public ResponseEntity<Vistas.Orden> checkout(
            HttpServletRequest request,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") @Pattern(regexp = "[A-Za-z0-9._:-]{8,100}") String idempotencyKey,
            @Valid @RequestBody CheckoutPedido pedido) {
        ParametrosPermitidos.exigir(request);
        CrudDtos.Checkout cuerpo = new CrudDtos.Checkout(pedido.tiendaId(), pedido.medioPago(), pedido.items().stream()
                .map(i -> new CrudDtos.Checkout.Linea(i.productoId(), i.cantidad())).toList());
        CrudDtos.OrdenCreada creada = crud.checkout(Cliente.id(jwt), idempotencyKey, cuerpo);
        Vistas.Orden orden = Vistas.orden(creada.orden(), creada.repetida());
        return ResponseEntity.accepted().location(URI.create(orden.seguimiento())).body(orden);
    }

    @GetMapping("/ordenes/{ordenId}")
    public Vistas.Orden orden(HttpServletRequest request, @AuthenticationPrincipal Jwt jwt,
                              @PathVariable UUID ordenId) {
        ParametrosPermitidos.exigir(request);
        return Vistas.orden(crud.orden(Cliente.id(jwt), ordenId), false);
    }

    @GetMapping("/mis-ventas")
    public Vistas.MisVentas misVentas(HttpServletRequest request, @AuthenticationPrincipal Jwt jwt,
                                      @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int pagina,
                                      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int tamano) {
        ParametrosPermitidos.exigir(request, "pagina", "tamano");
        return Vistas.misVentas(crud.ventasDelCliente(Cliente.id(jwt), pagina, tamano));
    }

    @GetMapping("/mis-ventas/{eventId}")
    public Vistas.VentaDetalle miVenta(HttpServletRequest request, @AuthenticationPrincipal Jwt jwt,
                                       @PathVariable UUID eventId) {
        ParametrosPermitidos.exigir(request);
        return Vistas.detalle(crud.venta(Cliente.id(jwt), eventId));
    }

    /** Panel: solo ventas confirmadas (el CRUD fija el estado; aquí no se puede pedir otro). */
    @GetMapping("/panel/ventas")
    public Vistas.Panel panel(HttpServletRequest request,
                              @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int pagina,
                              @RequestParam(defaultValue = "20") @Min(1) @Max(100) int tamano,
                              @RequestParam(required = false) @Size(max = 100) String tienda,
                              @RequestParam(required = false) Instant desde,
                              @RequestParam(required = false) Instant hasta) {
        ParametrosPermitidos.exigir(request, "pagina", "tamano", "tienda", "desde", "hasta");
        return Vistas.panel(crud.procesadas(pagina, tamano, tienda, desde, hasta));
    }
}
