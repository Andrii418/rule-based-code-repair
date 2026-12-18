package System;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import java.util.List;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;

/** Sprawdza automatyczne naprawy, sugestie, zakresy podświetlenia i raportowane diagnozy. */
class RepairEngineTest {
    private final RepairEngine engine = new RepairEngine();

    @Test void repairsMissingSemicolon() {
        var r = engine.repair("class Demo { int run() { int x = 1\n return x; } }");
        assertTrue(r.source().contains("int x = 1;"));
        assertTrue(r.diagnostics().isEmpty());
    }

    @ParameterizedTest
    @MethodSource("unicodeRepairCases")
    void repairsCodeAfterSupplementaryUnicode(String input, String expected) {
        var result = engine.repair(input);

        assertEquals(expected, result.source(), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.toString());
    }

    private static Stream<Arguments> unicodeRepairCases() {
        // Emoji zajmuje dwie jednostki UTF-16, więc ujawnia pomyłki przy przeliczaniu pozycji z ANTLR.
        String header = "class Demo { /* 😀 */ ";
        return Stream.of(
                Arguments.of(header + "int run() { int n = 1\r\nreturn n; } }",
                        header + "int run() { int n = 1;\r\nreturn n; } }"),
                Arguments.of(header + "int run(int x) { if (x == 1) { return 2; else { return 3; } } }",
                        header + "int run(int x) { if (x == 1) { return 2; } else { return 3; } } }"),
                Arguments.of(header + "void run() { int i = 3; do { i--; while (i >= 1); } }",
                        header + "void run() { int i = 3; do { i--; } while (i >= 1); } }"),
                Arguments.of(header + "void run() { int i = 3; i-; } }",
                        header + "void run() { int i = 3; i--; } }")
        );
    }
    @Test void repairsAssignmentCondition() {
        var r = engine.repair("class Demo { void run() { int x = 0; if (x = 5) { x = 2; } } }");
        assertTrue(r.source().contains("if (x == 5)"));
        assertTrue(r.suggestions().isEmpty(), r.toString());
    }

    @Test void suggestsComparisonWhenAssignmentTypeIsUnknown() {
        String input = "class Demo extends Base { void run() { if (x = 5) { return; } } }";
        var result = engine.repair(input);

        assertEquals(input, result.source(), result.toString());
        assertTrue(result.changes().isEmpty(), result.toString());
        assertEquals(1, result.suggestions().size(), result.toString());
        assertEquals("R03", result.suggestions().get(0).rule());
    }
    @Test void repairsStringEquality() {
        // R04 rozpoznaje typ String obu parametrów i zastępuje operator == wywołaniem equals.
        var r = engine.repair("class Demo { boolean run(String a, String b) { return a == b; } }");
        assertTrue(r.source().contains("a.equals(b)"));
    }

    @Test void doesNotReuseParameterTypesInAnotherMethod() {
        String input = """
                class Demo {
                    int a;
                    int b;
                    void earlier(String a, String b) {}
                    boolean same() { return a == b; }
                }
                """;

        var result = engine.repair(input);

        assertEquals(input, result.source(), result.toString());
        assertTrue(result.changes().isEmpty(), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.toString());
    }

    @Test void suggestsArrayBoundInWhileCondition() {
        String input = "class Demo { void run(int[] arr) { int i = 0; while (i <= arr.length) { int n = arr[i]; i++; } } }";
        var result = engine.repair(input);

        assertEquals(input, result.source(), result.toString());
        assertTrue(result.changes().isEmpty(), result.toString());
        assertEquals(1, result.suggestions().size(), result.toString());
        var suggestion = result.suggestions().get(0);
        assertEquals("R05", suggestion.rule());
        assertEquals(input.replace("i <= arr.length", "i < arr.length"),
                engine.applySuggestion(result, suggestion).source());
    }

    @Test void appliesOnlyTheSelectedSuggestionAndUpdatesRemainingPositions() {
        String input = """
                class Demo {
                    boolean ready;
                    int sum(int[] nums) {
                        int sum = 0;
                        /* 😀 */ if (ready = true) { sum = 1; } for (int i = 0; i <= nums.length; i++) { sum = sum + nums[i]; }
                        return sum;
                    }
                }
                """;
        var result = engine.repair(input);

        assertEquals(input, result.source(), result.toString());
        assertTrue(result.changes().isEmpty(), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.toString());
        assertEquals(List.of("R03", "R05"),
                result.suggestions().stream().map(RepairEngine.Suggestion::rule).toList());

        // Wstawienie drugiego znaku = przesuwa kolumnę niewybranej sugestii R05 o jedną pozycję.
        var updated = engine.applySuggestion(result, result.suggestions().get(0));
        String withComparison = input.replace("ready = true", "ready == true");
        assertEquals(withComparison, updated.source(), updated.toString());
        assertEquals(1, updated.changes().size(), updated.toString());
        assertEquals("R03", updated.changes().get(0).rule());
        assertEquals(1, updated.suggestions().size(), updated.toString());
        assertEquals(result.suggestions().get(1).column() + 1, updated.suggestions().get(0).column());

        var completed = engine.applySuggestion(updated, updated.suggestions().get(0));
        assertEquals(withComparison.replace("i <= nums.length", "i < nums.length"), completed.source());
        assertEquals(List.of("R03", "R05"),
                completed.changes().stream().map(RepairEngine.Change::rule).toList());
        assertTrue(completed.suggestions().isEmpty(), completed.toString());
    }

    @Test void doesNotSuggestArrayBoundInForUpdate() {
        String input = "class Demo { void run(int[] arr) { int i = 0; for (;; i <= arr.length) { return; } } }";
        var result = engine.repair(input);

        assertEquals(input, result.source(), result.toString());
        assertTrue(result.suggestions().isEmpty(), result.toString());
    }

    @Test void highlightsBothTheRewrittenComparisonAndTheInsertedSemicolon() {
        String input = "class Demo { /* 😀 */ boolean same(String a, String b) { return a == b\r\n} }";
        var result = engine.repair(input);

        int comparison = result.source().indexOf("a.equals(b)");
        int semicolon = result.source().indexOf(';');
        assertTrue(comparison >= 0 && semicolon == comparison + "a.equals(b)".length(), result.toString());
        assertEquals(List.of(
                new RepairEngine.Highlight(comparison, semicolon, result.changes().get(1)),
                new RepairEngine.Highlight(semicolon, semicolon + 1, result.changes().get(0))
        ), result.highlights());
    }

    @Test void movesAHighlightWhenApplyingAnEarlierSuggestionOnTheSameLine() {
        String input = "class Demo { void run(int[] arr) { int i = 0\nwhile (i <= arr.lenght) { int n = arr[i]; i++; } } }";
        var result = engine.repair(input);

        assertEquals(2, result.highlights().size(), result.toString());
        var semicolon = result.highlights().get(0);
        var typo = result.highlights().get(1);
        assertEquals("R07", typo.change().rule());
        assertEquals("length", result.source().substring(typo.start(), typo.end()));

        var updated = engine.applySuggestion(result, result.suggestions().get(0));
        int comparison = updated.source().indexOf('<');
        assertTrue(comparison >= 0, updated.toString());
        assertEquals("R05", updated.changes().get(2).rule());
        assertEquals(List.of(
                semicolon,
                new RepairEngine.Highlight(comparison, comparison + 1, updated.changes().get(2)),
                new RepairEngine.Highlight(typo.start() - 1, typo.end() - 1, typo.change())
        ), updated.highlights());
        assertEquals("length", updated.source().substring(typo.start() - 1, typo.end() - 1));
    }

    @Test void unchangedAndIdempotent() {
        String input = "class Demo { int run() { return 1; } }";
        var r = engine.repair(input);
        assertEquals(input, r.source());
        assertTrue(r.changes().isEmpty());
        assertTrue(engine.repair(r.source()).changes().isEmpty());
    }

    @Test void reportsAutomaticRepairRemainingAfterLimit() {
        String repeatedAssignment = "if (x = 0) { x++; } ".repeat(11);
        var result = engine.repair("class Demo { void run() { int x = 0; " + repeatedAssignment + "} }");

        assertEquals(10, result.changes().size(), result.toString());
        assertTrue(result.source().contains("if (x = 0)"), result.toString());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("limit 10") && d.contains("R03")),
                result.toString());

        // Kolejne uruchomienie może dokończyć naprawę z nowym limitem zmian.
        var finished = engine.repair(result.source());
        assertEquals(1, finished.changes().size(), finished.toString());
        assertTrue(finished.diagnostics().isEmpty(), finished.toString());
    }

    @Test void reportsSyntaxErrorRemainingAfterLimit() {
        StringBuilder input = new StringBuilder("class Demo {\n");
        for (int field = 1; field <= 11; field++) {
            input.append("int field").append(field).append(" = 0\n");
        }
        input.append("int last = 0;\n}");

        var result = engine.repair(input.toString());

        assertEquals(10, result.changes().size(), result.toString());
        assertTrue(result.source().contains("field11 = 0\n"), result.toString());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("limit 10") && d.contains("missing ';'")),
                result.toString());
    }

    @Test void doesNotReportLimitWhenOnlySuggestionsRemain() {
        String repeatedAssignment = "if (x = 0) { x++; } ".repeat(10);
        String input = "class Demo { void run() { int x = 0; boolean ready; "
                + repeatedAssignment + "if (ready = true) { x++; } } }";

        var result = engine.repair(input);

        assertEquals(10, result.changes().size(), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.toString());
        assertEquals(List.of("R03"), result.suggestions().stream().map(RepairEngine.Suggestion::rule).toList());
    }

    private static final String REALISTIC = "package javalearning;\n"
            + "public class Main {\n"
            + "  public static void main(String args[]) {\n"
            + "    int i = 3;\n"
            + "    do { System.out.println(i); i--; } while (i >= 1);\n"
            + "  }\n"
            + "}\n";

    @Test void acceptsScreenshotStyleProgram() {
        var result = engine.repair(REALISTIC);
        assertEquals(REALISTIC, result.source());
        assertTrue(result.diagnostics().isEmpty());
    }

    @Test void repairsMissingSemicolonInScreenshotStyleProgram() {
        var result = engine.repair(REALISTIC.replace("int i = 3;", "int i = 3"));
        assertTrue(result.source().contains("int i = 3;"));
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
    }

    @Test void repairsMissingFinalBrace() {
        var result = engine.repair(REALISTIC.substring(0, REALISTIC.lastIndexOf('}')));
        assertTrue(result.source().trim().endsWith("}"));
        assertTrue(result.changes().stream().anyMatch(c -> c.rule().equals("R02")), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
    }

    @Test void repairsSingleMinusInDecrement() {
        var result = engine.repair(REALISTIC.replace("i--;", "i-;"));
        assertTrue(result.source().contains("i--;"));
        assertTrue(result.changes().stream().anyMatch(c -> c.rule().equals("R10")));
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
    }

    @Test void repairsThreeErrorsTogether() {
        String input = REALISTIC.replace("int i = 3;", "int i = 3")
                .replace("i--;", "i-;");
        input = input.substring(0, input.lastIndexOf('}'));
        var result = engine.repair(input);
        assertTrue(result.source().contains("int i = 3;"), result.toString());
        assertTrue(result.source().contains("i--;"), result.toString());
        assertTrue(result.changes().stream().anyMatch(c -> c.rule().equals("R02")), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
    }

    @Test void repairsMissingDoBlockBrace() {
        var result = engine.repair(REALISTIC.replace("i--; } while", "i--; while"));
        assertTrue(result.source().contains("i--; } while"), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
    }

    @Test void repairsMissingClassOpeningBrace() {
        var result = engine.repair("class Demo int run() { return 1; } }");
        assertTrue(result.source().contains("class Demo {"), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
    }

    @Test void repairsMissingMethodOpeningBrace() {
        var result = engine.repair("class Demo { int run() return 1; } }");
        assertTrue(result.source().contains("int run() {"), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
    }

    @Test void repairsMissingBraceBeforeElse() {
        var result = engine.repair("class Demo { int run(int x) { if (x == 1) { return 2; else { return 3; } } }");
        assertTrue(result.source().contains("return 2; } else"), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
    }

    @Test void doesNotWrapValidIfWithoutBraces() {
        String input = "class Demo { int run(int x) { if (x == 1) return 2; else return 3; } }";
        var result = engine.repair(input);
        assertEquals(input, result.source());
        assertTrue(result.changes().isEmpty());
    }

    @Test void repairsTwoMissingClosingBracesAtEnd() {
        var result = engine.repair("class Demo { int run() { return 1;");
        // Jedna zmiana R02 obejmuje obie klamry, a każda z nich ma osobne podświetlenie.
        assertEquals(1, result.changes().stream().filter(c -> c.rule().equals("R02")).count(), result.toString());
        assertTrue(result.source().trim().endsWith("}\n}"), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
        assertEquals(List.of("}", "}"), result.highlights().stream()
                .map(highlight -> result.source().substring(highlight.start(), highlight.end())).toList());
        assertTrue(result.highlights().stream().allMatch(highlight -> "R02".equals(highlight.change().rule())));
    }

    @Test void repairsLowercaseStringType() {
        var result = engine.repair("class Demo { string name; }");
        assertTrue(result.source().contains("String name;"), result.toString());
        assertTrue(result.changes().stream().anyMatch(c -> c.rule().equals("R06")));
    }

    @Test void doesNotRenameVariableCalledString() {
        String input = "class Demo { int run() { int string = 1; return string; } }";
        assertEquals(input, engine.repair(input).source());
    }

    @Test void repairsArrayLengthTypo() {
        var result = engine.repair("class Demo { int run(int[] arr) { return arr.lenght; } }");
        assertTrue(result.source().contains("arr.length"), result.toString());
        assertTrue(result.changes().stream().anyMatch(c -> c.rule().equals("R07")));
    }

    @Test void doesNotChangeLengthLikeFieldOnNonArray() {
        String input = "class Demo { int run(int arr) { return arr.lenght; } }";
        assertEquals(input, engine.repair(input).source());
    }

    @Test void declaresUnknownVariableWhenLiteralTypeIsClear() {
        var result = engine.repair("class Demo { void run() { x = 5; } }");
        assertTrue(result.source().contains("int x; x = 5;"), result.toString());
        assertTrue(result.changes().stream().anyMatch(c -> c.rule().equals("R08")));
    }

    @Test void recognizesFieldDeclaredAfterMethod() {
        String input = """
                class Demo {
                    void run() { value = 5; }
                    int value;
                }
                """;

        var result = engine.repair(input);

        assertEquals(input, result.source(), result.toString());
        assertTrue(result.changes().isEmpty(), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.toString());
    }

    @Test void doesNotGuessTypeFromAnotherVariable() {
        String input = "class Demo { void run(int y) { x = y; } }";
        var result = engine.repair(input);
        assertEquals(input, result.source());
        assertTrue(result.changes().stream().noneMatch(c -> c.rule().equals("R08")));
    }

    @Test void doesNotDeclareVariableForIfCondition() {
        var result = engine.repair("class Demo { void run() { if (x = 5) { return; } } }");
        assertTrue(result.changes().stream().noneMatch(c -> c.rule().equals("R08")), result.toString());
    }

    @Test void reportsMissingReturnWithoutInventingValue() {
        String input = "class Demo { int run() { int x = 1; } }";
        var result = engine.repair(input);
        assertEquals(input, result.source());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("R09")), result.toString());
    }
}
