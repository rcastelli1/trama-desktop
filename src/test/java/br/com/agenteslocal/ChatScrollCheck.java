package br.com.agenteslocal;

import br.com.agenteslocal.codex.CodexQueueQuota;
import br.com.agenteslocal.model.WorkspaceData;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.ChatMessage;
import br.com.agenteslocal.model.WorkspaceData.ChatThread;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.model.WorkspaceData.Task;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class ChatScrollCheck {
    public static void main(String[] args) throws Exception {
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Platform.startup(() -> Platform.runLater(() -> {
            Stage stage = new Stage();
            try {
                run(stage, finished, failure);
            } catch (Throwable error) {
                finish(stage, finished, failure, error);
            }
        }));
        if (!finished.await(20, TimeUnit.SECONDS)) throw new AssertionError("JavaFX check timed out");
        if (failure.get() != null) throw new AssertionError("Chat scroll regression", failure.get());
        System.out.println("Chat scroll: OK");
    }

    private static void run(Stage stage, CountDownLatch finished, AtomicReference<Throwable> failure) {
        AgentManagerApp app = new AgentManagerApp();
        app.stage = stage;
        app.data = new WorkspaceData();
        app.usageLoading = true;
        Project project = Project.create("Chat de teste", "", "");
        project.agents.add(Agent.template("Agente de teste", "", "", "#6c9ed6", false));
        project.normalize();
        app.data.projects.add(project);
        app.data.activeProjectId = project.id;
        var chat = project.activeChat();
        var agent = project.agents.getFirst();
        for (int index = 0; index < 40; index++) {
            chat.messages.add(ChatMessage.of("agent", agent.id, agent.name, "Mensagem " + index
                    + "\n" + "Trecho da resposta com quebra de linha e texto longo.\n".repeat(index % 9)));
        }
        app.root = new BorderPane();
        Scene scene = new Scene(app.root, 1280, 780);
        scene.getStylesheets().add(ChatScrollCheck.class.getResource("/app.css").toExternalForm());
        stage.setScene(scene);
        stage.show();
        app.show("chat");
        afterLayout(scene, () -> {
            try {
                checkUpdates(stage, finished, failure, app, project);
            } catch (Throwable error) {
                finish(stage, finished, failure, error);
            }
        });
    }

    private static void checkUpdates(Stage stage, CountDownLatch finished, AtomicReference<Throwable> failure,
                                     AgentManagerApp app, Project project) {
        var chat = project.activeChat();
        var agent = project.agents.getFirst();
        if (!app.chatHistory.isAtEnd()) throw new AssertionError("Newly opened chat did not start at the end");
        TextArea composer = (TextArea) app.root.lookup(".chat-input");
        composer.setText("Rascunho em edição");
        composer.requestFocus();
        composer.positionCaret(5);
        app.root.layout();
        Node viewport = app.chatHistory.lookup(".viewport");
        double maximum = app.chatTimeline.getHeight() - viewport.getLayoutBounds().getHeight();
        app.chatHistory.scrollTo(maximum * .56);
        Node anchor = app.chatTimeline.getChildren().stream()
                .filter(node -> relativeY(node, viewport) >= 0).findFirst().orElseThrow();
        String anchorId = (String) anchor.getUserData();
        double expected = relativeY(anchor, viewport);
        Task queued = new Task();
        queued.title = "Uma tarefa na fila";
        queued.chatId = chat.id;
        queued.agentId = agent.id;
        ChatHistory originalHistory = app.chatHistory;
        Runnable batch = new Runnable() {
            private int step;

            @Override public void run() {
                try {
                    for (int index = 0; index < 3; index++) {
                        ChatMessage note = ChatMessage.of("progress", agent.id, agent.name,
                                "Atualização " + step + "\n" + "Texto de progresso da tarefa.\n".repeat(25));
                        note.progressType = "note";
                        note.taskId = "in-progress";
                        chat.messages.add(note);
                        app.refreshVisibleChat();
                    }
                    if (step == 1) project.tasks.add(queued);
                    if (step == 2) app.data.codexQueueQuota.holdAfterFailure(System.currentTimeMillis(), 0);
                    if (step == 3) chat.messages.removeFirst();
                    if (step == 4) {
                        project.tasks.remove(queued);
                        app.data.codexQueueQuota = new CodexQueueQuota();
                    }
                    afterLayout(stage.getScene(), () -> {
                        try {
                            if (app.chatHistory != originalHistory) throw new AssertionError("Viewport replaced");
                            Node current = app.chatTimeline.getChildren().stream()
                                    .filter(node -> anchorId.equals(node.getUserData())).findFirst().orElseThrow();
                            if (current != anchor) throw new AssertionError("An unchanged visible message was recreated");
                            double actual = relativeY(current, app.chatHistory.lookup(".viewport"));
                            if (Math.abs(expected - actual) > 2)
                                throw new AssertionError("Step " + step + ": expected " + expected + ", found " + actual);
                            if (app.root.lookup(".chat-input") != composer || !composer.isFocused()
                                    || composer.getCaretPosition() != 5 || !"Rascunho em edição".equals(composer.getText())) {
                                throw new AssertionError("Refresh changed the composer draft, focus, or caret");
                            }
                            if (++step < 8) run();
                            else checkReplyAtEnd(stage, finished, failure, app, project);
                        } catch (Throwable error) {
                            finish(stage, finished, failure, error);
                        }
                    });
                } catch (Throwable error) {
                    finish(stage, finished, failure, error);
                }
            }
        };
        batch.run();
    }

    private static void checkReplyAtEnd(Stage stage, CountDownLatch finished, AtomicReference<Throwable> failure,
                                        AgentManagerApp app, Project project) {
        app.chatHistory.goToEnd();
        afterLayout(stage.getScene(), () -> {
            try {
                var chat = project.activeChat();
                var agent = project.agents.getFirst();
                chat.messages.add(ChatMessage.of("agent", agent.id, agent.name, "Resposta final do agente"));
                app.refreshVisibleChat();
                afterLayout(stage.getScene(), () -> {
                    try {
                        if (app.chatHistory.isAtEnd())
                            throw new AssertionError("An incoming reply moved the reader down");
                        checkChatQueues(stage, finished, failure, app, project);
                    } catch (Throwable error) {
                        finish(stage, finished, failure, error);
                    }
                });
            } catch (Throwable error) {
                finish(stage, finished, failure, error);
            }
        });
    }

    private static void checkChatQueues(Stage stage, CountDownLatch finished, AtomicReference<Throwable> failure,
                                        AgentManagerApp app, Project project) {
        ChatThread group = project.activeChat();
        ChatThread codex = new ChatThread();
        codex.codexChat = true;
        project.chats.add(codex);
        ChatThread empty = new ChatThread();
        project.chats.add(empty);
        for (int index = 1; index <= 5; index++) {
            Task task = new Task();
            task.title = "Fila do grupo " + index;
            task.chatId = group.id;
            task.agentId = project.agents.getFirst().id;
            project.tasks.add(task);
        }
        Task other = new Task();
        other.title = "Fila do Codex";
        other.chatId = codex.id;
        other.agentId = ChatThread.CODEX_ID;
        project.tasks.add(other);
        app.data.codexQueueQuota.holdAfterFailure(System.currentTimeMillis(), 0);
        project.activeChatId = codex.id;
        app.show("chat");
        assertQueue(app, "Fila do Codex", 1);
        project.activeChatId = empty.id;
        app.show("chat");
        if (app.root.lookup(".chat-queue") != null || app.root.lookup(".chat-quota-notice") != null)
            throw new AssertionError("A fila ficou aberta em uma conversa vazia");
        project.activeChatId = group.id;
        app.show("chat");
        assertQueue(app, "Fila do grupo", 5);
        ScrollPane queue = (ScrollPane) app.root.lookup(".chat-queue .main-scroll");
        queue.setVvalue(0.7);
        app.refreshVisibleChat();
        afterLayout(stage.getScene(), () -> {
            try {
                assertQueue(app, "Fila do grupo", 5);
                ScrollPane refreshed = (ScrollPane) app.root.lookup(".chat-queue .main-scroll");
                if (Math.abs(refreshed.getVvalue() - 0.7) > 0.02)
                    throw new AssertionError("A atualização reiniciou a rolagem da fila");
                finish(stage, finished, failure, null);
            } catch (Throwable error) {
                finish(stage, finished, failure, error);
            }
        });
    }

    private static void assertQueue(AgentManagerApp app, String prefix, int count) {
        app.root.applyCss();
        app.root.layout();
        var previews = app.root.lookupAll(".chat-queue-text");
        if (previews.size() != count || previews.stream().anyMatch(node -> !((Label) node).getText().startsWith(prefix)))
            throw new AssertionError("A fila incluiu mensagens de outra conversa");
    }

    private static void afterLayout(Scene scene, Runnable check) {
        Runnable listener = new Runnable() {
            private int pulses = 3;

            @Override public void run() {
                if (--pulses > 0) {
                    Platform.requestNextPulse();
                    return;
                }
                scene.removePostLayoutPulseListener(this);
                Platform.runLater(check);
            }
        };
        scene.addPostLayoutPulseListener(listener);
        Platform.requestNextPulse();
    }

    private static double relativeY(Node row, Node viewport) {
        return row.localToScene(0, 0).getY() - viewport.localToScene(0, 0).getY();
    }

    private static void finish(Stage stage, CountDownLatch finished, AtomicReference<Throwable> failure, Throwable error) {
        failure.set(error);
        stage.close();
        finished.countDown();
        Platform.exit();
    }
}
