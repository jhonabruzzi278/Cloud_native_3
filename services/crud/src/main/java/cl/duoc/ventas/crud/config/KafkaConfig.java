package cl.duoc.ventas.crud.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
public class KafkaConfig {

    /**
     * Un mensaje que no se puede aplicar por un fallo transitorio (PostgreSQL caído) se reintenta sin límite y con
     * espera creciente: no se confirma el offset y no se pierde el resultado. Los mensajes ilegibles o que no aplican
     * no llegan aquí: el listener los descarta con métrica y log, porque reintentarlos bloquearía la partición.
     */
    @Bean
    CommonErrorHandler errorHandlerResultados() {
        ExponentialBackOff backOff = new ExponentialBackOff(1_000L, 2.0);
        backOff.setMaxInterval(30_000L);
        return new DefaultErrorHandler(backOff);
    }
}
