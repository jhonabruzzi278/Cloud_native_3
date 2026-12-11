package cl.duoc.ventas.bff;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BFF-02: el BFF no tiene dominio de ventas. No conoce Kafka ni la base de datos (ni en su código ni en su
 * classpath) y solo el paquete {@code crud} habla HTTP con el CRUD.
 */
class ArquitecturaTest {

    private static final JavaClasses CLASES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("cl.duoc.ventas.bff");

    @Test
    void noDependeDeKafkaNiDeLaBaseDeDatos() {
        noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("org.apache.kafka..", "org.springframework.kafka..", "java.sql..", "javax.sql..",
                        "org.springframework.jdbc..", "org.postgresql..")
                .check(CLASES);
    }

    @Test
    void kafkaYJdbcNoEstanNiSiquieraEnElClasspath() {
        for (String clase : new String[] {"org.apache.kafka.clients.producer.KafkaProducer",
                "org.springframework.jdbc.core.JdbcTemplate", "org.postgresql.Driver"}) {
            assertThatThrownBy(() -> Class.forName(clase)).as(clase).isInstanceOf(ClassNotFoundException.class);
        }
    }

    @Test
    void soloElPaqueteCrudUsaElClienteHttp() {
        noClasses().that().resideOutsideOfPackage("cl.duoc.ventas.bff.crud..")
                .should().dependOnClassesThat().haveFullyQualifiedName("org.springframework.web.client.RestClient")
                .check(CLASES);
    }

    @Test
    void lasVistasNoDependenDeSeguridadNiDelClienteHttpSalvoElControlador() {
        noClasses().that().resideInAPackage("cl.duoc.ventas.bff.vista..")
                .and().doNotHaveSimpleName("VistasController")
                .should().dependOnClassesThat().resideInAnyPackage("org.springframework.security..",
                        "org.springframework.web.client..")
                .check(CLASES);
    }
}
