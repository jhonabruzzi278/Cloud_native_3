package cl.duoc.ventas.bff.seguridad;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

/**
 * 401 y 403 con cuerpo {@code application/problem+json} legible para la SPA. Antes delega en los manejadores
 * estándar de Spring, que ponen la cabecera {@code WWW-Authenticate} de RFC 6750 ({@code invalid_token},
 * {@code insufficient_scope}).
 */
final class RespuestasSeguridad implements AuthenticationEntryPoint, AccessDeniedHandler {

    private static final Logger LOG = LoggerFactory.getLogger(RespuestasSeguridad.class);

    private final BearerTokenAuthenticationEntryPoint entrada = new BearerTokenAuthenticationEntryPoint();
    private final BearerTokenAccessDeniedHandler denegado = new BearerTokenAccessDeniedHandler();
    private final JsonMapper json;

    RespuestasSeguridad(JsonMapper json) {
        this.json = json;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException {
        entrada.commence(request, response, e);
        LOG.warn("acceso sin token válido {} {}: {}", request.getMethod(), request.getRequestURI(), e.getMessage());
        escribir(response, HttpStatus.UNAUTHORIZED, "No autenticado",
                "Falta el access token o no es válido (firma, emisor, audiencia o vigencia). Inicie sesión de nuevo.");
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException e)
            throws IOException {
        denegado.handle(request, response, e);
        LOG.warn("acceso denegado por scope {} {}", request.getMethod(), request.getRequestURI());
        escribir(response, HttpStatus.FORBIDDEN, "Sin permiso",
                "El access token no tiene el scope que exige esta operación (ventas.crear o ventas.leer).");
    }

    private void escribir(HttpServletResponse response, HttpStatus status, String titulo, String detalle)
            throws IOException {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(status, detalle);
        problema.setTitle(titulo);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(json.writeValueAsString(problema));
    }
}
