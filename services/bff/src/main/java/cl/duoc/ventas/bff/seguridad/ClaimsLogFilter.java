package cl.duoc.ventas.bff.seguridad;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Registra los claims que deciden el acceso (nunca el token): {@code oid}, {@code scp}, {@code aud}, {@code azp},
 * {@code iss} y {@code exp}. Es la evidencia de GW-03: qué identidad llegó al BFF y con qué permisos. Deja
 * {@code oid} en el MDC para el resto de los logs de la petición.
 */
final class ClaimsLogFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(ClaimsLogFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token)) {
            chain.doFilter(request, response);
            return;
        }
        var jwt = token.getToken();
        String oid = jwt.getClaimAsString("oid");
        if (oid != null) {
            MDC.put("oid", oid);
        }
        try {
            LOG.info("token aceptado {} {} oid={} scp={} aud={} azp={} iss={} exp={}", request.getMethod(),
                    request.getRequestURI(), oid, jwt.getClaimAsString("scp"), jwt.getAudience(),
                    jwt.getClaimAsString("azp"), jwt.getClaimAsString("iss"), jwt.getExpiresAt());
            chain.doFilter(request, response);
        } finally {
            MDC.remove("oid");
        }
    }
}
