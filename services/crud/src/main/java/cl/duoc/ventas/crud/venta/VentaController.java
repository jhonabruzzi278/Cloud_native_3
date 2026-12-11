package cl.duoc.ventas.crud.venta;

import cl.duoc.ventas.crud.web.Cabeceras;
import cl.duoc.ventas.crud.web.Errores;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/ventas")
public class VentaController {

    private static final Set<String> PARAMETROS_PANEL = Set.of("page", "size", "store", "from", "to");
    private static final Set<String> PARAMETROS_PAGINA = Set.of("page", "size");

    public record VentaConHistorial(VentaRepository.Vista venta, List<VentaRepository.Transicion> historial) { }

    private final VentaRepository ventas;

    public VentaController(VentaRepository ventas) {
        this.ventas = ventas;
    }

    /**
     * Panel de ventas: <b>solo</b> {@code PROCESSED}. El estado no se puede elegir: un parámetro desconocido
     * (por ejemplo {@code status}) es 400, no se ignora en silencio.
     */
    @GetMapping("/procesadas")
    public VentaRepository.Pagina<VentaRepository.Vista> procesadas(
            HttpServletRequest request,
            @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) @Size(max = 100) String store,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to) {
        soloParametros(request, PARAMETROS_PANEL);
        if (from != null && to != null && !from.isBefore(to)) {
            throw new Errores.SolicitudInvalida("from debe ser anterior a to");
        }
        return ventas.procesadas(store, from, to, page, size);
    }

    /** Ventas propias, en cualquier estado (vista "mis compras"). */
    @GetMapping
    public VentaRepository.Pagina<VentaRepository.Vista> delCliente(
            HttpServletRequest request,
            @RequestHeader(Cabeceras.CLIENTE) @Pattern(regexp = Cabeceras.PATRON_CLIENTE) String customerId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        soloParametros(request, PARAMETROS_PAGINA);
        return ventas.delCliente(customerId, page, size);
    }

    /** Estado e historial de una venta propia. Si es de otro cliente responde 404: no revela que existe. */
    @GetMapping("/{eventId}")
    public VentaConHistorial una(
            @RequestHeader(Cabeceras.CLIENTE) @Pattern(regexp = Cabeceras.PATRON_CLIENTE) String customerId,
            @PathVariable UUID eventId) {
        VentaRepository.Vista venta = ventas.porEventId(eventId)
                .filter(v -> v.customerId().equals(customerId))
                .orElseThrow(() -> new Errores.NoEncontrado("La venta " + eventId + " no existe"));
        return new VentaConHistorial(venta, ventas.historial(eventId));
    }

    private static void soloParametros(HttpServletRequest request, Set<String> permitidos) {
        for (String nombre : request.getParameterMap().keySet()) {
            if (!permitidos.contains(nombre)) {
                throw new Errores.SolicitudInvalida("Parámetro no permitido: " + nombre
                        + ". Permitidos: " + String.join(", ", permitidos.stream().sorted().toList()));
            }
        }
    }
}
