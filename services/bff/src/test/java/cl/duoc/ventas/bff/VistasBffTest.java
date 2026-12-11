package cl.duoc.ventas.bff;

import cl.duoc.ventas.bff.soporte.BffTestBase;
import cl.duoc.ventas.bff.soporte.CrudFalso;
import cl.duoc.ventas.bff.soporte.CrudFalso.Respuesta;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static cl.duoc.ventas.bff.soporte.TokensDePrueba.OID_A;
import static cl.duoc.ventas.bff.soporte.TokensDePrueba.OID_B;
import static cl.duoc.ventas.bff.soporte.TokensDePrueba.token;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BFF-01 (contrato propio), BFF-03 (identidad desde el token) y BFF-04 (aislamiento entre clientes), con las
 * respuestas reales del CRUD como fixtures.
 */
class VistasBffTest extends BffTestBase {

    private static final String EVENTO = "65485f9d-f287-4697-bb76-815d4de67ecd";
    private static final String ORDEN = "1bf9db26-ad29-4381-846c-f5dbdcf62d09";

    @Test
    void elCatalogoSeAgrupaPorCategoria() throws Exception {
        String cuerpo = mvc.perform(get("/bff/catalogo").header("Authorization", token().bearer()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        List<String> categorias = JsonPath.read(cuerpo, "$.categorias[*].nombre");
        assertThat(categorias).containsExactly("ropa", "supermercado", "tecnologia");
        assertThat(JsonPath.<List<Object>>read(cuerpo, "$.categorias[0].productos")).hasSize(4);
        assertThat(JsonPath.<Integer>read(cuerpo, "$.categorias[0].productos[0].precioClp")).isEqualTo(14990);
        assertThat(JsonPath.<String>read(cuerpo, "$.tiendas[0].formato")).isNotBlank();
    }

    @Test
    void elCheckoutTraduceElPedidoYTomaElClienteDelToken() throws Exception {
        CrudFalso.responder("POST", "/api/ordenes", Respuesta.json(202, CrudFalso.fixture("orden.json"))
                .conCabecera("Idempotent-Replayed", "false"));
        // El cuerpo trae campos que la SPA no debería mandar: customerId y precios. Se ignoran.
        String cuerpo = "{\"tiendaId\":\"paris-online\",\"medioPago\":\"crédito\",\"customerId\":\"" + OID_B + "\","
                + "\"items\":[{\"productoId\":1,\"cantidad\":2,\"precioClp\":1},{\"productoId\":7,\"cantidad\":1}]}";

        MvcResult r = mvc.perform(post("/bff/checkout").contentType(MediaType.APPLICATION_JSON).content(cuerpo)
                        .header("Authorization", token().oid(OID_A).bearer())
                        .header("Idempotency-Key", "clave-vistas-0001"))
                .andExpect(status().isAccepted()).andReturn();

        CrudFalso.Peticion enviada = CrudFalso.peticiones("POST", "/api/ordenes").getFirst();
        assertThat(enviada.cabecera("X-Customer-Id")).isEqualTo(OID_A);
        assertThat(enviada.cabecera("Idempotency-Key")).isEqualTo("clave-vistas-0001");
        Map<String, Object> alCrud = JsonPath.read(enviada.cuerpo(), "$");
        assertThat(alCrud).containsOnlyKeys("tiendaId", "paymentMethod", "items");
        assertThat(alCrud).containsEntry("paymentMethod", "crédito");
        assertThat(JsonPath.<List<Map<String, Object>>>read(enviada.cuerpo(), "$.items"))
                .containsExactly(Map.of("productoId", 1, "quantity", 2), Map.of("productoId", 7, "quantity", 1));

        String vista = r.getResponse().getContentAsString();
        assertThat(r.getResponse().getHeader("Location")).isEqualTo("/bff/ordenes/" + ORDEN);
        assertThat(JsonPath.<String>read(vista, "$.seguimiento")).isEqualTo("/bff/ordenes/" + ORDEN);
        assertThat(JsonPath.<String>read(vista, "$.estadoTexto")).isEqualTo("Confirmada");
        assertThat(JsonPath.<String>read(vista, "$.lineas[0].producto")).isEqualTo("Polera algodón");
        assertThat(JsonPath.<Integer>read(vista, "$.lineas[0].cantidad")).isEqualTo(2);
        assertThat(JsonPath.<Boolean>read(vista, "$.repetida")).isFalse();
        assertThat(vista).doesNotContain("customerId").doesNotContain("quantity");
    }

    @Test
    void totalesYEstadosVienenDelCrudSinRecalcular() throws Exception {
        // Un CRUD que dijera un total "imposible" se muestra tal cual: el BFF no recalcula ni decide estados.
        String rara = CrudFalso.fixture("orden.json").replace("\"totalClp\":35970", "\"totalClp\":1")
                .replace("\"status\":\"PROCESSED\",\"ventas\"", "\"status\":\"PARTIAL\",\"ventas\"");
        CrudFalso.responder("GET", "/api/ordenes/" + ORDEN, Respuesta.json(200, rara));

        mvc.perform(get("/bff/ordenes/{id}", ORDEN).header("Authorization", token().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClp").value(1))
                .andExpect(jsonPath("$.estado").value("PARTIAL"))
                .andExpect(jsonPath("$.estadoTexto").value("Confirmada en parte"));
    }

    @Test
    void misVentasUneEstadoEHistorialYCadaClienteVeLoSuyo() throws Exception {
        // El CRUD falso se comporta como el real: solo el dueño ve la venta; los demás reciben 404.
        CrudFalso.responder("GET", "/api/ventas/" + EVENTO, p -> OID_A.equals(p.cabecera("X-Customer-Id"))
                ? Respuesta.json(200, CrudFalso.fixture("venta-con-historial.json"))
                : Respuesta.json(404, CrudFalso.fixture("error-404.json")));

        String deA = mvc.perform(get("/bff/mis-ventas/{id}", EVENTO).header("Authorization", token().oid(OID_A).bearer()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(deA, "$.venta.estado")).isEqualTo("PROCESSED");
        assertThat(JsonPath.<List<String>>read(deA, "$.historial[*].hacia")).containsExactly("PENDING", "PROCESSED");
        assertThat(JsonPath.<List<String>>read(deA, "$.historial[*].origen"))
                .containsExactly("Compra registrada", "Procesamiento de ventas");

        MvcResult deB = mvc.perform(get("/bff/mis-ventas/{id}", EVENTO).header("Authorization", token().oid(OID_B).bearer()))
                .andExpect(status().isNotFound()).andReturn();
        assertThat(deB.getResponse().getContentAsString()).contains("no existe").doesNotContain(OID_A);

        assertThat(CrudFalso.peticiones("GET", "/api/ventas/" + EVENTO))
                .extracting(p -> p.cabecera("X-Customer-Id")).containsExactly(OID_A, OID_B);
    }

    @Test
    void laListaDeMisVentasPideSoloLasDelClienteDelToken() throws Exception {
        CrudFalso.responder("GET", "/api/ventas", Respuesta.json(200, CrudFalso.fixture("ventas-cliente.json")));

        String cuerpo = mvc.perform(get("/bff/mis-ventas").param("pagina", "0").param("tamano", "3")
                        .header("Authorization", token().oid(OID_B).bearer()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        CrudFalso.Peticion enviada = CrudFalso.peticiones("GET", "/api/ventas").getFirst();
        assertThat(enviada.cabecera("X-Customer-Id")).isEqualTo(OID_B);
        assertThat(enviada.consulta()).isEqualTo("page=0&size=3");
        assertThat(JsonPath.<List<Object>>read(cuerpo, "$.ventas")).hasSize(3);
        assertThat(JsonPath.<String>read(cuerpo, "$.ventas[0].estadoTexto")).isNotBlank();

        // Pedir las ventas de otro por parámetro no es posible: un parámetro no previsto es 400.
        mvc.perform(get("/bff/mis-ventas").param("customerId", OID_A).header("Authorization", token().oid(OID_B).bearer()))
                .andExpect(status().isBadRequest());
        assertThat(CrudFalso.peticiones("GET", "/api/ventas")).hasSize(1);
    }

    @Test
    void elPanelSoloMuestraConfirmadasSinDatosDelCliente() throws Exception {
        CrudFalso.responder("GET", "/api/ventas/procesadas", Respuesta.json(200, CrudFalso.fixture("procesadas.json")));

        String cuerpo = mvc.perform(get("/bff/panel/ventas").param("tamano", "2").param("tienda", "Paris & Co+1")
                        .param("desde", "2026-12-11T10:00:00Z")
                        .header("Authorization", token().scp("ventas.leer").bearer()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        CrudFalso.Peticion enviada = CrudFalso.peticiones("GET", "/api/ventas/procesadas").getFirst();
        // Los valores se codifican completos: una tienda con & o + no se convierte en otro parámetro.
        assertThat(enviada.consulta()).isEqualTo("page=0&size=2&store=Paris%20%26%20Co%2B1&from=2026-12-11T10%3A00%3A00Z");
        assertThat(enviada.cabecera("X-Customer-Id")).isNull();
        assertThat(JsonPath.<List<Object>>read(cuerpo, "$.ventas")).hasSize(2);
        assertThat(JsonPath.<List<String>>read(cuerpo, "$.ventas[*].procesadaEn")).allSatisfy(f -> assertThat(f).isNotBlank());
        assertThat(cuerpo).doesNotContain("customerId").doesNotContain("e2e-").doesNotContain("paymentMethod");

        for (String parametro : new String[] {"status", "estado", "customerId"}) {
            mvc.perform(get("/bff/panel/ventas").param(parametro, "PENDING").header("Authorization", token().bearer()))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/bff/panel/ventas").param("tamano", "101").header("Authorization", token().bearer()))
                .andExpect(status().isBadRequest());
        assertThat(CrudFalso.peticiones("GET", "/api/ventas/procesadas")).hasSize(1);
    }

    @Test
    void losRechazosDelCrudLleganConSuMensajeYEstado() throws Exception {
        CrudFalso.responder("POST", "/api/ordenes", Respuesta.json(422,
                "{\"title\":\"Idempotency-Key reutilizada\",\"status\":422,\"detail\":\"Esta Idempotency-Key ya se usó con otro carrito.\"}"));

        mvc.perform(post("/bff/checkout").contentType(MediaType.APPLICATION_JSON).content(checkoutJson())
                        .header("Authorization", token().bearer()).header("Idempotency-Key", "clave-vistas-0002"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value("Esta Idempotency-Key ya se usó con otro carrito."));
    }

    @Test
    void elCheckoutValidaAntesDeLlamarAlCrud() throws Exception {
        String valido = token().bearer();
        mvc.perform(post("/bff/checkout").contentType(MediaType.APPLICATION_JSON).content(checkoutJson())
                .header("Authorization", valido)).andExpect(status().isBadRequest());           // sin Idempotency-Key
        mvc.perform(post("/bff/checkout").contentType(MediaType.APPLICATION_JSON)
                .content(checkoutJson().replace("\"cantidad\":2", "\"cantidad\":101"))
                .header("Authorization", valido).header("Idempotency-Key", "clave-vistas-0003"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/bff/checkout").contentType(MediaType.APPLICATION_JSON).content("{\"items\":[]}")
                .header("Authorization", valido).header("Idempotency-Key", "clave-vistas-0004"))
                .andExpect(status().isBadRequest());
        assertThat(CrudFalso.peticiones()).isEmpty();
    }
}
