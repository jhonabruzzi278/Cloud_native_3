package cl.duoc.ventas.bff;

import cl.duoc.ventas.bff.soporte.BffTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BFF-01: {@code openapi-bff.yaml} describe exactamente las rutas y métodos que expone el BFF, con el scope que
 * exige cada uno. Si alguien agrega un endpoint sin documentarlo (o al revés), esta prueba falla.
 */
class ContratoOpenApiTest extends BffTestBase {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapeos;

    @Test
    @SuppressWarnings("unchecked")
    void elContratoYLosControladoresCoinciden() throws Exception {
        Map<String, Object> doc;
        try (InputStream in = getClass().getResourceAsStream("/openapi-bff.yaml")) {
            doc = new Yaml().load(in);
        }
        Set<String> documentadas = new TreeSet<>();
        Map<String, Map<String, Object>> paths = (Map<String, Map<String, Object>>) doc.get("paths");
        paths.forEach((ruta, metodos) -> metodos.forEach((metodo, operacion) -> {
            documentadas.add(metodo.toUpperCase() + " " + normalizar(ruta));
            var seguridad = (java.util.List<Map<String, java.util.List<String>>>) ((Map<String, Object>) operacion).get("security");
            String scope = seguridad.getFirst().get("entra").getFirst();
            assertThat(scope).as(metodo + " " + ruta)
                    .isEqualTo(metodo.equals("post") ? "ventas.crear" : "ventas.leer");
        }));

        Set<String> implementadas = new TreeSet<>();
        mapeos.getHandlerMethods().forEach((info, handler) -> {
            if (!handler.getBeanType().getPackageName().startsWith("cl.duoc.ventas.bff")) {
                return;
            }
            info.getPatternValues().forEach(patron -> info.getMethodsCondition().getMethods()
                    .forEach(m -> implementadas.add(m.name() + " " + normalizar(patron))));
        });

        assertThat(implementadas).isNotEmpty().isEqualTo(documentadas);
    }

    private static String normalizar(String ruta) {
        return ruta.replaceAll("\\{[^}]+}", "{}");
    }
}
