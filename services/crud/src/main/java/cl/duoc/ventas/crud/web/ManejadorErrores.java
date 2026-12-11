package cl.duoc.ventas.crud.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Errores propios como {@code application/problem+json}. Los de Spring (validación, cabecera faltante, JSON mal
 * formado, tipo de parámetro) ya salen como 400 por {@code spring.mvc.problemdetails.enabled}. Nunca se devuelve la
 * traza de la excepción.
 */
@RestControllerAdvice
public class ManejadorErrores {

    private static final Logger LOG = LoggerFactory.getLogger(ManejadorErrores.class);

    @ExceptionHandler(Errores.NoEncontrado.class)
    ProblemDetail noEncontrado(Errores.NoEncontrado e) {
        return problema(HttpStatus.NOT_FOUND, "No encontrado", e.getMessage());
    }

    @ExceptionHandler(Errores.SolicitudInvalida.class)
    ProblemDetail invalida(Errores.SolicitudInvalida e) {
        return problema(HttpStatus.BAD_REQUEST, "Solicitud inválida", e.getMessage());
    }

    @ExceptionHandler(Errores.IdempotenciaConflicto.class)
    ProblemDetail idempotencia(Errores.IdempotenciaConflicto e) {
        return problema(HttpStatus.UNPROCESSABLE_CONTENT, "Idempotency-Key reutilizada", e.getMessage());
    }

    @ExceptionHandler(DataAccessException.class)
    ProblemDetail baseDeDatos(DataAccessException e) {
        LOG.error("error de base de datos: {}", e.getMostSpecificCause().getMessage());
        return problema(HttpStatus.SERVICE_UNAVAILABLE, "Base de datos no disponible",
                "No se pudo completar la operación. Intente de nuevo en unos segundos.");
    }

    private static ProblemDetail problema(HttpStatus status, String titulo, String detalle) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(status, detalle);
        problema.setTitle(titulo);
        return problema;
    }
}
