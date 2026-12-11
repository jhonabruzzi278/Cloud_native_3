package cl.duoc.ventas.crud;

import cl.duoc.ventas.crud.web.Cabeceras;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Duration;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CRUD-18: readiness depende de PostgreSQL, Prometheus expone las métricas propias y los logs son JSON con eventId.
 * Usa su propio PostgreSQL para poder pausarlo sin afectar a las otras pruebas.
 */
@SpringBootTest(properties = {
        "ventas.outbox.habilitado=false",
        "ventas.expiracion.habilitada=false",
        "spring.kafka.listener.auto-startup=false",
        "spring.datasource.hikari.connection-timeout=2000",
        "spring.datasource.hikari.validation-timeout=1000",
        "LOG_FORMAT=logstash"
})
@AutoConfigureMockMvc
@AutoConfigureMetrics
@ExtendWith(OutputCaptureExtension.class)
class ActuatorIT {

    static final PostgreSQLContainer PROPIO =
            new PostgreSQLContainer(System.getProperty("it.postgres.image", "postgres:16.16-alpine"));

    static {
        PROPIO.start();
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PROPIO::getJdbcUrl);
        registry.add("spring.datasource.username", PROPIO::getUsername);
        registry.add("spring.datasource.password", PROPIO::getPassword);
        registry.add("spring.kafka.bootstrap-servers", AbstractIT.KAFKA::getBootstrapServers);
    }

    @AfterAll
    static void detener() {
        PROPIO.stop();
    }

    @Autowired
    MockMvc mvc;

    @Test
    void crud18_metricasLogsJsonYReadinessSegunPostgres(CapturedOutput salida) throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());

        String respuesta = mvc.perform(post("/api/ordenes").contentType(MediaType.APPLICATION_JSON)
                        .header(Cabeceras.CLIENTE, "cliente-actuator").header(Cabeceras.IDEMPOTENCIA, "clave-actuator-01")
                        .content("{\"tiendaId\":\"paris-online\",\"paymentMethod\":\"débito\","
                                + "\"items\":[{\"productoId\":1,\"quantity\":1}]}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String eventId = com.jayway.jsonpath.JsonPath.read(respuesta, "$.ventas[0].eventId");

        String prometheus = mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(prometheus).contains("ventas_creadas_total", "outbox_pendientes", "outbox_publicados_total",
                "ventas_transicion_total{", "hacia=\"PENDING\"", "eventos_ignorados_total{", "motivo=\"REPETIDO\"");

        assertThat(Arrays.stream(salida.getOut().split("\n"))
                .filter(l -> l.contains("venta creada PENDING")))
                .singleElement()
                .satisfies(linea -> assertThat(linea.trim()).startsWith("{")
                        .contains("\"eventId\":\"" + eventId + "\"")
                        .contains("\"correlationId\":"));

        var docker = PROPIO.getDockerClient();
        docker.pauseContainerCmd(PROPIO.getContainerId()).exec();
        try {
            await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(1)).until(() ->
                    mvc.perform(get("/actuator/health/readiness")).andReturn().getResponse().getStatus() == 503);
            mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        } finally {
            docker.unpauseContainerCmd(PROPIO.getContainerId()).exec();
        }
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(1)).until(() ->
                mvc.perform(get("/actuator/health/readiness")).andReturn().getResponse().getStatus() == 200);
    }
}
