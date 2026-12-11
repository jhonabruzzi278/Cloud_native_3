package cl.duoc.ventas.crud;

import cl.duoc.ventas.crud.outbox.OutboxPublicador;
import cl.duoc.ventas.crud.web.Cabeceras;
import com.jayway.jsonpath.JsonPath;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Predicate;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Base de las pruebas de integración: PostgreSQL 16 y Kafka reales en contenedores, compartidos por todas las
 * clases (se levantan una vez por JVM). El publicador y la expiración programados están apagados: cada prueba los
 * invoca cuando los necesita, para no depender de tiempos. Los consumidores de resultados sí corren.
 */
@SpringBootTest(properties = {
        "ventas.outbox.habilitado=false",
        "ventas.expiracion.habilitada=false",
        "LOG_FORMAT=logstash"
})
@AutoConfigureMockMvc
public abstract class AbstractIT {

    public static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(System.getProperty("it.postgres.image", "postgres:16.16-alpine"));
    public static final KafkaContainer KAFKA =
            new KafkaContainer(System.getProperty("it.kafka.image", "apache/kafka:3.9.1"));
    public static final String TOPICO_CONCURRENCIA = "outbox-concurrencia";

    static {
        POSTGRES.start();
        KAFKA.start();
        try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic("ventas-raw", 4, (short) 1),
                    new NewTopic("ventas-procesadas", 4, (short) 1),
                    new NewTopic("ventas-rechazadas", 2, (short) 1),
                    new NewTopic(TOPICO_CONCURRENCIA, 4, (short) 1))).all().get();
        } catch (Exception e) {
            throw new IllegalStateException("no se pudieron crear los tópicos de prueba", e);
        }
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected JdbcClient jdbc;
    @Autowired
    protected OutboxPublicador publicador;
    @Autowired
    protected MeterRegistry metricas;

    @BeforeEach
    void limpiarBase() {
        jdbc.sql("TRUNCATE venta_transicion, outbox, venta, orden RESTART IDENTITY CASCADE").update();
    }

    // ---------- HTTP ----------

    protected static String carrito(String tiendaId, long[][] lineas) {
        StringBuilder items = new StringBuilder();
        for (long[] linea : lineas) {
            if (!items.isEmpty()) {
                items.append(',');
            }
            items.append("{\"productoId\":").append(linea[0]).append(",\"quantity\":").append(linea[1]).append('}');
        }
        return "{\"tiendaId\":\"" + tiendaId + "\",\"paymentMethod\":\"débito\",\"items\":[" + items + "]}";
    }

    protected MvcResult postCheckout(String cliente, String clave, String cuerpo) throws Exception {
        return mvc.perform(post("/api/ordenes").contentType(MediaType.APPLICATION_JSON).content(cuerpo)
                .header(Cabeceras.CLIENTE, cliente).header(Cabeceras.IDEMPOTENCIA, clave)).andReturn();
    }

    /** Checkout que debe aceptarse; devuelve los eventId de sus ventas en orden de línea. */
    protected List<UUID> comprar(String cliente, long[]... lineas) throws Exception {
        MvcResult r = postCheckout(cliente, "clave-" + UUID.randomUUID(), carrito("paris-online", lineas));
        if (r.getResponse().getStatus() != 202) {
            throw new AssertionError("checkout no aceptado: " + r.getResponse().getStatus() + " "
                    + r.getResponse().getContentAsString());
        }
        List<String> ids = JsonPath.read(r.getResponse().getContentAsString(), "$.ventas[*].eventId");
        return ids.stream().map(UUID::fromString).toList();
    }

    // ---------- BD ----------

    protected long contar(String tabla) {
        return jdbc.sql("SELECT count(*) FROM " + tabla).query(Long.class).single();
    }

    protected String estado(UUID eventId) {
        return jdbc.sql("SELECT status FROM venta WHERE event_id = :id").param("id", eventId)
                .query(String.class).single();
    }

    // ---------- Kafka ----------

    protected static KafkaProducer<String, String> productor() {
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        return new KafkaProducer<>(p);
    }

    protected static void enviar(String topico, String clave, String valor) {
        try (KafkaProducer<String, String> p = productor()) {
            p.send(new ProducerRecord<>(topico, clave, valor)).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Lee el tópico desde el principio hasta encontrar {@code esperados} registros que cumplan el filtro. */
    protected static List<ConsumerRecord<String, String>> leer(String topico, Predicate<ConsumerRecord<String, String>> filtro,
                                                               int esperados, Duration maximo) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "prueba-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<ConsumerRecord<String, String>> encontrados = new ArrayList<>();
        try (KafkaConsumer<String, String> c = new KafkaConsumer<>(p)) {
            c.subscribe(List.of(topico));
            Instant limite = Instant.now().plus(maximo);
            while (Instant.now().isBefore(limite) && encontrados.size() < esperados) {
                c.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (filtro.test(r)) {
                        encontrados.add(r);
                    }
                });
            }
            // Un poco más para detectar registros de sobra (duplicados).
            Instant extra = Instant.now().plusSeconds(2);
            while (Instant.now().isBefore(extra)) {
                c.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (filtro.test(r)) {
                        encontrados.add(r);
                    }
                });
            }
        }
        return encontrados;
    }

    protected static String processedSale(UUID eventId, long totalClp, boolean late) {
        return "{\"schemaVersion\":1,\"eventId\":\"" + eventId + "\",\"correlationId\":\"" + eventId
                + "\",\"status\":\"PROCESSED\",\"eventTime\":\"2026-12-11T12:00:00Z\",\"processedAt\":\""
                + Instant.now() + "\",\"store\":\"Paris Online\",\"totalClp\":" + totalClp + ",\"late\":" + late + "}";
    }

    protected static String rejectionEvent(UUID eventId, String stage, String reason) {
        String id = eventId == null ? "null" : "\"" + eventId + "\"";
        return "{\"schemaVersion\":1,\"eventId\":" + id + ",\"correlationId\":" + id
                + ",\"status\":\"REJECTED\",\"stage\":\"" + stage + "\",\"reason\":\"" + reason
                + "\",\"detail\":\"prueba\",\"sourceTopic\":\"ventas-raw\",\"sourcePartition\":0,\"sourceOffset\":0}";
    }

    protected double contador(String nombre, String... tags) {
        var buscar = metricas.find(nombre);
        if (tags.length > 0) {
            buscar = buscar.tags(tags);
        }
        var c = buscar.counter();
        return c == null ? 0 : c.count();
    }
}
