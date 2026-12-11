package cl.duoc.ventas.bff.seguridad;

import org.springframework.security.oauth2.jwt.Jwt;

import java.util.regex.Pattern;

/**
 * Identidad del cliente para el CRUD. Sale <b>solo</b> del claim {@code oid} del access token ya verificado (el id
 * del usuario en el tenant, igual para todas las apps), nunca del cuerpo ni de la URL.
 */
public final class Cliente {

    private static final Pattern GUID = Pattern.compile("[0-9a-fA-F]{8}-([0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}");

    private Cliente() { }

    /** Un token sin {@code oid} válido (por ejemplo, de una app sin usuario) no identifica a un cliente: 403. */
    public static final class SinIdentidad extends RuntimeException {
        SinIdentidad() {
            super("El access token no identifica a un usuario (falta el claim oid).");
        }
    }

    public static String id(Jwt jwt) {
        String oid = jwt == null ? null : jwt.getClaimAsString("oid");
        if (oid == null || !GUID.matcher(oid).matches()) {
            throw new SinIdentidad();
        }
        return oid.toLowerCase();
    }
}
