package cl.duoc.ventas.bff;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * BFF de ventas. Da a la SPA un contrato a la medida de sus vistas (catálogo, checkout, mis compras, panel),
 * vuelve a verificar el access token de Entra ID aunque API Gateway ya lo haya hecho, saca la identidad del cliente
 * del claim {@code oid} y llama al MS CRUD. No conoce Kafka ni la base de datos y no calcula totales ni estados.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class BffApplication {

    public static void main(String[] args) {
        SpringApplication.run(BffApplication.class, args);
    }
}
