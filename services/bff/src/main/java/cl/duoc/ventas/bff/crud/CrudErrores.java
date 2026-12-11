package cl.duoc.ventas.bff.crud;

/** Fallos al llamar al CRUD, ya clasificados para la respuesta del BFF. */
public final class CrudErrores {

    private CrudErrores() { }

    /**
     * El CRUD no respondió o respondió 5xx. Se responde 503 sin detalles internos.
     *
     * @param reintentable conexión, timeout, 502, 503 o 504: un GET se puede repetir
     */
    public static final class NoDisponible extends RuntimeException {
        private final boolean reintentable;

        NoDisponible(String causa, boolean reintentable, Throwable origen) {
            super(causa, origen);
            this.reintentable = reintentable;
        }

        public boolean reintentable() {
            return reintentable;
        }
    }

    /** El CRUD rechazó la petición (400, 404, 422). Su mensaje es legible y se pasa tal cual a la SPA. */
    public static final class Rechazo extends RuntimeException {
        private final int status;

        Rechazo(int status, String detalle) {
            super(detalle);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }
}
