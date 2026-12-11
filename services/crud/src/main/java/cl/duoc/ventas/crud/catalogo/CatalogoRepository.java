package cl.duoc.ventas.crud.catalogo;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Repository
public class CatalogoRepository {

    public record Producto(long id, String nombre, String categoria, int precioClp) { }

    public record Tienda(String id, String nombre, String formato, String ciudad) {
        /** Canal de venta del contrato: igual que el generador anterior. */
        public String canal() {
            return "online".equals(formato) ? "web" : "presencial";
        }
    }

    private final JdbcClient jdbc;

    public CatalogoRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Producto> productosActivos() {
        return jdbc.sql("SELECT id, nombre, categoria, precio_clp FROM producto WHERE activo ORDER BY id")
                .query(Producto.class).list();
    }

    /** Solo productos activos: uno inactivo o inexistente no aparece en el mapa. */
    public Map<Long, Producto> productosActivos(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("SELECT id, nombre, categoria, precio_clp FROM producto WHERE activo AND id IN (:ids)")
                .param("ids", ids)
                .query(Producto.class).list().stream()
                .collect(Collectors.toMap(Producto::id, Function.identity()));
    }

    public List<Tienda> tiendasActivas() {
        return jdbc.sql("SELECT id, nombre, formato, ciudad FROM tienda WHERE activa ORDER BY id")
                .query(Tienda.class).list();
    }

    public Optional<Tienda> tiendaActiva(String id) {
        return jdbc.sql("SELECT id, nombre, formato, ciudad FROM tienda WHERE activa AND id = :id")
                .param("id", id)
                .query(Tienda.class).optional();
    }
}
