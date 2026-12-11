package cl.duoc.ventas.crud.web;

/** Cabeceras que pone el BFF y su formato aceptado. */
public final class Cabeceras {

    private Cabeceras() { }

    /** Identidad del cliente (claim {@code oid} del access token, ya verificado por el BFF). */
    public static final String CLIENTE = "X-Customer-Id";
    /** Sin espacios: {@code ms-validador} compara la clave Kafka con {@code customerId} tal cual. */
    public static final String PATRON_CLIENTE = "[A-Za-z0-9._@-]{1,64}";

    /** Una por intento de compra: el reintento de la misma compra repite la clave. */
    public static final String IDEMPOTENCIA = "Idempotency-Key";
    public static final String PATRON_IDEMPOTENCIA = "[A-Za-z0-9._:-]{8,100}";
}
