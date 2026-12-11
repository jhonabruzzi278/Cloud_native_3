package cl.duoc.ventas.crud.orden;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Cuerpo de {@code POST /api/ordenes}. Solo lleva qué se compra y cuánto: precios y totales que mande el cliente
 * ({@code unitPriceClp}, {@code totalClp}) se ignoran; el precio sale del catálogo. El cliente ({@code customerId})
 * no va aquí: lo pone el BFF en {@code X-Customer-Id} a partir del token.
 */
public record CheckoutRequest(
        @NotBlank @Size(max = 64) String tiendaId,
        @NotNull @Pattern(regexp = "débito|crédito|efectivo", message = "debe ser débito, crédito o efectivo")
        String paymentMethod,
        @NotNull @Size(min = 1, max = 20) List<@NotNull @Valid Linea> items) {

    public record Linea(
            @NotNull Long productoId,
            @NotNull @Min(1) @Max(100) Integer quantity) { }
}
