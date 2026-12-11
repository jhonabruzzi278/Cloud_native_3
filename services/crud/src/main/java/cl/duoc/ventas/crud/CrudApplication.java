package cl.duoc.ventas.crud;

import cl.duoc.ventas.crud.config.VerificaSecretoBd;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * MS CRUD de ventas. Dueño del estado de cada venta en PostgreSQL: la crea en {@code PENDING} junto a su registro
 * Outbox, la publica en {@code ventas-raw} y la cierra en {@code PROCESSED} o {@code REJECTED} al consumir los
 * resultados del pipeline. Contrato: {@code docs/contrato-eventos.md}.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class CrudApplication {

    public static void main(String[] args) {
        crear().run(args);
    }

    /** La aplicación tal como arranca en producción: falla temprano y claro si falta la contraseña de BD. */
    public static SpringApplication crear() {
        SpringApplication app = new SpringApplication(CrudApplication.class);
        app.addListeners(new VerificaSecretoBd());
        return app;
    }
}
