package System;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Weryfikuje kod wynikowy przez kompilację i uruchomienie samodzielnych przykładów. */
class RepairCompilationTest {
    private final RepairEngine engine = new RepairEngine();

    @TempDir Path tempDir;

    @Test void documentedRepairCompiles() throws IOException {
        String input = Files.readString(Path.of("examples", "broken.java"));
        String expected = Files.readString(Path.of("examples", "fixed.java"));

        var result = engine.repair(input);

        assertEquals(expected, result.source(), result.toString());
        assertTrue(result.diagnostics().isEmpty(), result.toString());
        compileDemo(result.source());
    }

    @Test void repairedProgramPreservesBehaviorOfUnconfirmedSuggestions() throws Exception {
        String input = """
                public class Demo {
                    public static int run() {
                        int[] nums = new int[2];
                        nums[0] = 3;
                        nums[1] = 7;
                        boolean ready = false;
                        /* 😀 */ int sum = 0
                        if (ready = true) { sum = 1; }
                        for (int i = 1; i <= nums.length; i++) {
                            sum = sum + nums[i - 1];
                        }
                        return sum;
                    }
                }
                """;

        var result = engine.repair(input);

        assertEquals(List.of("R01"), result.changes().stream().map(RepairEngine.Change::rule).toList());
        assertEquals(List.of("R03"), result.suggestions().stream().map(RepairEngine.Suggestion::rule).toList());
        assertTrue(result.diagnostics().isEmpty(), result.toString());
        // Wynik 11 potwierdza, że po naprawie wykonuje się przypisanie w warunku.
        assertEquals(11, runDemo(result.source()));
    }

    @Test void repairedProgramUsesClassFieldsAcrossMethods() throws Exception {
        String input = """
                public class Demo {
                    static int a = 1;
                    static int b = 1;
                    static void earlier(String a, String b) {}
                    static void update() { value = 5; }
                    static int value;

                    public static int run() {
                        update();
                        if (a == b) { return value; }
                        return 0;
                    }
                }
                """;

        var result = engine.repair(input);

        assertTrue(result.diagnostics().isEmpty(), result.toString());
        assertEquals(5, runDemo(result.source()));
    }

    private void compileDemo(String source) throws IOException {
        // Kompilator z JDK zapisuje klasę do katalogu tymczasowego utworzonego przez JUnit.
        var compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "The tests require a JDK.");
        Path javaFile = Files.writeString(tempDir.resolve("Demo.java"), source);
        var errors = new ByteArrayOutputStream();
        int exitCode = compiler.run(null, null, errors, "--release", "17", "-encoding", "UTF-8",
                "-d", tempDir.toString(), javaFile.toString());
        assertEquals(0, exitCode, () -> errors.toString(StandardCharsets.UTF_8));
    }

    private Object runDemo(String source) throws Exception {
        compileDemo(source);
        // Osobny obiekt URLClassLoader ładuje klasę Demo z katalogu danego testu.
        try (var loader = new URLClassLoader(new URL[] { tempDir.toUri().toURL() }, ClassLoader.getPlatformClassLoader())) {
            return loader.loadClass("Demo").getMethod("run").invoke(null);
        }
    }
}
