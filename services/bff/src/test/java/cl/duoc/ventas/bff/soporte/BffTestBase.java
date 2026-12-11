package cl.duoc.ventas.bff.soporte;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * BFF completo (seguridad real, cliente HTTP real) contra el JWKS de {@link TokensDePrueba} y el
 * {@link CrudFalso}. El issuer se deriva del tenant como en producción; solo el JWKS apunta al servidor local.
 */
@SpringBootTest(properties = {
        "bff.crud.connect-timeout=1s",
        "bff.crud.read-timeout=1s",
        "bff.crud.intentos-get=3",
        "LOG_FORMAT=logstash"
})
@AutoConfigureMockMvc
public abstract class BffTestBase {

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("bff.jwt.tenant-id", () -> TokensDePrueba.TENANT);
        registry.add("bff.jwt.audiencia", () -> TokensDePrueba.API);
        registry.add("bff.jwt.jwks-uri", TokensDePrueba::jwksUri);
        registry.add("bff.crud.url", CrudFalso::url);
    }

    @Autowired
    protected MockMvc mvc;

    @BeforeEach
    void reiniciarCrud() {
        CrudFalso.reiniciar();
        CrudFalso.responder("GET", "/api/productos", CrudFalso.Respuesta.json(200, CrudFalso.fixture("productos.json")));
        CrudFalso.responder("GET", "/api/tiendas", CrudFalso.Respuesta.json(200, CrudFalso.fixture("tiendas.json")));
    }

    protected static String checkoutJson() {
        return "{\"tiendaId\":\"paris-online\",\"medioPago\":\"débito\",\"items\":["
                + "{\"productoId\":1,\"cantidad\":2},{\"productoId\":7,\"cantidad\":1}]}";
    }
}
