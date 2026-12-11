package cl.duoc.ventas.crud.config;

import cl.duoc.ventas.crud.CrudApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/** CRUD-17: sin contraseña de BD el arranque se corta con un mensaje que dice qué falta. */
class ArranqueSinSecretoTest {

    /** El fallo es el esperado: sin esto el log del build muestra su traza completa. */
    private static final String SIN_TRAZA = "--logging.level.org.springframework.boot.SpringApplication=OFF";

    @Test
    void sinContrasenaElArranqueFallaConMensajeClaro() {
        SpringApplication app = CrudApplication.crear();
        app.setWebApplicationType(WebApplicationType.NONE);

        assertThatThrownBy(() -> app.run("--spring.datasource.password=", SIN_TRAZA))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB_PASSWORD")
                .hasMessageContaining("/run/secrets/db_password");
    }

    /**
     * El secreto montado como archivo (Docker secret) se lee como contraseña. El arranque falla después, al
     * conectar a una BD que no existe, pero ya no por falta de contraseña.
     */
    @Test
    void elSecretoMontadoComoArchivoSeUsaComoContrasena(@TempDir Path secretos) throws Exception {
        Files.writeString(secretos.resolve("db_password"), "clave-de-prueba");
        SpringApplication app = CrudApplication.crear();
        app.setWebApplicationType(WebApplicationType.NONE);

        Throwable error = catchThrowable(() -> app.run(
                "--spring.config.import=optional:configtree:" + secretos.toAbsolutePath() + "/",
                "--spring.datasource.url=jdbc:postgresql://127.0.0.1:1/no-existe",
                "--spring.datasource.hikari.connection-timeout=250",
                "--spring.kafka.listener.auto-startup=false",
                "--ventas.outbox.habilitado=false",
                "--ventas.expiracion.habilitada=false",
                SIN_TRAZA));

        assertThat(error).isNotNull();
        assertThat(error).hasStackTraceContaining("127.0.0.1");
        assertThat(error).hasMessageNotContaining(VerificaSecretoBd.MENSAJE);
    }
}
