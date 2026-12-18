package System;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultHighlighter;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;

/** Wyświetla kod wejściowy, wynik naprawy i raport zastosowanych reguł. */
public final class RepairWindow {
    private record Example(String title, String source) {
        @Override public String toString() {
            // Lista rozwijana wyświetla tytuł przykładu.
            return title;
        }
    }

    private static final Example[] EXAMPLES = {
            new Example("Przykład 1", """
                    class Demo {
                        int answer() {
                            int value = 5
                            return value;
                        }
                    }
                    """),
            new Example("Przykład 2", """
                    class Demo {
                        int pick(int n) {
                            if (n == 1) {
                                return 2;
                            else {
                                return 3;
                            }
                        }
                    }
                    """),
            new Example("Przykład 3", """
                    class Demo {
                        void run() {
                            int count = 0;
                            boolean ready = false;
                            if (count = 5) { count = 2; }
                            if (ready = true) { count = 3; }
                        }
                    }
                    """),
            new Example("Przykład 4", """
                    class Demo {
                        boolean same(String a, String b) {
                            return a == b;
                        }
                    }
                    """),
            new Example("Przykład 5", """
                    class Demo {
                        int sum(int[] nums) {
                            int total = 0;
                            for (int i = 0; i <= nums.length; i++) {
                                total = total + nums[i];
                            }
                            return total;
                        }
                    }
                    """),
            new Example("Przykład 6", """
                    class Demo {
                        string name() {
                            return "PatchCraft";
                        }
                    }
                    """),
            new Example("Przykład 7", """
                    class Demo {
                        int size(int[] nums) {
                            return nums.lenght;
                        }
                    }
                    """),
            new Example("Przykład zbiorczy (R01–R10)", """
                    class ScoreDemo {
                        int totalScore(int[] scores) {
                            int total = 0
                            for (int i = 0; i <= scores.lenght; i++) {
                                total = total + scores[i];
                            }
                            if (total = 100) {
                                total = total + 10;
                            }
                            return total;
                        }

                        boolean sameLabel(String first, String second) {
                            return first == second;
                        }

                        string label() {
                            return "Punkty";
                        }

                        int bonus(boolean active) {
                            points = 5;
                            if (active) {
                                return points;
                            }
                        }

                        int previousScore(int score) {
                            score-;
                            return score;
                        }
                    """)
    };

    private static final String BEFORE_REPAIR = "Kliknij „Napraw kod”, aby zobaczyć wynik.";
    private static final DefaultHighlighter.DefaultHighlightPainter CHANGE_PAINTER =
            new DefaultHighlighter.DefaultHighlightPainter(new Color(0xBFECC6));

    private final RepairEngine engine = new RepairEngine();
    private final JTextArea input = editor(new JTextArea(EXAMPLES[0].source()));
    private final JTextArea output = editor(new JTextArea() {
        @Override public String getToolTipText(MouseEvent event) {
            return changeTooltip(event);
        }
    });
    private final JTextArea report = editor(new JTextArea(BEFORE_REPAIR));
    private final JButton applySuggestion = new JButton("Zastosuj sugestię…");
    private RepairEngine.Result result;

    private RepairWindow() {}

    public static void show() {
        new RepairWindow().open();
    }

    private void open() {
        JFrame frame = new JFrame("PatchCraft JavaLite");
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);

        output.setEditable(false);
        ToolTipManager.sharedInstance().registerComponent(output);
        // Edycja wejścia unieważnia poprzedni wynik i powiązane z nim sugestie.
        input.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { clearResult(); }
            @Override public void removeUpdate(DocumentEvent event) { clearResult(); }
            @Override public void changedUpdate(DocumentEvent event) { clearResult(); }
        });
        report.setEditable(false);
        report.setRows(5);

        JButton repair = new JButton("Napraw kod");
        // Dopiero przycisk przekazuje kod z lewego pola do silnika naprawy.
        repair.addActionListener(event -> showResult(engine.repair(input.getText())));
        applySuggestion.setEnabled(false);
        applySuggestion.addActionListener(event -> chooseSuggestion(frame));
        JButton copy = new JButton("Kopiuj wynik");
        copy.addActionListener(event -> {
            if (!output.getText().isEmpty()) {
                Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new StringSelection(output.getText()), null);
            }
        });

        JComboBox<Example> examples = new JComboBox<>(EXAMPLES);
        examples.setMaximumRowCount(EXAMPLES.length);
        examples.getAccessibleContext().setAccessibleName("Przykłady");
        examples.addActionListener(event -> {
            if (examples.getSelectedItem() instanceof Example example) {
                input.setText(example.source());
                input.setCaretPosition(0);
            }
        });

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT));
        actions.add(examples);
        actions.add(repair);
        actions.add(applySuggestion);
        actions.add(copy);

        JSplitPane code = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                panel("Kod do sprawdzenia", input), panel("Kod po naprawie", output));
        code.setResizeWeight(0.5);
        code.setDividerLocation(0.5);

        JPanel content = new JPanel(new BorderLayout(8, 8));
        content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        content.add(actions, BorderLayout.NORTH);
        content.add(code, BorderLayout.CENTER);
        content.add(panel("Raport", report), BorderLayout.SOUTH);
        frame.setContentPane(content);
        frame.setSize(1100, 700);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    private void clearResult() {
        if (result == null) return;
        result = null;
        output.getHighlighter().removeAllHighlights();
        output.setText("");
        report.setText(BEFORE_REPAIR);
        report.setCaretPosition(0);
        applySuggestion.setEnabled(false);
    }

    private void chooseSuggestion(JFrame frame) {
        RepairEngine.Suggestion[] choices = result.suggestions().toArray(RepairEngine.Suggestion[]::new);
        Object selected = JOptionPane.showInputDialog(frame, "Wybierz sugestię do zastosowania w wyniku po prawej.",
                "Zastosuj sugestię", JOptionPane.QUESTION_MESSAGE, null, choices, choices[0]);
        if (selected instanceof RepairEngine.Suggestion suggestion) {
            // Sugestia dotyczy bieżącej wersji kodu w prawym polu.
            showResult(engine.applySuggestion(result, suggestion));
        }
    }

    private void showResult(RepairEngine.Result result) {
        this.result = result;
        output.getHighlighter().removeAllHighlights();
        output.setText(result.source());
        output.setCaretPosition(0);
        // Silnik podaje zakresy względem poprawionego tekstu, więc zaznaczenia trafiają do prawego pola.
        for (RepairEngine.Highlight highlight : result.highlights()) {
            try {
                output.getHighlighter().addHighlight(highlight.start(), highlight.end(), CHANGE_PAINTER);
            } catch (BadLocationException exception) {
                throw new IllegalStateException("Nieprawidłowy zakres zmiany w wyniku.", exception);
            }
        }
        // Raport podaje identyfikatory reguł, a sugestie czekające na decyzję mają osobny opis.
        StringBuilder message = new StringBuilder("Liczba zmian: ").append(result.changes().size());
        for (RepairEngine.Change change : result.changes()) {
            message.append("\n").append(change.rule()).append(" (linia ")
                    .append(change.line()).append("): ").append(change.explanation());
        }
        for (RepairEngine.Suggestion suggestion : result.suggestions()) {
            message.append("\nSugestia ").append(suggestion).append(". ").append(suggestion.explanation());
        }
        for (String diagnostic : result.diagnostics()) message.append("\nUwaga: ").append(diagnostic);
        report.setText(message.toString());
        report.setCaretPosition(0);
        applySuggestion.setEnabled(!result.suggestions().isEmpty());
    }

    private String changeTooltip(MouseEvent event) {
        if (result == null) return null;
        int offset = output.viewToModel2D(event.getPoint());
        for (RepairEngine.Highlight highlight : result.highlights()) {
            if (offset < highlight.start() || offset > highlight.end()) continue;
            try {
                // Współrzędne pozwalają sprawdzić, czy kursor jest nad podświetlonym tekstem.
                Rectangle2D start = output.modelToView2D(highlight.start());
                Rectangle2D end = output.modelToView2D(highlight.end());
                if (start == null || end == null) continue;
                double left = Math.min(start.getX(), end.getX());
                double right = Math.max(start.getX(), end.getX());
                if (event.getY() >= start.getY() && event.getY() < start.getMaxY()
                        && event.getX() >= left && event.getX() < right) {
                    RepairEngine.Change change = highlight.change();
                    return "%s – %s".formatted(change.rule(), change.explanation());
                }
            } catch (BadLocationException exception) {
                return null;
            }
        }
        return null;
    }

    private static JTextArea editor(JTextArea area) {
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
        area.setTabSize(4);
        return area;
    }

    private static JComponent panel(String title, JTextArea area) {
        JPanel panel = new JPanel(new BorderLayout(4, 4));
        panel.add(new JLabel(title), BorderLayout.NORTH);
        panel.add(new JScrollPane(area), BorderLayout.CENTER);
        return panel;
    }
}
