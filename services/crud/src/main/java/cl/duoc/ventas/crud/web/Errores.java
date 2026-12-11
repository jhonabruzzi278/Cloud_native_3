package cl.duoc.ventas.crud.web;

/** Errores de la API que se traducen a una respuesta {@code application/problem+json} en {@link ManejadorErrores}. */
public final class Errores {

    private Errores() { }

    /** 404. También se usa cuando el recurso existe pero es de otro cliente: no se revela que existe. */
    public static final class NoEncontrado extends RuntimeException {
        public NoEncontrado(String mensaje) {
            super(mensaje);
        }
    }

    /** 400 por una regla que no se expresa con anotaciones de validación. */
    public static final class SolicitudInvalida extends RuntimeException {
        public SolicitudInvalida(String mensaje) {
            super(mensaje);
        }
    }

    /** 422: la misma {@code Idempotency-Key} llegó con otro carrito. */
    public static final class IdempotenciaConflicto extends RuntimeException {
        public IdempotenciaConflicto(String mensaje) {
            super(mensaje);
        }
    }
}
