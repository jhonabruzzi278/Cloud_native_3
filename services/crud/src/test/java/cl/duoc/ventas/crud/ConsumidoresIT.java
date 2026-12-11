package cl.duoc.ventas.crud;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** CRUD-09 a CRUD-12: consumo de ventas-procesadas y ventas-rechazadas. */
class ConsumidoresIT extends AbstractIT {

    private static final String CLIENTE = "cliente-consumo";
    private static final Duration ESPERA = Duration.ofSeconds(45);

    @Test
    void crud09_processedSaleCierraLaVentaYElOffsetSeConfirmaDespues() throws Exception {
        UUID eventId = comprar(CLIENTE, new long[] {3, 2}).getFirst();
        RecordMetadata enviado;
        try (KafkaProducer<String, String> p = productor()) {
            enviado = p.send(new ProducerRecord<>("ventas-procesadas", eventId.toString(),
                    processedSale(eventId, 2L * 59990, true))).get();
        }

        await().atMost(ESPERA).until(() -> estado(eventId).equals("PROCESSED"));

        var fila = jdbc.sql("SELECT processed_at IS NOT NULL AS con_fecha, late, total_clp FROM venta WHERE event_id = :id")
                .param("id", eventId).query().singleRow();
        assertThat(fila.get("con_fecha")).isEqualTo(true);
        assertThat(fila.get("late")).isEqualTo(true);
        assertThat(((Number) fila.get("total_clp")).longValue()).isEqualTo(2L * 59990);

        var transicion = jdbc.sql("""
                        SELECT desde, hacia, fuente, topic, "partition", "offset" FROM venta_transicion
                        WHERE event_id = :id AND hacia = 'PROCESSED'""")
                .param("id", eventId).query().singleRow();
        assertThat(transicion.get("desde")).isEqualTo("PENDING");
        assertThat(transicion.get("fuente")).isEqualTo("ventas-procesadas");
        assertThat(transicion.get("topic")).isEqualTo("ventas-procesadas");
        assertThat(transicion.get("partition")).isEqualTo(enviado.partition());
        assertThat(((Number) transicion.get("offset")).longValue()).isEqualTo(enviado.offset());

        // El offset del grupo queda por delante del registro aplicado (se confirmó tras el commit de BD).
        TopicPartition tp = new TopicPartition("ventas-procesadas", enviado.partition());
        await().atMost(ESPERA).until(() -> offsetConfirmado(tp) > enviado.offset());
    }

    @Test
    void crud10_reentregasYResultadosContradictoriosNoCambianNada() throws Exception {
        UUID procesada = comprar(CLIENTE, new long[] {1, 1}).getFirst();
        UUID rechazada = comprar(CLIENTE, new long[] {2, 1}).getFirst();
        enviar("ventas-procesadas", procesada.toString(), processedSale(procesada, 14990, false));
        enviar("ventas-rechazadas", rechazada.toString(), rejectionEvent(rechazada, "NEGOCIO", "MONTO_SOBRE_LIMITE"));
        await().atMost(ESPERA).until(() -> estado(procesada).equals("PROCESSED") && estado(rechazada).equals("REJECTED"));
        long transiciones = contar("venta_transicion");
        Object actualizada = jdbc.sql("SELECT updated_at FROM venta WHERE event_id = :id").param("id", procesada)
                .query().singleValue();
        double repetidos = contador("eventos.ignorados", "motivo", "REPETIDO");
        double contradictorios = contador("eventos.ignorados", "motivo", "CONTRADICTORIO");

        enviar("ventas-procesadas", procesada.toString(), processedSale(procesada, 14990, false));      // reentrega
        enviar("ventas-procesadas", rechazada.toString(), processedSale(rechazada, 34990, false));      // contradictorio
        enviar("ventas-rechazadas", procesada.toString(), rejectionEvent(procesada, "VALIDACION", "CAMPOS_INVALIDOS"));

        await().atMost(ESPERA).until(() -> contador("eventos.ignorados", "motivo", "REPETIDO") >= repetidos + 1
                && contador("eventos.ignorados", "motivo", "CONTRADICTORIO") >= contradictorios + 2);
        assertThat(estado(procesada)).isEqualTo("PROCESSED");
        assertThat(estado(rechazada)).isEqualTo("REJECTED");
        assertThat(contar("venta_transicion")).isEqualTo(transiciones);
        assertThat(jdbc.sql("SELECT updated_at FROM venta WHERE event_id = :id").param("id", procesada)
                .query().singleValue()).isEqualTo(actualizada);
    }

    @Test
    void crud11_rechazosConSinYConEventIdDesconocido() throws Exception {
        UUID eventId = comprar(CLIENTE, new long[] {4, 1}).getFirst();
        double sinId = contador("rechazos.sin.eventid");
        double desconocidos = contador("eventos.ignorados", "motivo", "DESCONOCIDO");

        enviar("ventas-rechazadas", "cliente-x", rejectionEvent(null, "VALIDACION", "JSON_MALFORMADO"));
        enviar("ventas-rechazadas", "cliente-x", rejectionEvent(UUID.randomUUID(), "VALIDACION", "CAMPOS_INVALIDOS"));
        enviar("ventas-rechazadas", "cliente-x", "{esto no es json");
        // Después de los mensajes que no aplican, el consumidor sigue vivo y aplica el siguiente.
        enviar("ventas-rechazadas", "cliente-x", rejectionEvent(eventId, "VALIDACION", "TOTAL_INCORRECTO"));

        await().atMost(ESPERA).until(() -> estado(eventId).equals("REJECTED"));
        var fila = jdbc.sql("SELECT reason, stage FROM venta WHERE event_id = :id").param("id", eventId).query().singleRow();
        assertThat(fila.get("reason")).isEqualTo("TOTAL_INCORRECTO");
        assertThat(fila.get("stage")).isEqualTo("VALIDACION");
        await().atMost(ESPERA).until(() -> contador("rechazos.sin.eventid") >= sinId + 1
                && contador("eventos.ignorados", "motivo", "DESCONOCIDO") >= desconocidos + 1);
    }

    @Test
    void crud12_unaTransaccionAbortadaNoCambiaNingunEstado() throws Exception {
        UUID abortada = comprar(CLIENTE, new long[] {6, 1}).getFirst();
        UUID confirmada = comprar(CLIENTE, new long[] {7, 1}).getFirst();

        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.TRANSACTIONAL_ID_CONFIG, "prueba-abortada-" + UUID.randomUUID());
        try (KafkaProducer<String, String> tx = new KafkaProducer<>(p)) {
            tx.initTransactions();
            // Misma clave en ambos: misma partición, así el confirmado se lee después del abortado.
            tx.beginTransaction();
            tx.send(new ProducerRecord<>("ventas-procesadas", "misma-clave", processedSale(abortada, 1190, false)));
            tx.flush();
            tx.abortTransaction();
            tx.beginTransaction();
            tx.send(new ProducerRecord<>("ventas-procesadas", "misma-clave", processedSale(confirmada, 5990, false)));
            tx.commitTransaction();
        }

        await().atMost(ESPERA).until(() -> estado(confirmada).equals("PROCESSED"));
        assertThat(estado(abortada)).isEqualTo("PENDING");
    }

    private long offsetConfirmado(TopicPartition tp) throws Exception {
        try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            Map<TopicPartition, OffsetAndMetadata> offsets =
                    admin.listConsumerGroupOffsets("ms-crud").partitionsToOffsetAndMetadata().get();
            OffsetAndMetadata o = offsets.get(tp);
            return o == null ? -1 : o.offset();
        }
    }
}
