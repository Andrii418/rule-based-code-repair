package System;

import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ExtendedSyntaxTest {
    private static final String FILTER_EXAMPLE = """
            package example;

            import example.web.Filter;
            import example.web.Request;
            import java.io.*;

            @Component
            @RequiredArgsConstructor
            public class Example extends Filter {
                private final Service service;

                @Override
                protected void run(@NonNull Request request) throws IOException, example.web.OtherException {
                    String header = request.header();
                    if (header == null || !header.startsWith("demo")) {
                        return;
                    }
                    try {
                        Result result = new Result(header);
                        result.setDetails(new example.web.Details().build(request));
                    } catch (Exception e) {
                        service.report(e);
                    }
                }
            }
            """;

    private final RepairEngine engine = new RepairEngine();

    @Test void parsesClassWithImportsAndLeavesItUnchanged() {
        assertUnchanged(FILTER_EXAMPLE);
    }

    @Test void repairsMissingSemicolonInExtendedSyntax() {
        String input = FILTER_EXAMPLE.replace("String header = request.header();", "String header = request.header()");
        var result = engine.repair(input);
        assertTrue(result.diagnostics().isEmpty(), result.toString());
        assertEquals(FILTER_EXAMPLE, result.source());
        assertEquals(List.of("R01"), result.changes().stream().map(RepairEngine.Change::rule).toList());
    }

    @Test void repairsMissingBraceAfterThrowsClause() {
        String input = FILTER_EXAMPLE.replace("example.web.OtherException {", "example.web.OtherException");
        var result = engine.repair(input);
        assertTrue(result.diagnostics().isEmpty(), result.toString());
        assertEquals(List.of("R02"), result.changes().stream().map(RepairEngine.Change::rule).toList());
        assertEquals(FILTER_EXAMPLE.replace("example.web.OtherException {\n        String",
                "example.web.OtherException\n        { String"), result.source());
    }

    @Test void repairsLowercaseStringTypeAfterAnnotation() {
        var result = engine.repair("class Demo { void run(@NonNull string name) {} }");
        assertTrue(result.diagnostics().isEmpty(), result.toString());
        assertEquals("class Demo { void run(@NonNull String name) {} }", result.source());
        assertEquals(List.of("R06"), result.changes().stream().map(RepairEngine.Change::rule).toList());
    }

    @Test void leavesDeclaredOrImportedTypeNamedStringUnchanged() {
        assertUnchanged("class string { string next; }");
        assertUnchanged("import example.string; class Demo { string value; }");
        assertUnchanged("import example.*; class Demo { string value; }");
    }

    @Test void doesNotAddLocalDeclarationForPossiblyInheritedOrImportedField() {
        assertUnchanged("class Demo extends Base { void run() { enabled = true; } }");
        assertUnchanged("import static example.Flags.enabled; class Demo { void run() { enabled = true; } }");
    }

    @Test void reportsInvalidCharacterWithoutAbortingRepair() {
        String input = "class Demo { void run() { # } }";
        var result = engine.repair(input);
        assertEquals(input, result.source());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.contains("Błąd leksykalny")), result.toString());
    }

    @Test void groupsNegatedCallBeforeLogicalOperatorsAndAssignment() {
        var tokens = new CommonTokenStream(new JavaLiteLexer(CharStreams.fromString("x = a || b && !obj.ready()")));
        var parser = new JavaLiteParser(tokens);
        var assignment = assertInstanceOf(JavaLiteParser.AssignExprContext.class, parser.expr());
        assertEquals(0, parser.getNumberOfSyntaxErrors());
        var or = assertInstanceOf(JavaLiteParser.BinaryExprContext.class, assignment.expr(1));
        assertEquals("||", or.op.getText());
        var and = assertInstanceOf(JavaLiteParser.BinaryExprContext.class, or.expr(1));
        assertEquals("&&", and.op.getText());
        var not = assertInstanceOf(JavaLiteParser.NotExprContext.class, and.expr(1));
        assertInstanceOf(JavaLiteParser.MethodCallExprContext.class, not.expr());
    }

    private void assertUnchanged(String input) {
        var result = engine.repair(input);
        assertEquals(input, result.source(), result.toString());
        assertTrue(result.changes().isEmpty(), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.toString());
    }
}
