package System;

import org.antlr.v4.runtime.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class RepairEngine {
    public record Change(String rule, int line, String explanation) {}
    public record Result(String source, List<Change> changes, List<String> diagnostics) {}
    private record Issue(Token token, String message, boolean expectsBraceAfterHeader,
                         Token braceIndentAnchorBeforeCatch) {}
    private record Parsed(JavaLiteParser.ProgramContext tree, CommonTokenStream tokens, List<Issue> issues) {}

    private Parsed parse(String source) {
        JavaLiteLexer lexer = new JavaLiteLexer(CharStreams.fromString(source));
        CommonTokenStream tokens = new CommonTokenStream(lexer);
        JavaLiteParser parser = new JavaLiteParser(tokens);
        List<Issue> issues = new ArrayList<>();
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
        return new Parsed(parser.program(), tokens, issues);
    }

    public Result repair(String original) {
        String source = original;
        List<Change> changes = new ArrayList<>();
        List<String> diagnostics = new ArrayList<>();
        for (int iteration = 0; iteration < 10; iteration++) {
            Parsed parsed = parse(source);
            if (!parsed.issues.isEmpty()) {
                Issue first = parsed.issues.get(0);
                if (first.token == null) {
                    diagnostics.add("Błąd leksykalny: " + first.message);
                    break;
                }
                Token previous = previousToken(parsed.tokens, first.token);
                if (first.message.contains("missing ';' at") && previous != null) {
                    int offset = previous.getStopIndex() + 1;
                    String candidate = source.substring(0, offset) + ";" + source.substring(offset);
                    if (parse(candidate).issues.size() < parsed.issues.size()) {
                        source = candidate;
                        changes.add(new Change("R01", previous.getLine(), "Dodano brakujący średnik."));
                        continue;
                    }
                }
                if ((first.expectsBraceAfterHeader || first.message.contains("missing '{' at"))
                        && first.token.getType() != Token.EOF && previous != null) {
                    int offset = source.offsetByCodePoints(0, previous.getStopIndex() + 1);
                    String brace = Character.isWhitespace(source.charAt(offset)) ? " {" : " { ";
                    String candidate = source.substring(0, offset) + brace + source.substring(offset);
                    if (parse(candidate).issues.size() < parsed.issues.size()) {
                        source = candidate;
                        changes.add(new Change("R02", previous.getLine(),
                                "Dodano klamrę otwierającą po nagłówku. Sprawdź zakres bloku."));
                        continue;
                    }
                }
                if ("else".equals(first.token.getText()) && previous != null) {
                    int offset = first.token.getStartIndex();
                    String candidate = source.substring(0, offset) + "} " + source.substring(offset);
                    if (parse(candidate).issues.size() < parsed.issues.size()) {
                        source = candidate;
                        changes.add(new Change("R02", first.token.getLine(),
                                "Dodano brakującą klamrę zamykającą } przed else."));
                        continue;
                    }
                }
                if (first.braceIndentAnchorBeforeCatch != null) {
                    String candidate = insertBraceBeforeCatch(source, first, previous);
                    if (parse(candidate).issues.size() < parsed.issues.size()) {
                        source = candidate;
                        changes.add(new Change("R02", first.token.getLine(),
                                "Dodano brakującą klamrę } przed catch."));
                        continue;
                    }
                }
                if (first.token.getType() == Token.EOF
                        && (first.message.contains("missing '}'") || first.message.contains("'}'"))) {
                    int missing = Math.min(unmatchedOpeningBraces(parsed.tokens), 10);
                    String candidate = source + "\n}".repeat(missing);
                    if (parse(candidate).issues.size() < parsed.issues.size()) {
                        source = candidate;
                        String explanation = missing == 1
                                ? "Dodano brakującą klamrę zamykającą na końcu pliku."
                                : "Dodano brakujące klamry zamykające na końcu pliku (" + missing + ").";
                        changes.add(new Change("R02", first.token.getLine(), explanation));
                        continue;
                    }
                }
                Token doWhile = unclosedDoWhile(parsed.tokens);
                if (doWhile != null) {
                    int offset = doWhile.getStartIndex();
                    String candidate = source.substring(0, offset) + "} " + source.substring(offset);
                    if (parse(candidate).issues.size() < parsed.issues.size()) {
                        source = candidate;
                        changes.add(new Change("R02", doWhile.getLine(),
                                "Dodano brakującą klamrę przed while w pętli do...while."));
                        continue;
                    }
                }
                if (previous != null && "-".equals(previous.getText())
                        && ";".equals(first.token.getText())) {
                    Token beforeMinus = previousToken(parsed.tokens, previous);
                    if (beforeMinus != null && beforeMinus.getType() == JavaLiteLexer.ID) {
                        String candidate = source.substring(0, previous.getStartIndex()) + "--"
                                + source.substring(previous.getStopIndex() + 1);
                        if (parse(candidate).issues.size() < parsed.issues.size()) {
                            source = candidate;
                            changes.add(new Change("R10", previous.getLine(), "Uzupełniono i-; do i--; (sprawdź zamiar)."));
                            continue;
                        }
                    }
                }
                diagnostics.add("Nieobsługiwany błąd składni: " + first.message);
                break;
            }
            FixFinder finder = new FixFinder(parsed);
            finder.visit(parsed.tree);
            if (finder.fix == null) break;
            String candidate = finder.fix.rewriter.getText();
            if (!parse(candidate).issues.isEmpty()) {
                diagnostics.add("Wycofano " + finder.fix.change.rule() + ": poprawka psuje składnię.");
                break;
            }
            source = candidate;
            changes.add(finder.fix.change);
        }
        Parsed finalParse = parse(source);
        if (!finalParse.issues.isEmpty() && diagnostics.isEmpty())
            diagnostics.add("Pozostał błąd składni: " + finalParse.issues.get(0).message);
        if (finalParse.issues.isEmpty()) {
            for (JavaLiteParser.MemberContext member : finalParse.tree.classDecl().member()) {
                JavaLiteParser.MethodDeclContext method = member.methodDecl();
                if (method != null && !"void".equals(method.type().getText())
                        && !containsReturn(method.block())) {
                    diagnostics.add("Ostrzeżenie R09, linia " + method.getStart().getLine()
                            + ": metoda " + method.ID().getText() + " nie zawiera instrukcji return.");
                }
            }
        }
        return new Result(source, List.copyOf(changes), List.copyOf(diagnostics));
    }

    private static boolean containsReturn(org.antlr.v4.runtime.tree.ParseTree node) {
        if (node instanceof JavaLiteParser.StmtContext stmt && stmt.getChildCount() > 0
                && "return".equals(stmt.getChild(0).getText())) return true;
        for (int i = 0; i < node.getChildCount(); i++)
            if (containsReturn(node.getChild(i))) return true;
        return false;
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

    private static String insertBraceBeforeCatch(String source, Issue issue, Token previous) {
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
        return source.substring(0, offset) + insertion + source.substring(offset);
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

    private record Fix(TokenStreamRewriter rewriter, Change change) {}
    private static final class FixFinder extends JavaLiteBaseVisitor<Void> {
        private final CommonTokenStream tokens;
        private final Map<String, String> types = new HashMap<>();
        private final boolean allowLowercaseStringRepair;
        private final boolean allowInferredDeclaration;
        private Fix fix;

        FixFinder(Parsed parsed) {
            tokens = parsed.tokens;
            var classDecl = parsed.tree.classDecl();
            allowLowercaseStringRepair = !"string".equals(classDecl.ID().getText())
                    && parsed.tree.importDecl().stream().noneMatch(decl -> decl.wildcard != null
                    || "string".equals(decl.qualifiedName().getStop().getText()));
            // Pole z klasy bazowej lub importu statycznego może nie występować w tekście pliku.
            allowInferredDeclaration = classDecl.superclass == null
                    && parsed.tree.importDecl().stream().noneMatch(decl -> decl.staticImport != null);
        }

        private void offer(String rule, Token token, String replacement, String explanation) {
            if (fix != null) return;
            TokenStreamRewriter rewriter = new TokenStreamRewriter(tokens);
            rewriter.replace(token, replacement);
            fix = new Fix(rewriter, new Change(rule, token.getLine(), explanation));
        }
        @Override public Void visitFieldDecl(JavaLiteParser.FieldDeclContext ctx) {
            types.put(ctx.ID().getText(), ctx.type().getText());
            return super.visitFieldDecl(ctx);
        }
        @Override public Void visitParam(JavaLiteParser.ParamContext ctx) {
            types.put(ctx.ID().getText(), ctx.type().getText());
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
            String name = ctx.ID().getText();
            String previousType = types.put(name, ctx.qualifiedName().getText());
            try {
                return super.visitCatchClause(ctx);
            } finally {
                if (previousType == null) {
                    types.remove(name);
                } else {
                    types.put(name, previousType);
                }
            }
        }
        @Override public Void visitStmt(JavaLiteParser.StmtContext ctx) {
            if (ctx.type() != null && ctx.ID() != null) types.put(ctx.ID().getText(), ctx.type().getText());
            if (fix == null && allowInferredDeclaration && ctx.getParent() instanceof JavaLiteParser.BlockContext
                    && !ctx.expr().isEmpty() && ctx.getChild(0) == ctx.expr(0)
                    && ctx.expr(0) instanceof JavaLiteParser.AssignExprContext assignment
                    && assignment.expr(0) instanceof JavaLiteParser.IdExprContext id
                    && !types.containsKey(id.getText())) {
                String inferred = literalType(assignment.expr(1));
                if (inferred != null) {
                    TokenStreamRewriter rewriter = new TokenStreamRewriter(tokens);
                    rewriter.insertBefore(ctx.getStart(), inferred + " " + id.getText() + "; ");
                    fix = new Fix(rewriter, new Change("R08", ctx.getStart().getLine(),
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
        @Override public Void visitForInit(JavaLiteParser.ForInitContext ctx) {
            if (ctx.type() != null && ctx.ID() != null) types.put(ctx.ID().getText(), ctx.type().getText());
            return super.visitForInit(ctx);
        }
        @Override public Void visitChildren(org.antlr.v4.runtime.tree.RuleNode node) {
            if (node instanceof JavaLiteParser.StmtContext stmt && stmt.getChildCount() > 0
                    && "if".equals(stmt.getChild(0).getText())
                    && !stmt.expr().isEmpty()
                    && stmt.expr(0) instanceof JavaLiteParser.AssignExprContext assignment
                    && assignment.expr(0) instanceof JavaLiteParser.IdExprContext) {
                offer("R03", assignment.op, "==", "Zamieniono przypisanie w warunku if na porównanie.");
            }
            return super.visitChildren(node);
        }
        @Override public Void visitBinaryExpr(JavaLiteParser.BinaryExprContext ctx) {
            if (fix != null) return null;
            String op = ctx.op.getText();
            JavaLiteParser.ExprContext left = ctx.expr(0), right = ctx.expr(1);
            if ("==".equals(op) && left instanceof JavaLiteParser.IdExprContext
                    && right instanceof JavaLiteParser.IdExprContext
                    && "String".equals(types.get(left.getText())) && "String".equals(types.get(right.getText()))) {
                TokenStreamRewriter rewriter = new TokenStreamRewriter(tokens);
                rewriter.replace(left.getStart(), right.getStop(), left.getText() + ".equals(" + right.getText() + ")");
                fix = new Fix(rewriter, new Change("R04", ctx.getStart().getLine(), "Porównano wartości String przez equals."));
                return null;
            }
            if ("<=".equals(op) && insideLoopCondition(ctx) && left instanceof JavaLiteParser.IdExprContext
                    && right instanceof JavaLiteParser.MemberExprContext member
                    && "length".equals(member.ID().getText())
                    && member.expr() instanceof JavaLiteParser.IdExprContext
                    && types.getOrDefault(member.expr().getText(), "").endsWith("[]")) {
                Token operator = tokens.get(left.getStop().getTokenIndex() + 1);
                while (!"<=".equals(operator.getText())) operator = tokens.get(operator.getTokenIndex() + 1);
                offer("R05", operator, "<", "Granica indeksowania tablicy: <= zmieniono na <.");
            }
            return super.visitBinaryExpr(ctx);
        }
        @Override public Void visitMemberExpr(JavaLiteParser.MemberExprContext ctx) {
            if (fix == null && "lenght".equals(ctx.ID().getText())
                    && ctx.expr() instanceof JavaLiteParser.IdExprContext
                    && types.getOrDefault(ctx.expr().getText(), "").endsWith("[]")) {
                offer("R07", ctx.ID().getSymbol(), "length",
                        "Poprawiono arr.lenght na arr.length dla tablicy.");
            }
            return super.visitMemberExpr(ctx);
        }
        private boolean insideLoopCondition(JavaLiteParser.BinaryExprContext expr) {
            org.antlr.v4.runtime.RuleContext parent = expr.getParent();
            while (parent != null) {
                if (parent instanceof JavaLiteParser.StmtContext stmt) {
                    String first = stmt.getChild(0).getText();
                    return ("while".equals(first) || "for".equals(first))
                            && !stmt.expr().isEmpty() && stmt.expr(0) == expr;
                }
                parent = parent.getParent();
            }
            return false;
        }
    }
}
