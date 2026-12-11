package cl.duoc.ventas.bff;

import cl.duoc.ventas.bff.soporte.TokensDePrueba;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.net.ServerSocket;

import static cl.duoc.ventas.bff.soporte.TokensDePrueba.token;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** BFF-05: el CRUD no existe (conexión rechazada). Lectura y checkout responden 503 legible. */
@SpringBootTest(properties = {"bff.crud.connect-timeout=1s", "bff.crud.read-timeout=1s"})
@AutoConfigureMockMvc
class CrudCaidoTest {

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) throws Exception {
        int libre;
        try (ServerSocket s = new ServerSocket(0)) {
            libre = s.getLocalPort();  // se cierra al salir: nadie escucha en ese puerto
        }
        int puerto = libre;
        registry.add("bff.crud.url", () -> "http://localhost:" + puerto);
        registry.add("bff.jwt.tenant-id", () -> TokensDePrueba.TENANT);
        registry.add("bff.jwt.audiencia", () -> TokensDePrueba.API);
        registry.add("bff.jwt.jwks-uri", TokensDePrueba::jwksUri);
    }

    @Autowired
    MockMvc mvc;

    @Test
    void conElCrudCaidoLecturaYCheckoutDan503Legible() throws Exception {
        ResilienciaBffTest.assertNoDisponibleLegible(
                mvc.perform(get("/bff/catalogo").header("Authorization", token().bearer())).andReturn());
        ResilienciaBffTest.assertNoDisponibleLegible(
                mvc.perform(post("/bff/checkout").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tiendaId\":\"paris-online\",\"medioPago\":\"débito\","
                                + "\"items\":[{\"productoId\":1,\"cantidad\":1}]}")
                        .header("Authorization", token().bearer()).header("Idempotency-Key", "clave-caido-0001"))
                        .andReturn());
    }
}
