package System;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RepairEngineTest {
    private final RepairEngine engine = new RepairEngine();

    @Test void repairsMissingSemicolon() {
        var r = engine.repair("class Demo { int run() { int x = 1\n return x; } }");
        assertTrue(r.source().contains("int x = 1;"));
        assertTrue(r.diagnostics().isEmpty());
    }
    @Test void repairsAssignmentCondition() {
        var r = engine.repair("class Demo { void run() { int x = 0; if (x = 5) { x = 2; } } }");
        assertTrue(r.source().contains("if (x == 5)"));
    }
    @Test void repairsStringEquality() {
        var r = engine.repair("class Demo { boolean run(String a, String b) { return a == b; } }");
        assertTrue(r.source().contains("a.equals(b)"));
    }
    @Test void repairsArrayBound() {
        var r = engine.repair("class Demo { void run(int[] arr) { int i = 0; while (i <= arr.length) { i = i + 1; } } }");
        assertTrue(r.source().contains("i < arr.length"));
    }
    @Test void unchangedAndIdempotent() {
        String input = "class Demo { int run() { return 1; } }";
        var r = engine.repair(input);
        assertEquals(input, r.source());
        assertTrue(r.changes().isEmpty());
        assertTrue(engine.repair(r.source()).changes().isEmpty());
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
        assertEquals(1, result.changes().stream().filter(c -> c.rule().equals("R02")).count(), result.toString());
        assertTrue(result.source().trim().endsWith("}\n}"), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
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
