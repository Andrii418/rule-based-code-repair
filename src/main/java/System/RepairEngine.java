package System;

import org.antlr.v4.runtime.*;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.RuleNode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Rozpoznaje problemy w kodzie JavaLite, stosuje reguły i sprawdza wynik. */
public final class RepairEngine {
    private static final int MAX_AUTOMATIC_CHANGES = 10;

    public record Change(String rule, int line, String explanation) {}
    /** Zakres w jednostkach UTF-16. Indeks końcowy wskazuje pozycję tuż za wyróżnieniem. */
    public record Highlight(int start, int end, Change change) {}
    public record Suggestion(String rule, int line, int column, String operator, String replacement,
                             String explanation, int codePointOffset) {
        @Override public String toString() {
            return "%s, linia %d:%d  %s → %s".formatted(rule, line, column, operator, replacement);
        }
    }
    public record Result(String source, List<Change> changes, List<String> diagnostics,
                         List<Suggestion> suggestions, List<Highlight> highlights) {
        public Result(String source, List<Change> changes, List<String> diagnostics, List<Suggestion> suggestions) {
            this(source, changes, diagnostics, suggestions, List.of());
        }

        public Result(String source, List<Change> changes, List<String> diagnostics) {
            this(source, changes, diagnostics, List.of());
        }
    }
    private record Issue(Token token, String message, boolean expectsBraceAfterHeader,
                         Token braceIndentAnchorBeforeCatch) {}
    private record Parsed(String source, JavaLiteParser.ProgramContext tree, CommonTokenStream tokens,
                          List<Issue> issues) {}

    private Parsed parse(String source) {
        // Lekser zamienia tekst na tokeny, a parser rozpoznaje z nich reguły gramatyki JavaLite.
        JavaLiteLexer lexer = new JavaLiteLexer(CharStreams.fromString(source));
        CommonTokenStream tokens = new CommonTokenStream(lexer);
        JavaLiteParser parser = new JavaLiteParser(tokens);
        List<Issue> issues = new ArrayList<>();
        // Oba etapy zapisują błędy z ich pozycjami w wyniku parsowania.
        BaseErrorListener errors = new BaseErrorListener() {
            @Override public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol,
                                              int line, int column, String message, RecognitionException exception) {
                Token token = offendingSymbol instanceof Token reported ? reported : null;
                boolean expectsBraceAfterHeader = false;
                Token braceIndentAnchorBeforeCatch = null;
                if (recognizer instanceof JavaLiteParser javaParser) {
                    var context = javaParser.getContext();
                    expectsBraceAfterHeader = exception instanceof InputMismatchException mismatch
                            && (context instanceof JavaLiteParser.ClassDeclContext
                            || context instanceof JavaLiteParser.MethodDeclContext)
                            && mismatch.getExpectedTokens().contains(JavaLiteParser.LBRACE);
                    if (token != null && "catch".equals(token.getText())
                            && context instanceof JavaLiteParser.BlockContext block
                            && isTryOrCatchBody(block)
                            && javaParser.getExpectedTokens().toList().stream().anyMatch(type ->
                            "'}'".equals(javaParser.getVocabulary().getLiteralName(type)))) {
                        var statements = block.stmt();
                        braceIndentAnchorBeforeCatch = statements.isEmpty() ? block.getParent().getStart()
                                : statements.get(statements.size() - 1).getStart();
                    }
                }
                issues.add(new Issue(token, line + ":" + (column + 1) + " " + message,
                        expectsBraceAfterHeader, braceIndentAnchorBeforeCatch));
            }
        };
        lexer.removeErrorListeners(); lexer.addErrorListener(errors);
        parser.removeErrorListeners(); parser.addErrorListener(errors);
        // Reguła program tworzy korzeń drzewa. Tokeny zachowują pozycje fragmentów do podmiany.
        return new Parsed(source, parser.program(), tokens, issues);
    }

    /** Stosuje automatyczne naprawy i zbiera sugestie dla otrzymanego kodu. */
    public Result repair(String original) {
        String source = original;
        List<Change> changes = new ArrayList<>();
        List<String> diagnostics = new ArrayList<>();
        List<Highlight> highlights = List.of();
        // W każdej iteracji pozycje tokenów i drzewo dotyczą aktualnej wersji tekstu.
        for (int iteration = 0; iteration < MAX_AUTOMATIC_CHANGES; iteration++) {
            Parsed parsed = parse(source);
            Fix fix;
            if (parsed.issues.isEmpty()) {
                fix = findAutomaticFix(parsed);
                if (fix == null) break;
            } else {
                Issue first = parsed.issues.get(0);
                if (first.token == null) {
                    diagnostics.add("Błąd leksykalny: " + first.message);
                    break;
                }
                fix = findSyntaxFix(parsed);
                if (fix == null) {
                    diagnostics.add("Nieobsługiwany błąd składni: " + first.message);
                    break;
                }
            }
            String candidate = fix.apply(source);
            // Ponowne parsowanie sprawdza składnię zmiany zaproponowanej na podstawie drzewa.
            if (parsed.issues.isEmpty() && !parse(candidate).issues.isEmpty()) {
                diagnostics.add("Wycofano " + fix.change.rule() + ": poprawka psuje składnię.");
                break;
            }
            source = candidate;
            changes.add(fix.change);
            highlights = updateHighlights(highlights, fix);
        }
        Parsed finalParse = parse(source);
        if (changes.size() == MAX_AUTOMATIC_CHANGES) {
            reportRepairLimit(finalParse, diagnostics);
        }
        if (!finalParse.issues.isEmpty() && diagnostics.isEmpty())
            diagnostics.add("Pozostał błąd składni: " + finalParse.issues.get(0).message);
        if (finalParse.issues.isEmpty()) {
            diagnostics.addAll(JavaChecks.inspect(source, finalParse.tree));
        }
        return new Result(source, List.copyOf(changes), List.copyOf(diagnostics), findSuggestions(finalParse), highlights);
    }

    private Fix findSyntaxFix(Parsed parsed) {
        String source = parsed.source;
        Issue first = parsed.issues.get(0);
        Token previous = previousToken(parsed.tokens, first.token);
        // ANTLR liczy punkty kodowe Unicode. Indeksy tekstu w Javie są liczone w jednostkach UTF-16.
        if (first.message.contains("missing ';' at") && previous != null) {
            int offset = source.offsetByCodePoints(0, previous.getStopIndex() + 1);
            Fix fix = Fix.insertion(offset, ";", new Change("R01", previous.getLine(), "Dodano brakujący średnik."));
            if (reducesSyntaxErrors(parsed, fix)) return fix;
        }
        if ((first.expectsBraceAfterHeader || first.message.contains("missing '{' at"))
                && first.token.getType() != Token.EOF && previous != null) {
            int offset = source.offsetByCodePoints(0, previous.getStopIndex() + 1);
            String brace = Character.isWhitespace(source.charAt(offset)) ? " {" : " { ";
            Fix fix = Fix.insertion(offset, brace,
                    new Change("R02", previous.getLine(), "Dodano klamrę otwierającą po nagłówku. Sprawdź zakres bloku."));
            if (reducesSyntaxErrors(parsed, fix)) return fix;
        }
        if ("else".equals(first.token.getText()) && previous != null) {
            int offset = source.offsetByCodePoints(0, first.token.getStartIndex());
            Fix fix = Fix.insertion(offset, "} ",
                    new Change("R02", first.token.getLine(), "Dodano brakującą klamrę zamykającą } przed else."));
            if (reducesSyntaxErrors(parsed, fix)) return fix;
        }
        if (first.braceIndentAnchorBeforeCatch != null) {
            Fix fix = braceBeforeCatch(source, first, previous);
            if (reducesSyntaxErrors(parsed, fix)) return fix;
        }
        if (first.token.getType() == Token.EOF
                && (first.message.contains("missing '}'") || first.message.contains("'}'"))) {
            int missing = Math.min(unmatchedOpeningBraces(parsed.tokens), 10);
            String explanation = missing == 1
                    ? "Dodano brakującą klamrę zamykającą na końcu pliku."
                    : "Dodano brakujące klamry zamykające na końcu pliku (" + missing + ").";
            Fix fix = Fix.insertion(source.length(), "\n}".repeat(missing),
                    new Change("R02", first.token.getLine(), explanation));
            if (reducesSyntaxErrors(parsed, fix)) return fix;
        }
        Token doWhile = unclosedDoWhile(parsed.tokens);
        if (doWhile != null) {
            int offset = source.offsetByCodePoints(0, doWhile.getStartIndex());
            Fix fix = Fix.insertion(offset, "} ",
                    new Change("R02", doWhile.getLine(), "Dodano brakującą klamrę przed while w pętli do...while."));
            if (reducesSyntaxErrors(parsed, fix)) return fix;
        }
        if (previous != null && "-".equals(previous.getText()) && ";".equals(first.token.getText())) {
            Token beforeMinus = previousToken(parsed.tokens, previous);
            if (beforeMinus != null && beforeMinus.getType() == JavaLiteLexer.ID) {
                int start = source.offsetByCodePoints(0, previous.getStartIndex());
                int end = source.offsetByCodePoints(0, previous.getStopIndex() + 1);
                Fix fix = new Fix(start, end, "--",
                        new Change("R10", previous.getLine(), "Uzupełniono i-; do i--; (sprawdź zamiar)."));
                if (reducesSyntaxErrors(parsed, fix)) return fix;
            }
        }
        return null;
    }

    private boolean reducesSyntaxErrors(Parsed parsed, Fix fix) {
        // Poprawka składni może być częścią większej naprawy. Wystarczy, że zmniejszy liczbę błędów.
        return parse(fix.apply(parsed.source)).issues.size() < parsed.issues.size();
    }

    private static Fix findAutomaticFix(Parsed parsed) {
        FixFinder finder = new FixFinder(parsed, false);
        finder.visit(parsed.tree);
        return finder.fix;
    }

    private static void reportRepairLimit(Parsed parsed, List<String> diagnostics) {
        String limit = "Osiągnięto limit " + MAX_AUTOMATIC_CHANGES + " automatycznych zmian.";
        if (!parsed.issues.isEmpty()) {
            diagnostics.add(limit + " Pozostał błąd w pozycji " + parsed.issues.get(0).message);
            return;
        }
        Fix next = findAutomaticFix(parsed);
        if (next != null) {
            diagnostics.add(limit + " Następna poprawka to %s w linii %d.".formatted(next.change.rule(), next.change.line()));
        }
    }

    /** Stosuje wybraną sugestię w bieżącym wyniku, a potem odświeża pozostałe propozycje. */
    public Result applySuggestion(Result result, Suggestion suggestion) {
        if (!result.suggestions().contains(suggestion)) {
            throw new IllegalArgumentException("Sugestia nie dotyczy bieżącego wyniku.");
        }
        String source = result.source();
        int start = source.offsetByCodePoints(0, suggestion.codePointOffset());
        int end = start + suggestion.operator().length();
        Change change = new Change(suggestion.rule(), suggestion.line(),
                "Zastosowano sugestię %s → %s.".formatted(suggestion.operator(), suggestion.replacement()));
        Fix fix = new Fix(start, end, suggestion.replacement(), change);
        String candidate = fix.apply(source);
        Parsed parsed = parse(candidate);
        if (!parsed.issues.isEmpty()) {
            List<String> diagnostics = new ArrayList<>(result.diagnostics());
            diagnostics.add("Wycofano sugestię " + suggestion.rule() + ", ponieważ wynik zawiera błąd składni.");
            return new Result(source, result.changes(), List.copyOf(diagnostics), result.suggestions(), result.highlights());
        }
        List<Change> changes = new ArrayList<>(result.changes());
        changes.add(change);
        List<String> diagnostics = new ArrayList<>(result.diagnostics());
        diagnostics.removeIf(JavaChecks::isDiagnostic);
        diagnostics.addAll(JavaChecks.inspect(candidate, parsed.tree));
        return new Result(candidate, List.copyOf(changes), List.copyOf(diagnostics), findSuggestions(parsed),
                updateHighlights(result.highlights(), fix));
    }

    private static List<Highlight> updateHighlights(List<Highlight> previous, Fix fix) {
        // Kolejna naprawa przesuwa wcześniejsze wyróżnienia lub zastępuje fragment ich zakresu.
        List<Highlight> highlights = new ArrayList<>();
        int replacementEnd = fix.start + fix.replacement.length();
        int shift = replacementEnd - fix.end;
        for (Highlight highlight : previous) {
            if (highlight.end <= fix.start) {
                highlights.add(highlight);
            } else if (highlight.start >= fix.end) {
                highlights.add(new Highlight(highlight.start + shift, highlight.end + shift, highlight.change));
            } else {
                if (highlight.start < fix.start) {
                    highlights.add(new Highlight(highlight.start, fix.start, highlight.change));
                }
                if (highlight.end > fix.end) {
                    highlights.add(new Highlight(replacementEnd, highlight.end + shift, highlight.change));
                }
            }
        }
        int lineStart = fix.start;
        for (String line : fix.replacement.split("\n", -1)) {
            String visible = line.stripLeading();
            int visibleStart = lineStart + line.length() - visible.length();
            int visibleLength = visible.stripTrailing().length();
            if (visibleLength > 0) {
                highlights.add(new Highlight(visibleStart, visibleStart + visibleLength, fix.change));
            }
            lineStart += line.length() + 1;
        }
        highlights.sort(Comparator.comparingInt(Highlight::start));
        return List.copyOf(highlights);
    }

    private List<Suggestion> findSuggestions(Parsed parsed) {
        if (!parsed.issues.isEmpty()) return List.of();
        FixFinder finder = new FixFinder(parsed, true);
        finder.visit(parsed.tree);
        return List.copyOf(finder.suggestions);
    }

    private static Token previousToken(CommonTokenStream tokens, Token token) {
        int index = token.getTokenIndex() - 1;
        while (index >= 0 && tokens.get(index).getChannel() != Token.DEFAULT_CHANNEL) index--;
        return index >= 0 ? tokens.get(index) : null;
    }

    private static boolean isTryOrCatchBody(JavaLiteParser.BlockContext block) {
        return block.getParent() instanceof JavaLiteParser.CatchClauseContext
                || (block.getParent() instanceof JavaLiteParser.StmtContext stmt
                && "try".equals(stmt.getStart().getText()));
    }

    private static Fix braceBeforeCatch(String source, Issue issue, Token previous) {
        Token catchToken = issue.token;
        // Zachowaj istniejący zapis "} catch" w jednym wierszu.
        boolean keepBraceWithCatch = previous != null && "}".equals(previous.getText())
                && previous.getLine() == catchToken.getLine();
        Token anchor = keepBraceWithCatch ? previous : catchToken;
        int offset = source.offsetByCodePoints(0, anchor.getStartIndex());
        int lineStart = source.lastIndexOf('\n', offset - 1) + 1;
        String prefix = source.substring(lineStart, offset);
        String insertion = "} ";
        if (prefix.isBlank()) {
            String extraIndent = "";
            if (keepBraceWithCatch) {
                int statement = source.offsetByCodePoints(0, issue.braceIndentAnchorBeforeCatch.getStartIndex());
                String statementIndent = source.substring(source.lastIndexOf('\n', statement - 1) + 1, statement);
                if (statementIndent.isBlank() && statementIndent.startsWith(prefix)) {
                    extraIndent = statementIndent.substring(prefix.length());
                }
            }
            String newline = lineStart >= 2 && source.charAt(lineStart - 2) == '\r' ? "\r\n" : "\n";
            insertion = extraIndent + "}" + newline + prefix;
        }
        return Fix.insertion(offset, insertion, new Change("R02", catchToken.getLine(), "Dodano brakującą klamrę } przed catch."));
    }

    private static int unmatchedOpeningBraces(CommonTokenStream tokens) {
        int depth = 0;
        for (Token token : tokens.getTokens()) {
            if (token.getChannel() != Token.DEFAULT_CHANNEL) continue;
            if ("{".equals(token.getText())) depth++;
            else if ("}".equals(token.getText())) depth--;
        }
        return Math.max(0, depth);
    }

    private static Token unclosedDoWhile(CommonTokenStream tokens) {
        List<Token> visible = tokens.getTokens().stream()
                .filter(t -> t.getChannel() == Token.DEFAULT_CHANNEL).toList();
        for (int i = 0; i < visible.size(); i++) {
            if (!"do".equals(visible.get(i).getText()) || i + 1 >= visible.size()
                    || !"{".equals(visible.get(i + 1).getText())) continue;
            int depth = 1;
            for (int j = i + 2; j < visible.size(); j++) {
                String text = visible.get(j).getText();
                if ("{".equals(text)) depth++;
                else if ("}".equals(text)) depth--;
                if (depth == 0) break;
                if (depth == 1 && "while".equals(text) && j + 1 < visible.size()
                        && "(".equals(visible.get(j + 1).getText())) {
                    int parentheses = 0;
                    for (int k = j + 1; k < visible.size(); k++) {
                        String part = visible.get(k).getText();
                        if ("(".equals(part)) parentheses++;
                        else if (")".equals(part)) parentheses--;
                        if (parentheses == 0) {
                            if (k + 1 < visible.size() && ";".equals(visible.get(k + 1).getText()))
                                return visible.get(j);
                            break;
                        }
                    }
                }
            }
        }
        return null;
    }

    /** Podmiana fragmentu tekstu od indeksu start włącznie do indeksu end wyłącznie. */
    private record Fix(int start, int end, String replacement, Change change) {
        private static Fix insertion(int offset, String replacement, Change change) {
            return new Fix(offset, offset, replacement, change);
        }

        private String apply(String source) {
            return source.substring(0, start) + replacement + source.substring(end);
        }
    }

    private enum LoopAccess { NEXT, DIRECT, STOP }

    private static String identifier(JavaLiteParser.ExprContext expression) {
        while (expression instanceof JavaLiteParser.ParenExprContext parentheses) {
            expression = parentheses.expr();
        }
        return expression instanceof JavaLiteParser.IdExprContext id ? id.getText() : null;
    }

    // R05 szuka bezpośredniego dostępu do tablicy, dopóki można śledzić indeks i przebieg pętli.
    private static LoopAccess scanLoopBody(ParseTree node, String array, String index) {
        if (node instanceof JavaLiteParser.StmtContext statement) {
            switch (statement.getStart().getText()) {
                case "if", "for", "while", "do", "try", "break", "continue", "throw" -> { return LoopAccess.STOP; }
                default -> { }
            }
            if (statement.ID() != null && isLoopVariable(statement.ID().getText(), array, index)) {
                return LoopAccess.STOP;
            }
        }
        if (node instanceof JavaLiteParser.IndexExprContext access
                && array.equals(identifier(access.expr(0))) && index.equals(identifier(access.expr(1)))) {
            return LoopAccess.DIRECT;
        }
        boolean shortCircuit = node instanceof JavaLiteParser.BinaryExprContext binary
                && ("&&".equals(binary.op.getText()) || "||".equals(binary.op.getText()));
        int children = shortCircuit ? 1 : node.getChildCount();
        for (int child = 0; child < children; child++) {
            LoopAccess result = scanLoopBody(node.getChild(child), array, index);
            if (result != LoopAccess.NEXT) return result;
        }
        if (shortCircuit || node instanceof JavaLiteParser.CallExprContext
                || node instanceof JavaLiteParser.MethodCallExprContext
                || node instanceof JavaLiteParser.NewObjectExprContext
                || node instanceof JavaLiteParser.StmtContext statement && "return".equals(statement.getStart().getText())
                || node instanceof JavaLiteParser.AssignExprContext assignment
                        && isLoopVariable(identifier(assignment.expr(0)), array, index)
                || node instanceof JavaLiteParser.PostfixExprContext postfix
                        && isLoopVariable(identifier(postfix.expr()), array, index)) {
            return LoopAccess.STOP;
        }
        return LoopAccess.NEXT;
    }

    private static boolean isLoopVariable(String name, String array, String index) {
        return array.equals(name) || index.equals(name);
    }

    /** Przechodzi po drzewie ANTLR i rozpoznaje wzorce pasujące do reguł naprawy. */
    private static final class FixFinder extends JavaLiteBaseVisitor<Void> {
        private final String source;
        private final Deque<Map<String, String>> scopes = new ArrayDeque<>();
        private final List<Suggestion> suggestions = new ArrayList<>();
        private final boolean suggestionsOnly;
        private final boolean allowLowercaseStringRepair;
        private final boolean allowInferredDeclaration;
        private Fix fix;

        FixFinder(Parsed parsed, boolean suggestionsOnly) {
            source = parsed.source;
            this.suggestionsOnly = suggestionsOnly;
            var classDecl = parsed.tree.classDecl();
            // Metoda może korzystać z pola zadeklarowanego niżej w klasie.
            Map<String, String> fields = new HashMap<>();
            for (var member : classDecl.member()) {
                var field = member.fieldDecl();
                if (field != null) {
                    fields.put(field.ID().getText(), field.type().getText());
                }
            }
            scopes.push(fields);
            allowLowercaseStringRepair = !"string".equals(classDecl.ID().getText())
                    && parsed.tree.importDecl().stream().noneMatch(decl -> decl.wildcard != null
                    || "string".equals(decl.qualifiedName().getStop().getText()));
            // Pole z klasy bazowej lub importu statycznego może nie występować w tekście pliku.
            allowInferredDeclaration = classDecl.superclass == null
                    && parsed.tree.importDecl().stream().noneMatch(decl -> decl.staticImport != null);
        }

        private void offer(String rule, Token token, String replacement, String explanation) {
            if (!canOfferFix()) return;
            fix = replaceTokens(token, token, replacement, new Change(rule, token.getLine(), explanation));
        }

        private Fix replaceTokens(Token first, Token last, String replacement, Change change) {
            int start = source.offsetByCodePoints(0, first.getStartIndex());
            int end = source.offsetByCodePoints(0, last.getStopIndex() + 1);
            return new Fix(start, end, replacement, change);
        }

        private boolean canOfferFix() {
            return !suggestionsOnly && fix == null;
        }

        private void suggest(String rule, Token operator, String replacement, String explanation) {
            suggestions.add(new Suggestion(rule, operator.getLine(), operator.getCharPositionInLine() + 1,
                    operator.getText(), replacement, explanation, operator.getStartIndex()));
        }
        private String typeOf(String name) {
            // Przeszukuj zakresy od najbliższego bloku do pól klasy.
            for (var scope : scopes) {
                String type = scope.get(name);
                if (type != null) return type;
            }
            return null;
        }

        private boolean isArray(String name) {
            String type = typeOf(name);
            return type != null && type.endsWith("[]");
        }

        private Void visitScopedChildren(RuleNode node, Map<String, String> scope) {
            scopes.push(scope);
            try {
                return visitChildren(node);
            } finally {
                scopes.pop();
            }
        }

        @Override public Void visitMethodDecl(JavaLiteParser.MethodDeclContext ctx) {
            return visitScopedChildren(ctx, new HashMap<>());
        }

        @Override public Void visitBlock(JavaLiteParser.BlockContext ctx) {
            return visitScopedChildren(ctx, new HashMap<>());
        }
        @Override public Void visitParam(JavaLiteParser.ParamContext ctx) {
            // Zapisz typ parametru w zakresie metody. R04 odczyta go później z bloku metody.
            String type = ctx.type().getText();
            if ("]".equals(ctx.getStop().getText())) {
                type += "[]";
            }
            scopes.getFirst().put(ctx.ID().getText(), type);
            return super.visitParam(ctx);
        }
        @Override public Void visitType(JavaLiteParser.TypeContext ctx) {
            var name = ctx.qualifiedName();
            if (allowLowercaseStringRepair && name != null && "string".equals(name.getText())) {
                offer("R06", name.getStart(), "String", "Poprawiono nazwę typu string na String.");
            }
            return super.visitType(ctx);
        }
        @Override public Void visitCatchClause(JavaLiteParser.CatchClauseContext ctx) {
            return visitScopedChildren(ctx, Map.of(ctx.ID().getText(), ctx.qualifiedName().getText()));
        }
        @Override public Void visitStmt(JavaLiteParser.StmtContext ctx) {
            if ("for".equals(ctx.getStart().getText())) {
                return visitScopedChildren(ctx, new HashMap<>());
            }
            if (ctx.type() != null && ctx.ID() != null) {
                String name = ctx.ID().getText();
                String type = ctx.type().getText();
                if (!(ctx.getParent() instanceof JavaLiteParser.BlockContext)) {
                    return visitScopedChildren(ctx, Map.of(name, type));
                }
                scopes.getFirst().put(name, type);
            }
            if (canOfferFix() && allowInferredDeclaration && ctx.getParent() instanceof JavaLiteParser.BlockContext
                    && !ctx.expr().isEmpty() && ctx.getChild(0) == ctx.expr(0)
                    && ctx.expr(0) instanceof JavaLiteParser.AssignExprContext assignment
                    && assignment.expr(0) instanceof JavaLiteParser.IdExprContext id
                    && typeOf(id.getText()) == null) {
                String inferred = literalType(assignment.expr(1));
                if (inferred != null) {
                    int offset = source.offsetByCodePoints(0, ctx.getStart().getStartIndex());
                    fix = Fix.insertion(offset, inferred + " " + id.getText() + "; ", new Change("R08", ctx.getStart().getLine(),
                            "Dodano deklarację " + inferred + " " + id.getText()
                                    + " na podstawie literału; sprawdź zakres zmiennej."));
                    return null;
                }
            }
            return super.visitStmt(ctx);
        }
        private String literalType(JavaLiteParser.ExprContext expr) {
            if (expr instanceof JavaLiteParser.IntExprContext) return "int";
            if (expr instanceof JavaLiteParser.DecimalExprContext) return "double";
            if (expr instanceof JavaLiteParser.StringExprContext) return "String";
            if (expr instanceof JavaLiteParser.LiteralExprContext literal
                    && !"null".equals(literal.getText())) return "boolean";
            return null;
        }

        private boolean isNumericType(String type) {
            return "int".equals(type) || "double".equals(type);
        }

        private boolean isNumericExpression(JavaLiteParser.ExprContext expr) {
            if (expr instanceof JavaLiteParser.IdExprContext id) return isNumericType(typeOf(id.getText()));
            if (expr instanceof JavaLiteParser.ParenExprContext paren) return isNumericExpression(paren.expr());
            if (expr instanceof JavaLiteParser.BinaryExprContext binary) {
                return switch (binary.op.getText()) {
                    case "+", "-", "*", "/" -> isNumericExpression(binary.expr(0))
                            && isNumericExpression(binary.expr(1));
                    default -> false;
                };
            }
            return isNumericType(literalType(expr));
        }
        @Override public Void visitForInit(JavaLiteParser.ForInitContext ctx) {
            if (ctx.type() != null && ctx.ID() != null) {
                scopes.getFirst().put(ctx.ID().getText(), ctx.type().getText());
            }
            return super.visitForInit(ctx);
        }
        @Override public Void visitChildren(RuleNode node) {
            // R03 szuka przypisania w warunku if. Automatyczna poprawka wymaga operandów liczbowych.
            if (node instanceof JavaLiteParser.StmtContext stmt && stmt.getChildCount() > 0
                    && "if".equals(stmt.getChild(0).getText())
                    && !stmt.expr().isEmpty()
                    && stmt.expr(0) instanceof JavaLiteParser.AssignExprContext assignment
                    && assignment.expr(0) instanceof JavaLiteParser.IdExprContext id) {
                if (isNumericType(typeOf(id.getText())) && isNumericExpression(assignment.expr(1))) {
                    offer("R03", assignment.op, "==", "Zamieniono przypisanie liczbowe w warunku if na porównanie.");
                } else if (suggestionsOnly) {
                    suggest("R03", assignment.op, "==", "Przypisanie zmienia wartość zmiennej. Sprawdź intencję warunku.");
                }
            }
            return super.visitChildren(node);
        }
        @Override public Void visitBinaryExpr(JavaLiteParser.BinaryExprContext ctx) {
            if (fix != null) return null;
            String op = ctx.op.getText();
            JavaLiteParser.ExprContext left = ctx.expr(0), right = ctx.expr(1);
            // R04 zamienia a == b na a.equals(b), gdy oba identyfikatory mają typ String.
            if (canOfferFix() && "==".equals(op) && left instanceof JavaLiteParser.IdExprContext
                    && right instanceof JavaLiteParser.IdExprContext
                    && "String".equals(typeOf(left.getText())) && "String".equals(typeOf(right.getText()))) {
                fix = replaceTokens(left.getStart(), right.getStop(), left.getText() + ".equals(" + right.getText() + ")",
                        new Change("R04", ctx.getStart().getLine(), "Porównano wartości String przez equals."));
                return null;
            }
            if (suggestionsOnly && "<=".equals(op)
                    && ctx.getParent() instanceof JavaLiteParser.StmtContext stmt && stmt.loopCondition == ctx
                    && left instanceof JavaLiteParser.IdExprContext index
                    && right instanceof JavaLiteParser.MemberExprContext member
                    && "length".equals(member.ID().getText())
                    && member.expr() instanceof JavaLiteParser.IdExprContext array
                    && isArray(array.getText())
                    && scanLoopBody(stmt.stmt(0), array.getText(), index.getText()) == LoopAccess.DIRECT) {
                suggest("R05", ctx.op, "<", "Pętla używa tego samego indeksu do odczytu lub zapisu elementu tablicy.");
            }
            return super.visitBinaryExpr(ctx);
        }
        @Override public Void visitMemberExpr(JavaLiteParser.MemberExprContext ctx) {
            if (canOfferFix() && "lenght".equals(ctx.ID().getText())
                    && ctx.expr() instanceof JavaLiteParser.IdExprContext
                    && isArray(ctx.expr().getText())) {
                offer("R07", ctx.ID().getSymbol(), "length",
                        "Poprawiono arr.lenght na arr.length dla tablicy.");
            }
            return super.visitMemberExpr(ctx);
        }
    }
}
