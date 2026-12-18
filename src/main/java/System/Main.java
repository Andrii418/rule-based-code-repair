package System;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import javax.swing.SwingUtilities;

/** Wybiera okno Swing lub tryb plikowy na podstawie argumentów uruchomienia. */
public final class Main {
    public static void main(String[] args) throws Exception {
        System.out.println("я тут");
        if (args.length == 0) {
            // Tworzenie okna przekazujemy do wątku obsługi zdarzeń Swinga.
            SwingUtilities.invokeLater(RepairWindow::show);
            return;
        }
        if (args.length != 2) {
            System.err.println("Użycie: mvn exec:java (okno) albo mvn exec:java -Dexec.args=\"wejscie.java wyjscie.java\"");
            System.exit(2);
        }
        // Tryb plikowy przekazuje zawartość pliku wejściowego do tego samego silnika co okno.
        String input = Files.readString(Path.of(args[0]), StandardCharsets.UTF_8);
        RepairEngine.Result result = new RepairEngine().repair(input);
        Files.writeString(Path.of(args[1]), result.source(), StandardCharsets.UTF_8);
        // Zastosowane reguły i sugestie trafiają na standardowe wyjście, a diagnostyka na wyjście błędów.
        for (RepairEngine.Change c : result.changes())
            System.out.printf("%s, linia %d: %s%n", c.rule(), c.line(), c.explanation());
        for (RepairEngine.Suggestion suggestion : result.suggestions())
            System.out.printf("Sugestia %s. %s%n", suggestion, suggestion.explanation());
        for (String d : result.diagnostics()) System.err.println(d);
        System.out.printf("Zapisano %s; liczba zmian: %d%n", args[1], result.changes().size());
        // Kod 1 sygnalizuje błąd lub przerwanie automatycznej naprawy.
        if (result.diagnostics().stream().anyMatch(d -> !d.startsWith("Ostrzeżenie"))) System.exit(1);
    }
}
