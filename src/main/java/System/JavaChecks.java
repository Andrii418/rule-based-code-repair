package System;

import com.sun.source.util.JavacTask;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.StringWriter;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Zbiera wybrane błędy typów i ostrzeżenia o ścieżkach bez zwracanej wartości. */
final class JavaChecks {
    private static final String MISSING_RETURN = "compiler.err.missing.ret.stmt";
    private static final String RETURN_PREFIX = "Ostrzeżenie R09";
    private static final String TYPE_PREFIX = "Błąd typu";
    private static final String STUB_BODY = "{ throw null; }";

    private record MethodBody(int start, int end, JavaLiteParser.MethodDeclContext method) {
        private boolean contains(long position) {
            return position >= start && position < end;
        }
    }

    private record ReplacedBody(int start, int oldLength) {}

    private JavaChecks() {}

    static List<String> inspect(String source, JavaLiteParser.ProgramContext program) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) return List.of();

        var type = program.classDecl();
        String className = type.ID().getText();
        List<MethodBody> bodies = new ArrayList<>();
        // Drzewo ANTLR wskazuje zakres ciała każdej metody, do którego można przypisać komunikat javac.
        for (var member : type.member()) {
            var method = member.methodDecl();
            if (method == null) continue;
            var block = method.block();
            int start = source.offsetByCodePoints(0, block.getStart().getStartIndex());
            int end = source.offsetByCodePoints(start, block.getStop().getStopIndex() + 1 - block.getStart().getStartIndex());
            bodies.add(new MethodBody(start, end, method));
        }

        try {
            var reports = analyze(compiler, className, source);
            List<String> messages = new ArrayList<>();
            for (var report : reports) {
                addMessage(source, bodies, messages, report, (int) report.getPosition());
            }
            checkOtherMethods(compiler, className, source, bodies, reports, messages);
            // Gdy javac może pominąć analizę przepływu, sprawdź w drzewie proste ścieżki bez return.
            if (reports.stream().anyMatch(JavaChecks::mayBlockFlow)) {
                for (var body : bodies) {
                    if (!"void".equals(body.method().type().getText()) && hasKnownFallthrough(body.method().block())) {
                        addMissingReturn(source, body, messages);
                    }
                }
            }
            return List.copyOf(messages);
        } catch (IOException exception) {
            return List.of("Ostrzeżenie. Nie udało się przeprowadzić analizy kompilatorem Java.");
        }
    }

    private static void checkOtherMethods(JavaCompiler compiler, String className, String source,
                                          List<MethodBody> bodies, List<Diagnostic<? extends JavaFileObject>> reports,
                                          List<String> messages) throws IOException {
        List<MethodBody> broken = new ArrayList<>();
        for (var report : reports) {
            if (!mayBlockFlow(report)) continue;
            var body = bodies.stream().filter(method -> method.contains(report.getPosition())).findFirst();
            if (body.isEmpty()) return;
            if (!broken.contains(body.get())) broken.add(body.get());
        }
        if (broken.isEmpty() || broken.size() == bodies.size()) return;

        // Błąd rozpoznawania typów w jednej metodzie może zatrzymać analizę przepływu w całej klasie.
        // Tymczasowe ciało z throw pozwala sprawdzić inne metody przy zachowaniu sygnatur.
        StringBuilder isolated = new StringBuilder();
        List<ReplacedBody> replacements = new ArrayList<>();
        int copied = 0;
        for (var body : bodies) {
            if (!broken.contains(body)) continue;
            isolated.append(source, copied, body.start());
            replacements.add(new ReplacedBody(isolated.length(), body.end() - body.start()));
            isolated.append(STUB_BODY);
            copied = body.end();
        }
        isolated.append(source.substring(copied));
        for (var report : analyze(compiler, className, isolated.toString())) {
            if (!MISSING_RETURN.equals(report.getCode())) continue;
            int position = originalPosition((int) report.getPosition(), replacements);
            addMessage(source, bodies, messages, report, position);
        }
    }

    private static int originalPosition(int position, List<ReplacedBody> replacements) {
        // Zastępcze ciała zmieniają długość tekstu. Odtwórz pozycję w oryginalnym kodzie.
        int shift = 0;
        for (var replacement : replacements) {
            if (position < replacement.start()) break;
            if (position < replacement.start() + STUB_BODY.length()) return -1;
            shift += replacement.oldLength() - STUB_BODY.length();
        }
        return position + shift;
    }

    private static boolean mayBlockFlow(Diagnostic<? extends JavaFileObject> report) {
        String code = report.getCode();
        return report.getKind() == Diagnostic.Kind.ERROR && !MISSING_RETURN.equals(code)
                && !"compiler.err.unreachable.stmt".equals(code)
                && !"compiler.err.var.might.not.have.been.initialized".equals(code);
    }

    private static List<Diagnostic<? extends JavaFileObject>> analyze(JavaCompiler compiler, String className, String source)
            throws IOException {
        var reports = new DiagnosticCollector<JavaFileObject>();
        try (var files = compiler.getStandardFileManager(reports, Locale.ENGLISH, null)) {
            var input = new SimpleJavaFileObject(URI.create("string:///" + className + ".java"), JavaFileObject.Kind.SOURCE) {
                @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                    return source;
                }
            };
            var task = (JavacTask) compiler.getTask(new StringWriter(), files, reports,
                    List.of("--release", "17", "-proc:none"), null, List.of(input));
            // Analiza tekstu w pamięci pozwala odczytać diagnostykę kompilatora.
            task.analyze();
        }
        return reports.getDiagnostics();
    }

    private static void addMessage(String source, List<MethodBody> bodies, List<String> messages,
                                   Diagnostic<? extends JavaFileObject> report, int position) {
        if (report.getKind() != Diagnostic.Kind.ERROR || position < 0 || position > source.length()) return;
        // Kody diagnostyczne javac pozwalają wybrać komunikaty niezależnie od języka ich treści.
        String message;
        switch (report.getCode()) {
            case MISSING_RETURN -> {
                bodies.stream().filter(method -> method.contains(position)).findFirst()
                        .ifPresent(body -> addMissingReturn(source, body, messages));
                return;
            }
            case "compiler.err.prob.found.req", "compiler.err.incomparable.types",
                 "compiler.err.operator.cant.be.applied", "compiler.err.operator.cant.be.applied.1" ->
                    message = TYPE_PREFIX + ", linia " + location(source, position) + ". " + report.getMessage(Locale.ENGLISH);
            default -> { return; }
        }
        if (!messages.contains(message)) messages.add(message);
    }

    private static void addMissingReturn(String source, MethodBody body, List<String> messages) {
        String message = RETURN_PREFIX + ", linia " + location(source, body.end() - 1) + ". W metodzie "
                + body.method().ID().getText() + " wykonanie może dojść do końca bez zwrócenia wartości.";
        if (!messages.contains(message)) messages.add(message);
    }

    private static boolean hasKnownFallthrough(JavaLiteParser.BlockContext block) {
        return block.stmt().stream().allMatch(JavaChecks::hasKnownFallthrough);
    }

    private static boolean hasKnownFallthrough(JavaLiteParser.StmtContext statement) {
        return switch (statement.getStart().getText()) {
            case "return", "throw", "break", "continue", "for", "while", "do" -> false;
            case "{", "try" -> hasKnownFallthrough(statement.block());
            case "if" -> statement.stmt().size() == 1 || statement.stmt().stream().anyMatch(JavaChecks::hasKnownFallthrough);
            default -> true;
        };
    }

    private static String location(String source, int position) {
        int startOfLine = 0;
        int line = 1;
        for (int i = 0; i < position; i++) {
            char character = source.charAt(i);
            if (character == '\r' || character == '\n') {
                if (character == '\n' && i > 0 && source.charAt(i - 1) == '\r') {
                    startOfLine = i + 1;
                    continue;
                }
                line++;
                startOfLine = i + 1;
            }
        }
        return line + ":" + (source.codePointCount(startOfLine, position) + 1);
    }

    static boolean isDiagnostic(String message) {
        return message.startsWith(RETURN_PREFIX) || message.startsWith(TYPE_PREFIX);
    }
}
