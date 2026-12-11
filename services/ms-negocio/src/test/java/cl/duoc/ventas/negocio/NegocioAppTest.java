package cl.duoc.ventas.negocio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TestOutputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pruebas del MS 2: idempotencia, reglas, total final, eventTime/gracia y salidas. Recibe solo ventas ya validadas. */
class NegocioAppTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CUSTOMER = "cliente-prueba";
    private static final Instant BASE = Instant.parse("2026-01-01T00:00:00Z");
    private static final long MAX_TOTAL = 50_000;

    @TempDir
    Path stateDir;

    private TopologyTestDriver driver;
    private TestInputTopic<String, String> input;
    private TestOutputTopic<String, String> processed;
    private TestOutputTopic<String, String> aggregates;
    private TestOutputTopic<String, String> dlq;
    private TestOutputTopic<String, String> rejected;
    private TestOutputTopic<String, String> late;

    @BeforeEach
    void startTopology() {
        var props = new Properties();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "ms-negocio-test");
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092");
        props.put(StreamsConfig.STATE_DIR_CONFIG, stateDir.toString());
        driver = new TopologyTestDriver(NegocioApp.buildTopology("validated", "processed", "agg", "dlq", "rejected",
                "late", Duration.ofSeconds(60), Duration.ofSeconds(30), Duration.ofHours(24), MAX_TOTAL), props, BASE);
        // El timestamp del registro es irrelevante: EventTimeExtractor usa eventTime del payload.
        input = driver.createInputTopic("validated", new StringSerializer(), new StringSerializer());
        processed = driver.createOutputTopic("processed", new StringDeserializer(), new StringDeserializer());
        aggregates = driver.createOutputTopic("agg", new StringDeserializer(), new StringDeserializer());
        dlq = driver.createOutputTopic("dlq", new StringDeserializer(), new StringDeserializer());
        rejected = driver.createOutputTopic("rejected", new StringDeserializer(), new StringDeserializer());
        late = driver.createOutputTopic("late", new StringDeserializer(), new StringDeserializer());
    }

    @AfterEach
    void closeTopology() {
        if (driver != null) {
            driver.close();
        }
    }

    @Test
    void everyAcceptedSaleGetsAProcessedEventWithFinalTotalAndCorrelationId() throws Exception {
        pipe(sale("v1", 10, 1000, 2));

        var record = processed.readKeyValue();
        JsonNode result = MAPPER.readTree(record.value);
        assertEquals("v1", record.key, "clave = eventId, para que el CRUD actualice su fila");
        assertEquals(1, result.get("schemaVersion").intValue());
        assertEquals("v1", result.get("correlationId").asText());
        assertEquals("PROCESSED", result.get("status").asText());
        assertEquals(2000, result.get("totalClp").longValue());
        assertFalse(result.get("late").asBoolean());
        assertEquals(BASE.toString(), result.get("windowStart").asText());
        assertEquals(BASE.plusSeconds(60).toString(), result.get("windowEnd").asText());
        assertTrue(result.get("processedAt").asText().endsWith("Z"));
        assertTrue(processed.isEmpty());
        assertTrue(aggregates.isEmpty(), "la ventana sigue abierta");
        assertTrue(dlq.isEmpty());
        assertTrue(rejected.isEmpty());
    }

    @Test
    void aggregatesByStoreAndEventTimeWhenTheWindowCloses() throws Exception {
        pipe(sale("a", 10, 1000, 2));
        pipe(sale("b", 20, 1250, 2));
        assertTrue(aggregates.isEmpty());

        pipe(sale("close", 95, 1000, 2));
        var record = aggregates.readKeyValue();
        var result = MAPPER.readTree(record.value);

        assertEquals("Tienda Prueba", record.key);
        assertEquals(BASE.toString(), result.get("window_start").asText());
        assertEquals(BASE.plusSeconds(60).toString(), result.get("window_end").asText());
        assertEquals(2, result.get("sales_count").intValue());
        assertEquals(4500, result.get("total_clp").intValue());
        assertEquals(2250, result.get("avg_ticket_clp").intValue());
        assertTrue(aggregates.isEmpty());
    }

    @Test
    void repeatedEventIdIsProcessedOnceAndLeavesOnlyDlqEvidence() throws Exception {
        String sale = sale("dup", 10, 1000, 2);
        input.pipeInput(CUSTOMER, sale, BASE);
        input.pipeInput(CUSTOMER, sale, BASE);
        pipe(sale("close", 95, 1000, 2));

        assertEquals("dup", processed.readKeyValue().key);
        assertEquals("close", processed.readKeyValue().key);
        assertTrue(processed.isEmpty(), "el duplicado no genera una segunda venta procesada");

        var evidence = MAPPER.readTree(dlq.readValue());
        assertEquals("EVENTO_DUPLICADO", evidence.get("reason").asText());
        assertEquals("NEGOCIO", evidence.get("stage").asText());
        assertEquals(1L, evidence.get("sourceOffset").longValue());
        assertTrue(evidence.get("detail").asText().contains("validated-0@0"));
        assertEquals("dup", MAPPER.readTree(evidence.get("originalValue").asText()).get("eventId").asText());
        assertTrue(dlq.isEmpty());
        assertTrue(rejected.isEmpty(), "un duplicado no puede pasar una venta PROCESSED a REJECTED");

        var result = MAPPER.readTree(aggregates.readValue());
        assertEquals(1, result.get("sales_count").intValue());
        assertEquals(2000, result.get("total_clp").intValue());
    }

    @Test
    void outOfOrderSaleInsideGraceIsAggregatedAndAfterGraceIsLateButStillProcessed() throws Exception {
        pipe(sale("w0", 10, 1000, 2));
        pipe(sale("w1", 70, 1000, 2));
        pipe(sale("en-gracia", 30, 500, 2));
        assertTrue(aggregates.isEmpty());

        pipe(sale("cierra-w0", 100, 1000, 2));
        pipe(sale("fuera-de-gracia", 40, 4000, 2));

        var closed = MAPPER.readTree(aggregates.readValue());
        assertEquals(BASE.toString(), closed.get("window_start").asText());
        assertEquals(2, closed.get("sales_count").intValue(), "w0 + en-gracia; la tardia no se suma");
        assertEquals(3000, closed.get("total_clp").intValue());
        assertTrue(aggregates.isEmpty());

        var record = late.readKeyValue();
        var tardy = MAPPER.readTree(record.value);
        assertEquals("Tienda Prueba", record.key);
        assertEquals("FUERA_DE_GRACIA", tardy.get("reason").asText());
        assertEquals("fuera-de-gracia", tardy.get("eventId").asText());
        assertEquals(BASE.plusSeconds(90).toString(), tardy.get("windowClosedAt").asText());
        assertEquals(BASE.plusSeconds(100).toString(), tardy.get("streamTime").asText());
        assertEquals(8000, tardy.get("sale").get("totalClp").intValue());
        assertTrue(late.isEmpty());
        assertTrue(dlq.isEmpty(), "un evento tardio no es un dato invalido");
        assertTrue(rejected.isEmpty());

        // Es una venta valida: tiene resultado final en ventas-procesadas, marcada late=true.
        boolean found = false;
        while (!processed.isEmpty()) {
            var result = MAPPER.readTree(processed.readValue());
            if (result.get("eventId").asText().equals("fuera-de-gracia")) {
                found = true;
                assertTrue(result.get("late").asBoolean());
                assertEquals("PROCESSED", result.get("status").asText());
            }
        }
        assertTrue(found, "la venta tardia debe llegar a ventas-procesadas");
    }

    @Test
    void businessRuleRejectionGoesToRejectedAndDlqAndDoesNotBlockTheFlow() throws Exception {
        pipe(sale("grande", 10, 40_000, 2));
        pipe(sale("normal", 20, 1000, 2));

        var event = MAPPER.readTree(rejected.readValue());
        assertEquals("grande", event.get("eventId").asText());
        assertEquals("grande", event.get("correlationId").asText());
        assertEquals("REJECTED", event.get("status").asText());
        assertEquals("NEGOCIO", event.get("stage").asText());
        assertEquals("MONTO_SOBRE_LIMITE", event.get("reason").asText());
        assertTrue(rejected.isEmpty());

        var evidence = MAPPER.readTree(dlq.readValue());
        assertEquals("MONTO_SOBRE_LIMITE", evidence.get("reason").asText());
        assertEquals("grande", MAPPER.readTree(evidence.get("originalValue").asText()).get("eventId").asText());

        assertEquals("normal", processed.readKeyValue().key);
        assertTrue(processed.isEmpty(), "la rechazada por regla no es una venta procesada");
    }

    @Test
    void totalIsRecomputedInSixtyFourBitsNotTakenFromTheDeclaredField() throws Exception {
        // 2 x 1_500_000_000 desborda int (3_000_000_000): el total final se calcula en long y se rechaza por monto.
        var big = new Sale("enorme", BASE.plusSeconds(10).toString(), "Tienda Prueba", "tienda", "Santiago",
                "presencial", "ropa", "Polera", 2, 1_500_000_000, -1_294_967_296, CUSTOMER, "debito");
        pipe(MAPPER.writeValueAsString(big));

        var event = MAPPER.readTree(rejected.readValue());
        assertEquals("MONTO_SOBRE_LIMITE", event.get("reason").asText());
        assertTrue(event.get("detail").asText().contains("3000000000"));
        assertTrue(processed.isEmpty());
    }

    @Test
    void rejectedSaleIsNotRememberedAsSeen() throws Exception {
        // Una venta rechazada por regla no queda en el store de idempotencia: reenviarla se evalua de nuevo.
        pipe(sale("grande", 10, 40_000, 2));
        pipe(sale("grande", 11, 40_000, 2));

        assertEquals("MONTO_SOBRE_LIMITE", MAPPER.readTree(dlq.readValue()).get("reason").asText());
        assertEquals("MONTO_SOBRE_LIMITE", MAPPER.readTree(dlq.readValue()).get("reason").asText());
        assertTrue(dlq.isEmpty());
    }

    private void pipe(String saleJson) {
        input.pipeInput(CUSTOMER, saleJson, BASE);
    }

    private String sale(String eventId, long seconds, int unitPrice, int quantity) throws Exception {
        return MAPPER.writeValueAsString(new Sale(eventId, BASE.plusSeconds(seconds).toString(), "Tienda Prueba",
                "tienda", "Santiago", "presencial", "ropa", "Polera", quantity, unitPrice, quantity * unitPrice,
                CUSTOMER, "debito"));
    }
}
