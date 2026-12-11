package cl.duoc.ventas.crud.config;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;

/**
 * Corta el arranque antes de crear el pool de conexiones si no llegó la contraseña de PostgreSQL. Sin esto el error
 * aparece más tarde como un fallo de autenticación que no dice qué falta.
 *
 * <p>Corre después de que Spring importa {@code configtree:/run/secrets/}, así que ve tanto el secreto montado como
 * la variable {@code DB_PASSWORD}.
 */
public final class VerificaSecretoBd implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {

    static final String MENSAJE = "Falta la contraseña de PostgreSQL: defina DB_PASSWORD o monte el secreto "
            + "db_password en /run/secrets/db_password (Docker Swarm/Compose). No se versiona en el repositorio.";

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        String password = event.getEnvironment().getProperty("spring.datasource.password");
        if (password == null || password.isBlank()) {
            throw new IllegalStateException(MENSAJE);
        }
    }
}
