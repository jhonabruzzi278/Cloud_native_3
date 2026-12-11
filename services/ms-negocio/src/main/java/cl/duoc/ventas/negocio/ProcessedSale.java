package cl.duoc.ventas.negocio;

/**
 * Resultado final de una venta (contrato v1 de {@code ventas-procesadas}). Lo consume el MS CRUD para pasar la
 * venta de PENDING a PROCESSED y guardar la correlación.
 *
 * <ul>
 *   <li>{@code correlationId} = {@code eventId} de la venta original: es la llave de la traza completa.</li>
 *   <li>{@code totalClp} es el total FINAL calculado por este servicio (cantidad × precio unitario, en 64 bits).</li>
 *   <li>{@code late = true}: la venta es válida y está procesada, pero llegó después de que su ventana cerró, así
 *       que no entra al agregado de {@code ventas-agregadas} (además queda registrada en {@code ventas-tardias}).</li>
 * </ul>
 */
public record ProcessedSale(
        int schemaVersion,
        String eventId,
        String correlationId,
        String status,
        String eventTime,
        String processedAt,
        String store,
        String storeFormat,
        String city,
        String channel,
        String category,
        String product,
        int quantity,
        int unitPriceClp,
        long totalClp,
        String customerId,
        String paymentMethod,
        boolean late,
        String windowStart,
        String windowEnd) {

    static ProcessedSale of(Sale sale, long finalTotalClp, String processedAt) {
        return new ProcessedSale(1, sale.eventId(), sale.eventId(), "PROCESSED", sale.eventTime(), processedAt,
                sale.store(), sale.storeFormat(), sale.city(), sale.channel(), sale.category(), sale.product(),
                sale.quantity(), sale.unitPriceClp(), finalTotalClp, sale.customerId(), sale.paymentMethod(),
                false, null, null);
    }

    ProcessedSale withWindow(boolean late, String windowStart, String windowEnd) {
        return new ProcessedSale(schemaVersion, eventId, correlationId, status, eventTime, processedAt, store,
                storeFormat, city, channel, category, product, quantity, unitPriceClp, totalClp, customerId,
                paymentMethod, late, windowStart, windowEnd);
    }
}
