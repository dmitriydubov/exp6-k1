package com.example.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Reads the production sources and checks rules that a compiler does not see: time sources and layer imports.
 */
class SourceRulesTest {

    private static final Path MAIN = Path.of("src/main/java/com/example/billing");

    @Test
    @Tag("risk-time")
    @DisplayName("AC-39: production code reads time only from the Clock bean")
    void timeComesFromClock() {
        Pattern wallClock = Pattern.compile("\\b(Instant|LocalDate|LocalDateTime|OffsetDateTime|ZonedDateTime)\\.now\\("
                + "|System\\.currentTimeMillis\\(|System\\.nanoTime\\(|Clock\\.systemDefaultZone\\(");

        assertEquals(List.of(), offenders(MAIN, wallClock));
        assertEquals(1, matches(MAIN.resolve("config/PersistenceConfiguration.java"), "Clock.systemUTC()"));
    }

    @Test
    @DisplayName("AC-40: domain has no Spring, Jackson, JDBC or HTTP imports")
    void domainIsFrameworkFree() {
        Pattern forbidden = Pattern.compile("^import (org\\.springframework|tools\\.jackson|com\\.fasterxml|java\\.sql"
                + "|javax\\.sql|java\\.net|jakarta)\\.", Pattern.MULTILINE);

        assertEquals(List.of(), offenders(MAIN.resolve("domain"), forbidden));
    }

    @Test
    @DisplayName("AC-40: HTTP client and JSON stay in adapters; application imports only transactions from Spring")
    void applicationHasNoTransportOrJson() {
        Pattern forbidden = Pattern.compile("^import (org\\.springframework\\.(?!transaction\\.annotation\\.Transactional;)"
                + "|tools\\.jackson|com\\.fasterxml|java\\.net|java\\.sql)", Pattern.MULTILINE);

        assertEquals(List.of(), offenders(MAIN.resolve("application"), forbidden));
        assertTrue(matches(MAIN.resolve("adapter/gateway/RestClientPaymentGateway.java"), "RestClient client") > 0);
    }

    @Test
    @DisplayName("AC-40: gateway orchestrators are not transactional; record writes are @Transactional methods of step beans")
    void transactionalStepsAreSeparateBeans() {
        Map<String, Integer> transactionalMethods = Map.of(
                "PaymentService.java", 0,
                "RefundService.java", 0,
                "ReconciliationService.java", 0,
                "WebhookService.java", 0,
                "PaymentOpening.java", 1,
                "PaymentSettlement.java", 2,
                "RefundOpening.java", 1,
                "RefundSettlement.java", 1,
                "WebhookProcessing.java", 1);

        transactionalMethods.forEach((file, expected) ->
                assertEquals(expected, matches(MAIN.resolve("application").resolve(file), "@Transactional"), file));
    }

    @Test
    @DisplayName("AC-40: controllers and jobs depend on services only, never on repositories or gateways")
    void controllersAndJobsOnlyDelegate() {
        Pattern forbidden = Pattern.compile("^import com\\.example\\.billing\\.(application\\.\\w*(Repository|Gateway|Query)"
                + "|adapter\\.persistence)", Pattern.MULTILINE);

        assertEquals(List.of(), offenders(MAIN.resolve("adapter/web"), forbidden));
        assertEquals(List.of(), offenders(MAIN.resolve("adapter/scheduling"), forbidden));
    }

    private static List<String> offenders(Path root, Pattern pattern) {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(file -> file.toString().endsWith(".java"))
                    .filter(file -> pattern.matcher(read(file)).find())
                    .map(Path::toString)
                    .toList();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static int matches(Path file, String text) {
        return read(file).split(Pattern.quote(text), -1).length - 1;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
