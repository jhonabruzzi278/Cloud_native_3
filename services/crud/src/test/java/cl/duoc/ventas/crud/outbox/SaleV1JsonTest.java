package cl.duoc.ventas.crud.outbox;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** El JSON que el Outbox manda a ventas-raw tiene la forma exacta de Sale v1 que exige ms-validador. */
class SaleV1JsonTest {

    private static final List<String> CAMPOS = List.of("eventId", "eventTime", "store", "storeFormat", "city",
            "channel", "category", "product", "quantity", "unitPriceClp", "totalClp", "customerId", "paymentMethod");

    @Test
    void serializaLosCamposDelContratoEnOrdenYConEnteros() {
        JsonMapper mapper = JsonMapper.builder().build();
        SaleV1 sale = new SaleV1("16def4d8-0000-4000-8000-000000000001", "2026-12-11T13:15:54.111Z",
                "Paris Online", "online", "Santiago", "web", "ropa", "Jeans slim", 3, 34990, 104970,
                "cliente-0001", "débito");

        JsonNode json = mapper.readTree(mapper.writeValueAsString(sale));

        List<String> nombres = new ArrayList<>(json.propertyNames());
        assertThat(nombres).containsExactlyElementsOf(CAMPOS);
        for (String entero : List.of("quantity", "unitPriceClp", "totalClp")) {
            assertThat(json.get(entero).isInt()).as(entero).isTrue();
        }
        assertThat(json.get("totalClp").intValue())
                .isEqualTo(json.get("quantity").intValue() * json.get("unitPriceClp").intValue());
    }
}
