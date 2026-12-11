package cl.duoc.ventas.bff.web;

import jakarta.servlet.http.HttpServletRequest;

import java.util.Set;

/** Un parámetro de consulta no previsto es 400: no se ignora (así nadie cree que filtró por cliente o por estado). */
public final class ParametrosPermitidos {

    private ParametrosPermitidos() { }

    public static final class NoPermitido extends RuntimeException {
        NoPermitido(String nombre) {
            super("Parámetro no permitido: " + nombre);
        }
    }

    public static void exigir(HttpServletRequest request, String... permitidos) {
        Set<String> conjunto = Set.of(permitidos);
        for (String nombre : request.getParameterMap().keySet()) {
            if (!conjunto.contains(nombre)) {
                throw new NoPermitido(nombre);
            }
        }
    }
}
