package cl.duoc.ventas.bff.web;

import cl.duoc.ventas.bff.crud.CrudErrores;
import cl.duoc.ventas.bff.seguridad.Cliente;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Errores como {@code application/problem+json} legibles, sin trazas ni nombres internos. Los de validación de
 * Spring (cuerpo, cabeceras, tipos) ya salen como 400 por {@code spring.mvc.problemdetails.enabled}.
 */
@RestControllerAdvice
public class ManejadorErrores {

    @ExceptionHandler(CrudErrores.NoDisponible.class)
    ResponseEntity<ProblemDetail> noDisponible(CrudErrores.NoDisponible e) {
        ProblemDetail problema = problema(HttpStatus.SERVICE_UNAVAILABLE, "Servicio de ventas no disponible",
                "No pudimos completar la operación. Intente de nuevo en unos segundos.");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "5").body(problema);
    }

    @ExceptionHandler(CrudErrores.Rechazo.class)
    ProblemDetail rechazo(CrudErrores.Rechazo e) {
        HttpStatus status = HttpStatus.resolve(e.status());
        if (status == null || !status.is4xxClientError()) {
            status = HttpStatus.BAD_REQUEST;
        }
        return problema(status, titulo(status), e.getMessage());
    }

    @ExceptionHandler(ParametrosPermitidos.NoPermitido.class)
    ProblemDetail parametro(ParametrosPermitidos.NoPermitido e) {
        return problema(HttpStatus.BAD_REQUEST, "Solicitud inválida", e.getMessage());
    }

    @ExceptionHandler(Cliente.SinIdentidad.class)
    ProblemDetail sinIdentidad(Cliente.SinIdentidad e) {
        return problema(HttpStatus.FORBIDDEN, "Sin permiso", e.getMessage());
    }

    private static String titulo(HttpStatus status) {
        return switch (status) {
            case NOT_FOUND -> "No encontrado";
            case UNPROCESSABLE_CONTENT -> "Idempotency-Key reutilizada";
            default -> "Solicitud inválida";
        };
    }

    private static ProblemDetail problema(HttpStatus status, String titulo, String detalle) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(status, detalle);
        problema.setTitle(titulo);
        return problema;
    }
}
