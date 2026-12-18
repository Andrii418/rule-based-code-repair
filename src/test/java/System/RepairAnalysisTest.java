package System;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Sprawdza diagnostykę metod i sugestie dotyczące granic pętli. */
class RepairAnalysisTest {
    private final RepairEngine engine = new RepairEngine();

    @Test void reportsWhenAPathCanReachTheEndOfANonVoidMethod() {
        // Tylko pierwsza metoda może dojść do końca bez zwrócenia wartości.
        String input = """
                class Demo {
                    int incomplete(boolean ready) { if (ready) { return 1; } }
                    int complete(boolean ready) { if (ready) { return 1; } else { return 0; } }
                    int infinite() { while (true) {} }
                }
                """;

        var result = engine.repair(input);

        assertEquals(input, result.source());
        assertEquals(1, result.diagnostics().size(), result.toString());
        assertTrue(result.diagnostics().get(0).contains("R09, linia 2:"), result.toString());
        assertTrue(result.diagnostics().get(0).contains("incomplete"), result.toString());
    }

    @Test void reportsAnIncompatibleTypeAndAnalyzesReturnsInTheOtherMethod() {
        String input = """
                class Demo {
                    void invalid() { int count = true; }
                    int maybeReturn(boolean ready) { while (ready) { return 1; } }
                }
                """;

        var result = engine.repair(input);

        // Test sprawdza wiersze obu diagnoz i porównuje tekst wyniku z tekstem wejściowym.
        assertEquals(input, result.source());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("Błąd typu, linia 2:")
                && d.contains("boolean") && d.contains("int")), result.toString());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("R09, linia 3:")), result.toString());
    }

    @Test void recognizesAnObviousPathToTheEndWhenAnExternalTypeIsMissing() {
        String input = """
                class Demo {
                    External field;
                    int incomplete(boolean ready) { if (ready) return 1; }
                    int complete(boolean ready) { if (ready) return 1; else return 0; }
                }
                """;

        var result = engine.repair(input);

        assertEquals(1, result.diagnostics().size(), result.toString());
        assertTrue(result.diagnostics().get(0).contains("R09, linia 3:"), result.toString());
    }

    @Test void ignoresInclusiveBoundsWhenTheIndexIsShiftedOrGuarded() {
        // Ocenę granicy pętli zmieniają przesunięcie indeksu, dodatkowy warunek lub aktualizacja licznika w ciele.
        String input = """
                class Demo {
                    int sum(int[] arr) {
                        int total = 0;
                        for (int i = 1; i <= arr.length; i++) { total = total + arr[i - 1]; }
                        return total;
                    }
                    void guarded(int[] arr) {
                        for (int i = 0; i <= arr.length; i++) {
                            if (i < arr.length) { arr[i] = 0; }
                        }
                    }
                    void advanced(int[] arr) {
                        int i = 0;
                        while (i <= arr.length) { i++; arr[i] = 0; }
                    }
                }
                """;

        var result = engine.repair(input);

        assertEquals(input, result.source());
        assertTrue(result.suggestions().stream().noneMatch(s -> s.rule().equals("R05")), result.toString());
    }
}
