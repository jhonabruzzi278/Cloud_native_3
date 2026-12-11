package cl.duoc.ventas.bff.vista;

import java.util.Map;

/** Textos para mostrar en la SPA. Solo traducen códigos del CRUD; no deciden nada. */
final class Textos {

    private Textos() { }

    private static final Map<String, String> ESTADOS = Map.of(
            "PENDING", "En proceso",
            "PROCESSED", "Confirmada",
            "REJECTED", "Rechazada",
            "PARTIAL", "Confirmada en parte");

    private static final String VALIDACION = "Los datos de la venta no pasaron la validación";
    private static final Map<String, String> MOTIVOS = Map.of(
            "JSON_MALFORMADO", VALIDACION,
            "CAMPOS_INVALIDOS", VALIDACION,
            "TOTAL_INCORRECTO", VALIDACION,
            "EVENT_TIME_INVALIDO", VALIDACION,
            "MONTO_SOBRE_LIMITE", "El monto supera el máximo permitido por venta",
            "EXPIRADA", "No recibimos la confirmación a tiempo");

    private static final Map<String, String> ORIGENES = Map.of(
            "CHECKOUT", "Compra registrada",
            "ventas-procesadas", "Procesamiento de ventas",
            "ventas-rechazadas", "Procesamiento de ventas",
            "EXPIRACION", "Plazo de confirmación vencido");

    static String estado(String codigo) {
        return codigo == null ? null : ESTADOS.getOrDefault(codigo, codigo);
    }

    static String motivo(String codigo) {
        return codigo == null ? null : MOTIVOS.getOrDefault(codigo, "Rechazada por el sistema");
    }

    static String origen(String fuente) {
        return fuente == null ? null : ORIGENES.getOrDefault(fuente, fuente);
    }
}
