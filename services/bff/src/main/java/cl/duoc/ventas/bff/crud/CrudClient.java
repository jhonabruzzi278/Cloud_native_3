package cl.duoc.ventas.bff.crud;

import cl.duoc.ventas.bff.config.BffProperties;
import cl.duoc.ventas.bff.config.CorrelacionFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.http.HttpClient;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Cliente HTTP del MS CRUD. Tiempos máximos de conexión y lectura, {@code X-Correlation-Id} y {@code X-Customer-Id}
 * en cada llamada. Un GET se repite ante un fallo transitorio (conexión, timeout, 502/503/504) con espera creciente.
 * <b>Un POST nunca se repite</b>: si el CRUD alcanzó a confirmar, repetirlo crearía otra compra; el que reintenta es
 * el cliente, con la misma {@code Idempotency-Key}.
 */
@Component
public class CrudClient {

    private static final Logger LOG = LoggerFactory.getLogger(CrudClient.class);
    private static final String CLIENTE = "X-Customer-Id";
    private static final String IDEMPOTENCIA = "Idempotency-Key";

    private static final ParameterizedTypeReference<List<CrudDtos.Producto>> PRODUCTOS = new ParameterizedTypeReference<>() { };
    private static final ParameterizedTypeReference<List<CrudDtos.Tienda>> TIENDAS = new ParameterizedTypeReference<>() { };
    private static final ParameterizedTypeReference<CrudDtos.Orden> ORDEN = new ParameterizedTypeReference<>() { };
    private static final ParameterizedTypeReference<CrudDtos.PaginaVentas> PAGINA = new ParameterizedTypeReference<>() { };
    private static final ParameterizedTypeReference<CrudDtos.VentaConHistorial> VENTA = new ParameterizedTypeReference<>() { };

    private final RestClient http;
    private final int intentosGet;

    public CrudClient(RestClient.Builder builder, BffProperties props) {
        BffProperties.Crud crud = props.crud();
        HttpClient jdk = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(crud.connectTimeout())
                .build();
        JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(jdk);
        fabrica.setReadTimeout(crud.readTimeout());
        this.http = builder
                .baseUrl(crud.url())
                .requestFactory(fabrica)
                .requestInterceptor((request, body, execution) -> {
                    String correlationId = MDC.get(CorrelacionFilter.MDC_KEY);
                    if (correlationId != null) {
                        request.getHeaders().set(CorrelacionFilter.HEADER, correlationId);
                    }
                    return execution.execute(request, body);
                })
                .build();
        this.intentosGet = Math.max(1, crud.intentosGet());
    }

    public List<CrudDtos.Producto> productos() {
        return conReintentos("productos", () -> get("/api/productos", Map.of(), null, PRODUCTOS));
    }

    public List<CrudDtos.Tienda> tiendas() {
        return conReintentos("tiendas", () -> get("/api/tiendas", Map.of(), null, TIENDAS));
    }

    public CrudDtos.Orden orden(String cliente, UUID ordenId) {
        return conReintentos("orden", () -> get("/api/ordenes/{id}", Map.of("id", ordenId), cliente, ORDEN));
    }

    public CrudDtos.PaginaVentas ventasDelCliente(String cliente, int page, int size) {
        return conReintentos("mis-ventas", () -> get("/api/ventas?page={page}&size={size}",
                Map.of("page", page, "size", size), cliente, PAGINA));
    }

    public CrudDtos.VentaConHistorial venta(String cliente, UUID eventId) {
        return conReintentos("venta", () -> get("/api/ventas/{id}", Map.of("id", eventId), cliente, VENTA));
    }

    public CrudDtos.PaginaVentas procesadas(int page, int size, String store, Instant from, Instant to) {
        UriComponentsBuilder plantilla = UriComponentsBuilder.fromPath("/api/ventas/procesadas")
                .queryParam("page", "{page}").queryParam("size", "{size}");
        Map<String, Object> valores = new HashMap<>(Map.of("page", page, "size", size));
        // Los valores van como variables: se codifican completos (una tienda con & o + no rompe la URL).
        if (store != null) {
            plantilla.queryParam("store", "{store}");
            valores.put("store", store);
        }
        if (from != null) {
            plantilla.queryParam("from", "{from}");
            valores.put("from", from.toString());
        }
        if (to != null) {
            plantilla.queryParam("to", "{to}");
            valores.put("to", to.toString());
        }
        String uri = plantilla.build().toUriString();
        return conReintentos("panel", () -> get(uri, valores, null, PAGINA));
    }

    /** Un solo intento, siempre. */
    public CrudDtos.OrdenCreada checkout(String cliente, String idempotencyKey, CrudDtos.Checkout pedido) {
        try {
            return http.post().uri("/api/ordenes")
                    .header(CLIENTE, cliente)
                    .header(IDEMPOTENCIA, idempotencyKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(pedido)
                    .exchange((request, response) -> {
                        if (response.getStatusCode().is2xxSuccessful()) {
                            boolean repetida = "true".equals(response.getHeaders().getFirst("Idempotent-Replayed"));
                            return new CrudDtos.OrdenCreada(response.bodyTo(ORDEN), repetida);
                        }
                        throw error(response.getStatusCode(), detalle(response));
                    });
        } catch (ResourceAccessException e) {
            throw new CrudErrores.NoDisponible("CRUD sin respuesta en el checkout: " + e.getMessage(), false, e);
        }
    }

    private <T> T get(String uri, Map<String, ?> valores, String cliente, ParameterizedTypeReference<T> tipo) {
        try {
            return http.get().uri(uri, valores)
                    .headers(h -> {
                        if (cliente != null) {
                            h.set(CLIENTE, cliente);
                        }
                    })
                    .exchange((request, response) -> {
                        if (response.getStatusCode().is2xxSuccessful()) {
                            return response.bodyTo(tipo);
                        }
                        throw error(response.getStatusCode(), detalle(response));
                    });
        } catch (ResourceAccessException e) {
            throw new CrudErrores.NoDisponible("CRUD sin respuesta: " + e.getMessage(), true, e);
        }
    }

    private <T> T conReintentos(String operacion, Supplier<T> llamada) {
        for (int intento = 1; ; intento++) {
            try {
                return llamada.get();
            } catch (CrudErrores.NoDisponible e) {
                if (!e.reintentable() || intento >= intentosGet) {
                    LOG.warn("CRUD no disponible operacion={} intentos={} causa={}", operacion, intento, e.getMessage());
                    throw e;
                }
                LOG.info("reintento GET al CRUD operacion={} intento={} causa={}", operacion, intento + 1, e.getMessage());
                esperar(200L * intento);
            }
        }
    }

    private static RuntimeException error(HttpStatusCode status, String detalle) {
        int codigo = status.value();
        if (status.is4xxClientError()) {
            return new CrudErrores.Rechazo(codigo, detalle);
        }
        return new CrudErrores.NoDisponible("CRUD respondió " + codigo, codigo == 502 || codigo == 503 || codigo == 504,
                null);
    }

    private static String detalle(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            ProblemDetail problema = response.bodyTo(ProblemDetail.class);
            if (problema != null && problema.getDetail() != null) {
                return problema.getDetail();
            }
        } catch (RuntimeException e) {
            // El cuerpo no era problem+json: se usa el mensaje genérico.
        }
        return "La solicitud no se pudo procesar.";
    }

    private static void esperar(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CrudErrores.NoDisponible("interrumpido", false, e);
        }
    }
}
