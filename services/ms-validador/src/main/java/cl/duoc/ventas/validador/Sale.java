package cl.duoc.ventas.validador;

/**
 * Contrato de venta v1. Es el valor de {@code ventas-raw} (entrada) y de {@code ventas-validadas} (salida).
 * La clave Kafka es {@code customerId}; {@code eventId} es además el id de correlación de toda la traza.
 */
public record Sale(
        String eventId,
        String eventTime,
        String store,
        String storeFormat,
        String city,
        String channel,
        String category,
        String product,
        int quantity,
        int unitPriceClp,
        int totalClp,
        String customerId,
        String paymentMethod) {
}
