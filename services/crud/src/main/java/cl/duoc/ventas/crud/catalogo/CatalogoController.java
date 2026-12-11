package cl.duoc.ventas.crud.catalogo;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
public class CatalogoController {

    private final CatalogoRepository catalogo;

    public CatalogoController(CatalogoRepository catalogo) {
        this.catalogo = catalogo;
    }

    @GetMapping("/productos")
    public List<CatalogoRepository.Producto> productos() {
        return catalogo.productosActivos();
    }

    @GetMapping("/tiendas")
    public List<CatalogoRepository.Tienda> tiendas() {
        return catalogo.tiendasActivas();
    }
}
