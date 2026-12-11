package cl.duoc.ventas.negocio;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.streams.processor.TimestampExtractor;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * El MS 2 trabaja en tiempo de evento: el timestamp que usan dedupe, ventanas y gracia sale del campo
 * {@code eventTime} del payload, no de la hora de ingestión de Kafka. Así el servicio no depende de que el
 * MS 1 haya propagado bien el timestamp del registro.
 */
public final class EventTimeExtractor implements TimestampExtractor {
    @Override
    public long extract(ConsumerRecord<Object, Object> record, long partitionTime) {
        if (record.value() instanceof Sale sale && sale.eventTime() != null) {
            try {
                long timestamp = Instant.parse(sale.eventTime()).toEpochMilli();
                if (timestamp >= 0) {
                    return timestamp;
                }
            } catch (DateTimeParseException | ArithmeticException ignored) {
                // cae al timestamp del registro
            }
        }
        return record.timestamp() >= 0 ? record.timestamp() : Math.max(partitionTime, 0);
    }
}
