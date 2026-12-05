package br.com.agenteslocal.files;

import javafx.animation.PauseTransition;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.util.Duration;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.LineNumberFactory;

import java.io.IOException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Editable code surface with line numbers, syntax color, explicit save, and debounced auto-save. */
public final class FileEditorPane extends BorderPane {
    private final ProjectFileEditor.Document document;
    private final BooleanSupplier autoSave;
    private final Consumer<String> error;
    private final Runnable onSave;
    private final Runnable onChange;
    private final CodeArea area = new CodeArea();
    private final FileMiniMap miniMap = new FileMiniMap(area);
    private final Label status = new Label();
    private final PauseTransition saveDelay = new PauseTransition(Duration.millis(850));
    private final PauseTransition highlightDelay = new PauseTransition(Duration.millis(170));
    private final PauseTransition miniMapDelay = new PauseTransition(Duration.millis(170));

    public FileEditorPane(ProjectFileEditor.Document document, BooleanSupplier autoSave,
                          Consumer<String> error, Runnable onSave, Runnable onChange) {
        this.document = document;
        this.autoSave = autoSave;
        this.error = error;
        this.onSave = onSave;
        this.onChange = onChange;
        getStyleClass().add("files-code-pane");
        area.getStyleClass().add("files-code-editor");
        area.setParagraphGraphicFactory(LineNumberFactory.get(area));
        area.setWrapText(false);
        area.replaceText(document.text());
        area.moveTo(0);
        colorize();
        miniMap.update(document.text());
        area.textProperty().addListener((ignored, previous, current) -> {
            document.edit(current);
            updateStatus();
            onChange.run();
            if (current.length() < 150_000) highlightDelay.playFromStart();
            miniMapDelay.playFromStart();
            if (autoSave.getAsBoolean() && document.dirty()) saveDelay.playFromStart();
            else saveDelay.stop();
        });
        area.caretPositionProperty().addListener((ignored, previous, current) -> updateStatus());
        area.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, event -> {
            if (event.isShortcutDown() && event.getCode() == KeyCode.S) {
                saveNow();
                event.consume();
            }
        });
        saveDelay.setOnFinished(event -> saveNow());
        highlightDelay.setOnFinished(event -> colorize());
        miniMapDelay.setOnFinished(event -> miniMap.update(area.getText()));
        status.getStyleClass().add("files-status");
        status.setTooltip(new Tooltip(document.path()));
        HBox surface = new HBox(new VirtualizedScrollPane<>(area), miniMap);
        HBox.setHgrow(surface.getChildren().getFirst(), Priority.ALWAYS);
        setCenter(surface);
        updateStatus();
    }

    public ProjectFileEditor.Document document() { return document; }

    public void setCodeFont(String family) { area.setStyle(EditorFonts.style(family)); }

    public void setMiniMapVisible(boolean visible) {
        miniMap.setManaged(visible);
        miniMap.setVisible(visible);
    }

    public void refreshStatus() { updateStatus(); }

    public Label statusBar() { return status; }

    public void goToLine(int line) {
        int paragraph = Math.max(0, Math.min(area.getParagraphs().size() - 1, line - 1));
        area.moveTo(paragraph, 0);
        area.showParagraphAtTop(paragraph);
        area.requestFocus();
    }

    public void saveNow() {
        saveDelay.stop();
        try {
            document.save();
            updateStatus();
            onSave.run();
        } catch (IOException failure) {
            error.accept(failure.getMessage());
        }
    }

    public void cancelPendingSave() {
        saveDelay.stop();
        highlightDelay.stop();
        miniMapDelay.stop();
    }

    private void colorize() {
        String text = area.getText();
        if (!text.isEmpty() && text.length() < 150_000) area.setStyleSpans(0, CodeHighlighting.styles(text));
    }

    private void updateStatus() {
        int caret = area.getCaretPosition();
        int paragraph = area.getCurrentParagraph();
        int column = caret - area.getAbsolutePosition(paragraph, 0) + 1;
        String file = document.path().toLowerCase(java.util.Locale.ROOT);
        String language = file.endsWith(".java") ? "Java"
                : file.endsWith(".tsx") ? "TypeScript React"
                : file.endsWith(".ts") ? "TypeScript"
                : file.endsWith(".jsx") ? "JavaScript React"
                : file.endsWith(".js") ? "JavaScript"
                : file.endsWith(".py") ? "Python"
                : file.endsWith(".html") ? "HTML"
                : file.endsWith(".css") || file.endsWith(".scss") ? "CSS" : "Texto";
        status.setText((document.dirty() ? "● Não salvo" : "Salvo")
                + "    Ln " + (paragraph + 1) + ", Col " + column
                + "    UTF-8    " + language
                + (autoSave.getAsBoolean() ? "    Automático" : "    Ctrl+S"));
    }
}
