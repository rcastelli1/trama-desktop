package br.com.agenteslocal;

import br.com.agenteslocal.codex.CodexQueueQuota;
import br.com.agenteslocal.codex.CodexSpeed;
import br.com.agenteslocal.model.WorkspaceData;
import br.com.agenteslocal.model.WorkspaceData.ChatMessage;
import br.com.agenteslocal.model.WorkspaceData.ChatThread;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.model.WorkspaceData.Task;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuButton;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.TextArea;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import org.fxmisc.richtext.CodeArea;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class FileWorkspaceCheck {
    private static final String TRACKED_TAIL = "end of comparison line";
    private static final String TRACKED_CONTEXT = "// " + "x".repeat(1_400) + " " + TRACKED_TAIL + "\n";
    private static final String SAMPLE = "export function total() { return 42; }\n"
            + "// line\n".repeat(1_050) + "// " + "x".repeat(1_400) + " end of file";

    public static void main(String[] args) throws Exception {
        Path home = Path.of(System.getenv("AGENTES_LOCAL_HOME"));
        Files.createDirectories(home);
        git(home, "init", "--quiet");
        Files.writeString(home.resolve("tracked.ts"), "const tracked = 0;\n" + TRACKED_CONTEXT);
        git(home, "add", "tracked.ts");
        git(home, "-c", "user.name=Maestro Test", "-c", "user.email=maestro@example.test",
                "commit", "--quiet", "-m", "Initial file");
        Files.writeString(home.resolve("tracked.ts"), "const tracked = 1;\n" + TRACKED_CONTEXT);
        Files.writeString(home.resolve("staged.ts"), "const staged = 2;\n");
        git(home, "add", "staged.ts");
        Files.writeString(home.resolve("sample.ts"), SAMPLE);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Platform.startup(() -> Platform.runLater(() -> {
            Stage stage = new Stage();
            try {
                check(stage, home, finished, failure);
            } catch (Throwable error) {
                finish(stage, finished, failure, error);
            }
        }));
        if (!finished.await(25, TimeUnit.SECONDS)) throw new AssertionError("File workspace check timed out");
        if (failure.get() != null) throw new AssertionError("File workspace regression", failure.get());
        System.out.println("File workspace: OK");
    }

    private static void git(Path home, String... args) throws IOException, InterruptedException {
        var builder = new ProcessBuilder("git", "-C", home.toString()).inheritIO();
        builder.command().addAll(java.util.List.of(args));
        if (builder.start().waitFor() != 0) throw new AssertionError("Git failed: " + String.join(" ", args));
    }

    private static void check(Stage stage, Path home, CountDownLatch finished,
                              AtomicReference<Throwable> failure) throws IOException {
        AgentManagerApp app = new AgentManagerApp();
        app.stage = stage;
        app.data = new WorkspaceData();
        app.data.sidebarCollapsed = true;
        app.usageLoading = true;
        app.codexService.setConfiguredExecutable(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString());
        Project project = Project.create("Projeto", "", home.toString());
        app.data.projects.add(project);
        app.data.activeProjectId = project.id;
        String mainChat = project.activeChat().id;
        ChatThread codex = new ChatThread();
        codex.name = "Revisão";
        codex.codexChat = true;
        codex.codexCanEditFiles = true;
        project.chats.add(codex);
        app.root = new BorderPane();
        Scene scene = new Scene(app.root, 1250, 750);
        scene.getStylesheets().add(FileWorkspaceCheck.class.getResource("/app.css").toExternalForm());
        stage.setScene(scene);
        stage.show();
        app.show("agents");
        layout(app.root);
        require(app.root.lookupAll(".agent-card").isEmpty() && findButton(app.root, "Novo agente") != null,
                "the empty roster offers agent creation");
        app.show("chat");
        layout(app.root);
        require(findButton(app.root, "Novo agente") != null && findButton(app.root, "Novo chat Codex") != null,
                "the empty group chat offers both ways to get started");
        app.show("files");
        layout(app.root);
        openChange(app.root, "tracked.ts");
        require(app.root.lookup(".files-diff-list") != null, "tracked changes still open for comparison");
        checkDiffScroll(app.root, 2);
        findButton(app.root, "Unificado").fire();
        layout(app.root);
        checkDiffScroll(app.root, 1);
        findButton(app.root, "Lado a lado").fire();
        layout(app.root);
        findButton(app.root, "Editar arquivo").fire();
        layout(app.root);
        CodeArea diffEditor = editor(app.root);
        require(diffEditor.getText().equals("const tracked = 1;\n" + TRACKED_CONTEXT)
                && app.root.lookup(".files-diff-previous .files-diff-list") != null,
                "the current file opens for editing beside its previous version");
        checkDiffScroll(app.root, 1);
        ScrollBar editorScroll = (ScrollBar) app.root.lookup(".files-diff-editor .files-code-pane .scroll-bar:horizontal");
        require(editorScroll != null && editorScroll.isVisible(), "the editable column has its own horizontal scrollbar");
        editorScroll.setValue(editorScroll.getMax());
        layout(app.root);
        int tail = diffEditor.getText().indexOf(TRACKED_TAIL);
        var tailBounds = diffEditor.getCharacterBoundsOnScreen(tail, tail + TRACKED_TAIL.length()).orElseThrow();
        var editorBounds = diffEditor.localToScreen(diffEditor.getLayoutBounds());
        require(tailBounds.getMinX() >= editorBounds.getMinX() && tailBounds.getMaxX() <= editorBounds.getMaxX() + 2,
                "the editable column can also display the end of the long line");
        diffEditor.replaceText("const tracked = 3;\n");
        require(Files.readString(home.resolve("tracked.ts")).equals("const tracked = 1;\n" + TRACKED_CONTEXT),
                "editing the current side keeps the draft in memory until saved");
        findButton(app.root, "Voltar à comparação").fire();
        layout(app.root);
        require(app.root.lookup(".files-code-editor") == null, "return opens the read-only comparison");
        Node addedLine = app.root.lookupAll(".files-row-add").stream().filter(HBox.class::isInstance)
                .findFirst().orElseThrow();
        addedLine.fireEvent(new MouseEvent(MouseEvent.MOUSE_CLICKED, 90, 10, 90, 10, MouseButton.PRIMARY, 2,
                false, false, false, false, false, false, false, false, false, true, null));
        layout(app.root);
        require(editor(app.root).getText().equals("const tracked = 3;\n"),
                "double-click reopens the current file with the draft intact");
        findButton(app.root, "Salvar").fire();
        require(Files.readString(home.resolve("tracked.ts")).equals("const tracked = 3;\n")
                && app.root.lookup(".files-diff-editor") != null, "saving keeps the comparison editor open");
        openChange(app.root, "staged.ts");
        require(editor(app.root).getText().equals("const staged = 2;\n"), "a staged new file opens in the editor");
        openChange(app.root, "sample.ts");
        CodeArea editor = editor(app.root);
        require(editor.getText().equals(SAMPLE), "an untracked file opens in full beyond the diff preview limits");
        editor.appendText("\n// Unsaved draft");
        editor.moveTo(7);

        MenuButton fonts = (MenuButton) app.root.lookup(".files-font-menu");
        var courier = fonts.getItems().stream().filter(item -> "Courier New".equals(item.getText())).findFirst();
        var selected = courier.orElseGet(() -> fonts.getItems().get(1));
        selected.fire();
        layout(app.root);
        require(editor.lookupAll(".text").stream().anyMatch(node -> node instanceof Text text
                && text.getFont().getFamily().equals(selected.getText())), "font reached a rendered code token");
        require(selected.getText().equals(app.repository.load().fileEditorFont), "font saved");

        Region explorer = (Region) app.root.lookup(".files-sidebar");
        Node divider = app.root.lookup(".files-explorer-divider");
        double initialWidth = explorer.getWidth();
        divider.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.LEFT, false, false, false, false));
        layout(app.root);
        require(Math.abs(initialWidth - explorer.getWidth() - 16) < 2, "explorer resized without replacing it");
        require(app.repository.load().fileExplorerWidth < initialWidth, "explorer width saved");
        double beforeDrag = explorer.getWidth();
        divider.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 420, true));
        divider.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 470, true));
        layout(app.root);
        divider.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 470, false));
        require(Math.abs(explorer.getWidth() - beforeDrag - 50) < 2, "mouse drag resized the explorer");

        Button toggle = (Button) app.root.lookup(".files-chat-toggle");
        toggle.fire();
        layout(app.root);
        FileChatPane dock = (FileChatPane) app.root.lookup(".file-chat-pane");
        require(dock != null && dock.getWidth() > 200, "dock is visible");
        @SuppressWarnings("unchecked")
        ComboBox<ChatThread> choices = (ComboBox<ChatThread>) dock.lookup(".file-chat-chooser");
        Task queued = new Task();
        queued.chatId = codex.id;
        queued.agentId = ChatThread.CODEX_ID;
        project.tasks.add(queued);
        app.data.codexQueueQuota.holdAfterFailure(System.currentTimeMillis(), 0);
        choices.getSelectionModel().select(codex);
        layout(app.root);
        Label queueStatus = (Label) dock.lookup(".file-chat-queue-status");
        require(queueStatus.isVisible() && queueStatus.getText().startsWith("1 mensagem na fila"),
                "the selected conversation reports its own queue during the quota hold");
        choices.getSelectionModel().select(project.chat(mainChat));
        require(!queueStatus.isVisible(), "an empty conversation hides the queue and quota status");
        choices.getSelectionModel().select(codex);
        require(queueStatus.isVisible(), "returning to the conversation restores its queue status");
        project.tasks.remove(queued);
        app.data.codexQueueQuota = new CodexQueueQuota();
        dock.refresh();
        MenuButton model = (MenuButton) dock.lookup(".chat-model-menu");
        model.show();
        Menu speed = (Menu) model.getItems().getFirst();
        speed.getItems().stream().filter(item -> item.getText().startsWith("Rápida")).findFirst().orElseThrow().fire();
        model.hide();
        TextArea input = (TextArea) dock.lookup(".file-chat-input");
        input.setText("Revisar o código por favor.");
        input.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false, false, false));
        require("files".equals(app.screen) && mainChat.equals(project.activeChatId), "send kept the editor and main chat");
        require(codex.messages.stream().anyMatch(message -> message.text.equals("Revisar o código por favor.")),
                "send used the selected chat");
        require(project.approvals.size() == 1 && input.getText().isEmpty(), "send kept the real approval flow");
        model.show();
        speed = (Menu) model.getItems().getFirst();
        speed.getItems().stream().filter(item -> "Normal".equals(item.getText())).findFirst().orElseThrow().fire();
        model.hide();
        Project saved = app.repository.load().activeProject();
        require(saved.chat(codex.id).codexSpeed == CodexSpeed.NORMAL, "changed chat speed saved");
        require(saved.tasks.getFirst().codexSpeed == CodexSpeed.FAST, "pending task kept its original speed");
        input.setText("Rascunho lateral");
        toggle.fire();
        require(app.root.lookup(".file-chat-pane") == null, "close removes the dock");
        toggle.fire();
        require(app.root.lookup(".file-chat-input") == input && "Rascunho lateral".equals(input.getText()), "draft survives reopen");

        codex.messages.add(ChatMessage.of("agent", ChatThread.CODEX_ID, "Codex", "Mensagem de teste"));
        app.refreshVisibleChat();
        Platform.runLater(() -> {
            try {
                layout(app.root);
                require(app.root.lookup(".files-code-editor") == editor && editor.getCaretPosition() == 7
                        && editor.getText().endsWith("Unsaved draft"), "background activity preserved the editor");
                require(dock.lookupAll(".message-bubble").size() >= 2, "incoming message reached the dock");
                require(app.repository.load().activeProject().fileChatId.equals(codex.id), "selected chat saved");
                editor.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.S, false, true, false, false));
                require(Files.readString(home.resolve("sample.ts")).equals(SAMPLE + "\n// Unsaved draft"),
                        "the shortcut saves the edited file in full");
                findButton(app.root, "Ver alterações").fire();
                layout(app.root);
                require(findButton(app.root, "Unificado").getStyleClass().contains("selected"),
                        "the optional diff for a new file opens in one column");
                require(app.root.lookup(".files-diff-list").lookupAll(".files-code-token").stream().anyMatch(node -> node instanceof Text text
                        && text.getFont().getFamily().equals(selected.getText())), "diff uses the same font");
                Button adjust = findButton(app.root, "Pedir ajuste");
                require(adjust != null, "the diff offers a file adjustment");
                adjust.fire();
                layout(app.root);
                TextArea chatInput = (TextArea) app.root.lookup(".chat-input");
                require(project.activeChatId.equals(codex.id) && chatInput.getText().equals(
                        "Rascunho lateral\n\nRevise e ajuste o arquivo sample.ts: "),
                        "the file adjustment uses the Codex chat and preserves its draft");
                finish(stage, finished, failure, null);
            } catch (Throwable error) {
                finish(stage, finished, failure, error);
            }
        });
    }

    private static void layout(BorderPane root) {
        root.applyCss();
        root.layout();
    }

    private static void checkDiffScroll(BorderPane root, int columns) {
        ScrollBar horizontal = (ScrollBar) root.lookup(".files-diff-horizontal");
        require(horizontal != null && horizontal.isVisible() && horizontal.getMax() > 2_000,
                "long lines have a horizontal scrollbar that extends past the old preview limit");
        var lines = root.lookup(".files-diff-list").lookupAll(".files-code-token").stream()
                .map(Text.class::cast).filter(text -> text.getText().endsWith(TRACKED_TAIL)).toList();
        require(lines.size() == columns, "each visible comparison column includes the full line");
        horizontal.setValue(horizontal.getMax());
        layout(root);
        for (Text text : lines) {
            Node code = text.getParent().getParent().getParent();
            double end = text.localToScene(text.getLayoutBounds()).getMaxX();
            var viewport = code.localToScene(code.getLayoutBounds());
            require(end > viewport.getMinX() && end <= viewport.getMaxX() + 1,
                    "the end of a long line is visible at the right edge of the scrollbar");
        }
    }

    private static void openChange(BorderPane root, String path) {
        root.lookupAll(".files-change-button").stream().map(Button.class::cast)
                .filter(button -> path.equals(button.getTooltip().getText())).findFirst().orElseThrow().fire();
        layout(root);
    }

    private static CodeArea editor(BorderPane root) {
        CodeArea editor = (CodeArea) root.lookup(".files-code-editor");
        require(editor != null, "the editor is visible");
        return editor;
    }

    private static Button findButton(BorderPane root, String text) {
        return root.lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(button -> text.equals(button.getText())).findFirst().orElse(null);
    }

    private static MouseEvent mouse(javafx.event.EventType<MouseEvent> type, double screenX, boolean pressed) {
        return new MouseEvent(type, 4, 20, screenX, 100, MouseButton.PRIMARY, 1,
                false, false, false, false, pressed, false, false, false, false, false, null);
    }

    private static void require(boolean passed, String check) {
        if (!passed) throw new AssertionError(check);
    }

    private static void finish(Stage stage, CountDownLatch finished, AtomicReference<Throwable> failure, Throwable error) {
        failure.set(error);
        stage.close();
        finished.countDown();
        Platform.exit();
    }
}
