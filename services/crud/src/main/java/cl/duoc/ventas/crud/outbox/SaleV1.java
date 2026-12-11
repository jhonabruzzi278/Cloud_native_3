package cl.duoc.ventas.crud.outbox;

/**
 * Mensaje {@code Sale} v1 de {@code ventas-raw} (docs/contrato-eventos.md). Lo valida {@code ms-validador}: todos los
 * textos no vacíos, {@code quantity}/{@code unitPriceClp}/{@code totalClp} enteros positivos de 32 bits,
 * {@code totalClp = quantity × unitPriceClp} y la clave Kafka igual a {@code customerId}.
 * El orden de los componentes es el orden de los campos en el JSON.
 */
public record SaleV1(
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
