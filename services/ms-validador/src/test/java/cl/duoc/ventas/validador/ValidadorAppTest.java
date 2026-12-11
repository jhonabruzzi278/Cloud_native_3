package cl.duoc.ventas.validador;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.time.Instant;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pruebas del MS 1: solo valida y normaliza; nunca deduplica ni agrega. */
class ValidadorAppTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CUSTOMER = "cliente-prueba";
    private static final Instant BASE = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant KAFKA_TIMESTAMP = BASE.plusSeconds(600);

    @TempDir
    Path stateDir;

    private TopologyTestDriver driver;
    private TestInputTopic<String, String> input;
    private TestOutputTopic<String, String> validated;
    private TestOutputTopic<String, String> dlq;
    private TestOutputTopic<String, String> rejected;

    @BeforeEach
    void startTopology() {
        var props = new Properties();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "ms-validador-test");
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092");
        props.put(StreamsConfig.STATE_DIR_CONFIG, stateDir.toString());
        driver = new TopologyTestDriver(ValidadorApp.buildTopology("raw", "validated", "dlq", "rejected"), props, BASE);
        input = driver.createInputTopic("raw", new StringSerializer(), new StringSerializer());
        validated = driver.createOutputTopic("validated", new StringDeserializer(), new StringDeserializer());
        dlq = driver.createOutputTopic("dlq", new StringDeserializer(), new StringDeserializer());
        rejected = driver.createOutputTopic("rejected", new StringDeserializer(), new StringDeserializer());
    }

    @AfterEach
    void closeTopology() {
        if (driver != null) {
            driver.close();
        }
    }

    @Test
    void validSaleGoesToValidatedWithEventTimeAsTimestamp() throws Exception {
        input.pipeInput(CUSTOMER, MAPPER.writeValueAsString(sale("ok", 10, 1000)), KAFKA_TIMESTAMP);

        var record = validated.readRecord();
        assertEquals(CUSTOMER, record.key());
        assertEquals(BASE.plusSeconds(10).toEpochMilli(), record.timestamp());
        JsonNode value = MAPPER.readTree(record.value());
        assertEquals("ok", value.get("eventId").asText());
        assertEquals(2000, value.get("totalClp").intValue());
        assertTrue(dlq.isEmpty());
        assertTrue(rejected.isEmpty());
    }

    @Test
    void malformedJsonKeepsOriginalInDlqAndEmitsUncorrelatableRejection() throws Exception {
        String original = "{\"eventId\":";
        input.pipeInput(CUSTOMER, original, KAFKA_TIMESTAMP);

        var evidence = MAPPER.readTree(dlq.readValue());
        assertEquals(original, evidence.get("originalValue").asText());
        assertEquals(CUSTOMER, evidence.get("key").asText());
        assertEquals("raw", evidence.get("sourceTopic").asText());
        assertEquals(0, evidence.get("sourcePartition").intValue());
        assertEquals(0L, evidence.get("sourceOffset").longValue());
        assertEquals("JSON_MALFORMADO", evidence.get("reason").asText());
        assertEquals("VALIDACION", evidence.get("stage").asText());

        var event = MAPPER.readTree(rejected.readValue());
        assertEquals("REJECTED", event.get("status").asText());
        assertEquals("JSON_MALFORMADO", event.get("reason").asText());
        assertTrue(event.get("eventId").isNull(), "un JSON cortado no tiene eventId recuperable");
        assertTrue(validated.isEmpty());
    }

    @Test
    void rejectionEventIsCorrelatableByEventIdWhenItCanBeRecovered() throws Exception {
        ObjectNode missingStore = MAPPER.valueToTree(sale("missing", 10, 1000));
        missingStore.remove("store");
        input.pipeInput(CUSTOMER, missingStore.toString(), KAFKA_TIMESTAMP);

        ObjectNode wrongTotal = MAPPER.valueToTree(sale("wrong", 20, 1000));
        wrongTotal.put("totalClp", 1234);
        input.pipeInput(CUSTOMER, wrongTotal.toString(), KAFKA_TIMESTAMP);

        ObjectNode invalidTime = MAPPER.valueToTree(sale("bad-time", 30, 1000));
        invalidTime.put("eventTime", "ayer");
        input.pipeInput(CUSTOMER, invalidTime.toString(), KAFKA_TIMESTAMP);

        assertEquals("CAMPOS_INVALIDOS", MAPPER.readTree(dlq.readValue()).get("reason").asText());
        assertEquals("TOTAL_INCORRECTO", MAPPER.readTree(dlq.readValue()).get("reason").asText());
        assertEquals("EVENT_TIME_INVALIDO", MAPPER.readTree(dlq.readValue()).get("reason").asText());
        assertTrue(dlq.isEmpty());

        for (String eventId : new String[] {"missing", "wrong", "bad-time"}) {
            var event = MAPPER.readTree(rejected.readValue());
            assertEquals(eventId, event.get("eventId").asText());
            assertEquals(eventId, event.get("correlationId").asText());
            assertEquals("VALIDACION", event.get("stage").asText());
        }
        assertTrue(rejected.isEmpty());
        assertTrue(validated.isEmpty());
    }

    @Test
    void invalidRecordDoesNotBlockTheFlow() throws Exception {
        input.pipeInput(CUSTOMER, MAPPER.writeValueAsString(sale("before", 10, 1000)), KAFKA_TIMESTAMP);
        input.pipeInput(CUSTOMER, "{", KAFKA_TIMESTAMP);
        input.pipeInput(CUSTOMER, MAPPER.writeValueAsString(sale("after", 20, 1250)), KAFKA_TIMESTAMP);

        assertEquals("before", MAPPER.readTree(validated.readValue()).get("eventId").asText());
        assertEquals("after", MAPPER.readTree(validated.readValue()).get("eventId").asText());
        assertTrue(validated.isEmpty());
        assertEquals("JSON_MALFORMADO", MAPPER.readTree(dlq.readValue()).get("reason").asText());
    }

    @Test
    void rejectsKeyThatDoesNotMatchCustomerAndNonPositiveValues() throws Exception {
        input.pipeInput("otro-cliente", MAPPER.writeValueAsString(sale("key", 10, 1000)), KAFKA_TIMESTAMP);
        ObjectNode negative = MAPPER.valueToTree(sale("neg", 10, 1000));
        negative.put("quantity", -1);
        negative.put("totalClp", -1000);
        input.pipeInput(CUSTOMER, negative.toString(), KAFKA_TIMESTAMP);

        assertTrue(MAPPER.readTree(dlq.readValue()).get("detail").asText().contains("customerId"));
        assertTrue(MAPPER.readTree(dlq.readValue()).get("detail").asText().contains("positivos"));
        assertTrue(validated.isEmpty());
    }

    @Test
    void normalizesTextAndEventTime() throws Exception {
        ObjectNode padded = MAPPER.valueToTree(sale("norm", 10, 1000));
        padded.put("store", "  Tienda Prueba  ");
        padded.put("eventTime", "2026-01-01T01:00:10+01:00");
        input.pipeInput(CUSTOMER, padded.toString(), KAFKA_TIMESTAMP);

        var record = validated.readRecord();
        JsonNode value = MAPPER.readTree(record.value());
        assertEquals("Tienda Prueba", value.get("store").asText());
        assertEquals(BASE.plusSeconds(10).toString(), value.get("eventTime").asText());
        assertEquals(BASE.plusSeconds(10).toEpochMilli(), record.timestamp());
    }

    @Test
    void doesNotDeduplicate_thatIsTheBusinessServiceResponsibility() throws Exception {
        String repeated = MAPPER.writeValueAsString(sale("dup", 10, 1000));
        input.pipeInput(CUSTOMER, repeated, KAFKA_TIMESTAMP);
        input.pipeInput(CUSTOMER, repeated, KAFKA_TIMESTAMP);

        assertEquals("dup", MAPPER.readTree(validated.readValue()).get("eventId").asText());
        assertEquals("dup", MAPPER.readTree(validated.readValue()).get("eventId").asText());
        assertTrue(dlq.isEmpty());
        assertTrue(rejected.isEmpty());
    }

    @Test
    void rejectionEventHasNoPayloadOnlyReference() throws Exception {
        input.pipeInput(CUSTOMER, "no es json", KAFKA_TIMESTAMP);
        var event = MAPPER.readTree(rejected.readValue());
        assertNull(event.get("originalValue"), "el original vive solo en la DLQ");
        assertEquals(1, event.get("schemaVersion").intValue());
        assertEquals("raw", event.get("sourceTopic").asText());
    }

    private static Sale sale(String eventId, long seconds, int unitPrice) {
        return new Sale(eventId, BASE.plusSeconds(seconds).toString(), "Tienda Prueba", "tienda", "Santiago",
                "presencial", "ropa", "Polera", 2, unitPrice, 2 * unitPrice, CUSTOMER, "debito");
    }
}
