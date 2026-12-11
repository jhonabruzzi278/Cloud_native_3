package cl.duoc.ventas.bff.soporte;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * MS CRUD de mentira en un puerto local: responde lo que cada prueba programa y registra cada petición (método,
 * ruta, cabeceras, cuerpo) para comprobar qué mandó el BFF. Las respuestas reales del CRUD están en
 * {@code src/test/resources/crud/} (capturadas del servicio de verdad).
 */
public final class CrudFalso {

    public record Peticion(String metodo, String ruta, String consulta, Map<String, List<String>> cabeceras,
                           String cuerpo) {
        public String cabecera(String nombre) {
            return cabeceras.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(nombre))
                    .map(e -> e.getValue().getFirst()).findFirst().orElse(null);
        }
    }

    public record Respuesta(int status, String cuerpo, Map<String, String> cabeceras, long demoraMs) {
        public static Respuesta json(int status, String cuerpo) {
            String tipo = status >= 400 ? "application/problem+json" : "application/json";
            return new Respuesta(status, cuerpo, Map.of("Content-Type", tipo), 0);
        }

        public Respuesta conCabecera(String nombre, String valor) {
            Map<String, String> todas = new java.util.HashMap<>(cabeceras);
            todas.put(nombre, valor);
            return new Respuesta(status, cuerpo, todas, demoraMs);
        }

        public Respuesta conDemora(long ms) {
            return new Respuesta(status, cuerpo, cabeceras, ms);
        }
    }

    private static final List<Peticion> PETICIONES = new CopyOnWriteArrayList<>();
    private static final Map<String, Function<Peticion, Respuesta>> RUTAS = new ConcurrentHashMap<>();
    private static final HttpServer SERVIDOR = iniciar();

    private CrudFalso() { }

    public static String url() {
        return "http://localhost:" + SERVIDOR.getAddress().getPort();
    }

    public static void reiniciar() {
        PETICIONES.clear();
        RUTAS.clear();
    }

    public static void responder(String metodo, String ruta, Function<Peticion, Respuesta> respuesta) {
        RUTAS.put(metodo + " " + ruta, respuesta);
    }

    public static void responder(String metodo, String ruta, Respuesta respuesta) {
        responder(metodo, ruta, p -> respuesta);
    }

    public static List<Peticion> peticiones() {
        return List.copyOf(PETICIONES);
    }

    public static List<Peticion> peticiones(String metodo, String ruta) {
        return PETICIONES.stream().filter(p -> p.metodo().equals(metodo) && p.ruta().equals(ruta)).toList();
    }

    /** Respuesta real del CRUD guardada en {@code src/test/resources/crud/<nombre>}. */
    public static String fixture(String nombre) {
        try (InputStream in = CrudFalso.class.getResourceAsStream("/crud/" + nombre)) {
            if (in == null) {
                throw new IllegalArgumentException("no existe el fixture " + nombre);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static HttpServer iniciar() {
        try {
            HttpServer servidor = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            servidor.setExecutor(Executors.newCachedThreadPool());
            servidor.createContext("/", CrudFalso::atender);
            servidor.start();
            return servidor;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void atender(HttpExchange intercambio) throws IOException {
        String cuerpo = new String(intercambio.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Peticion peticion = new Peticion(intercambio.getRequestMethod(), intercambio.getRequestURI().getPath(),
                intercambio.getRequestURI().getRawQuery(), Map.copyOf(intercambio.getRequestHeaders()), cuerpo);
        PETICIONES.add(peticion);
        Function<Peticion, Respuesta> programada = RUTAS.get(peticion.metodo() + " " + peticion.ruta());
        Respuesta respuesta = programada != null ? programada.apply(peticion)
                : Respuesta.json(404, "{\"title\":\"No encontrado\",\"status\":404,\"detail\":\"ruta no programada\"}");
        if (respuesta.demoraMs() > 0) {
            try {
                Thread.sleep(respuesta.demoraMs());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        byte[] bytes = respuesta.cuerpo().getBytes(StandardCharsets.UTF_8);
        respuesta.cabeceras().forEach((k, v) -> intercambio.getResponseHeaders().set(k, v));
        try {
            intercambio.sendResponseHeaders(respuesta.status(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream out = intercambio.getResponseBody()) {
                    out.write(bytes);
                }
            }
        } catch (IOException e) {
            // El BFF cortó por timeout: es lo que algunas pruebas buscan.
        } finally {
            intercambio.close();
        }
    }
}
