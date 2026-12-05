package br.com.agenteslocal;

import br.com.agenteslocal.chat.ChatMentionMenu;
import br.com.agenteslocal.chat.LongTextAttachment;
import br.com.agenteslocal.chat.QueuedMessages;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.ChatMessage;
import br.com.agenteslocal.model.WorkspaceData.ChatThread;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.window.UiIcons;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Side;
import javafx.scene.control.Button;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextArea;
import javafx.scene.input.Clipboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.List;

final class FileChatPane extends BorderPane {
    private final FilesScreen app;
    private final Project project;
    private final ComboBox<ChatThread> conversations = new ComboBox<>();
    private final ContextMenu optionsMenu = new ContextMenu();
    private final Label status;
    private final VBox top;
    private final VBox draftExtras = new VBox(5);
    private ChatThread chat;
    private VBox messages;
    private ChatHistory history;
    private TextArea input;
    private MenuButton modelMenu;
    private boolean updatingChoices;

    FileChatPane(FilesScreen app, Project project, Runnable close) {
        this.app = app;
        this.project = project;
        getStyleClass().add("file-chat-pane");
        setMinSize(0, 0);
        setMaxWidth(356);
        Button add = app.fileIconButton("plus", "Novo chat Codex", this::createChat);
        Button hide = app.fileIconButton("x", "Fechar chat lateral", close);
        HBox header = app.row(7, app.label("Chat lateral", "row-title"), app.grow(), add, hide);
        conversations.setAccessibleText("Conversas do projeto");
        conversations.setMaxWidth(Double.MAX_VALUE);
        conversations.setMinWidth(0);
        conversations.getStyleClass().add("file-chat-chooser");
        conversations.setConverter(new StringConverter<>() {
            @Override public String toString(ChatThread value) {
                return value == null ? "" : value.name + (value.isCodex() ? " · Codex" : "");
            }

            @Override public ChatThread fromString(String value) { return null; }
        });
        conversations.setCellFactory(list -> new ListCell<>() {
            @Override protected void updateItem(ChatThread item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    return;
                }
                Label name = new Label(conversations.getConverter().toString(item));
                name.setMinWidth(0);
                setGraphic(app.row(6, name, app.grow(), app.conversationActivity(project, item, true)));
            }
        });
        conversations.valueProperty().addListener((observable, before, after) -> {
            if (updatingChoices || after == null) return;
            openConversation(after);
            app.save();
        });
        HBox.setHgrow(conversations, Priority.ALWAYS);
        Button options = app.fileIconButton("ellipsis", "Opções da conversa", () -> {});
        optionsMenu.getStyleClass().add("chat-context-menu");
        options.setContextMenu(optionsMenu);
        options.setOnAction(event -> optionsMenu.show(options, Side.BOTTOM, 0, 0));
        status = app.label("", "tiny-muted");
        status.getStyleClass().add("file-chat-queue-status");
        status.setTextOverrun(OverrunStyle.ELLIPSIS);
        status.setMaxWidth(Double.MAX_VALUE);
        status.setWrapText(true);
        status.visibleProperty().bind(status.textProperty().isNotEmpty());
        status.managedProperty().bind(status.visibleProperty());
        top = new VBox(8, header, app.row(6, conversations, options), new Region(), status);
        top.getStyleClass().add("file-chat-header");
        setTop(top);

        ChatThread selected = project.chat(project.fileChatId);
        if (selected == null) selected = project.activeChat();
        openConversation(selected);
    }

    boolean isShowing(Project current, ChatThread conversation) {
        return project.id.equals(current.id) && chat.id.equals(conversation.id);
    }

    private void createChat() {
        ChatThread created = app.promptCodexChat(project);
        if (created == null) return;
        openConversation(created);
        app.save();
        focusComposer();
    }

    private void openConversation(ChatThread selected) {
        chat = selected;
        project.fileChatId = chat.id;
        messages = new VBox(10);
        messages.getStyleClass().add("messages");
        history = new ChatHistory(messages);
        app.observeConversationHistory(chat, history);
        top.getChildren().set(2, app.conversationActivity(project, chat, false));
        setCenter(history);
        setBottom(composer(selected));
        configureOptions(selected);
        refreshChoices();
        refreshDraft();
        refresh();
        history.goToEnd();
    }

    private void refreshChoices() {
        updatingChoices = true;
        try {
            conversations.setItems(FXCollections.observableArrayList(project.chats));
            conversations.setValue(chat);
        } finally {
            updatingChoices = false;
        }
    }

    private void configureOptions(ChatThread selected) {
        MenuItem full = new MenuItem("Abrir na tela de Chat");
        full.setOnAction(event -> app.selectChat(project, selected));
        optionsMenu.getItems().setAll(full);
        if (selected.isCodex()) {
            CheckMenuItem edit = new CheckMenuItem("Permitir edição de arquivos");
            edit.setSelected(selected.codexCanEditFiles);
            edit.setOnAction(event -> {
                selected.codexCanEditFiles = edit.isSelected();
                app.save();
            });
            CheckMenuItem context = new CheckMenuItem("Consultar outros chats");
            context.setSelected(selected.codexMayReadOtherChats);
            context.setOnAction(event -> {
                selected.codexMayReadOtherChats = context.isSelected();
                app.save();
            });
            optionsMenu.getItems().addAll(edit, context);
        }
        optionsMenu.getItems().add(new SeparatorMenuItem());
        optionsMenu.getItems().addAll(app.conversationRemovalItems(project, selected, this::resume));
    }

    private VBox composer(ChatThread selected) {
        String key = project.id + ":" + selected.id;
        TextArea field = new TextArea(app.drafts.getOrDefault(key, "")) {
            @Override public void paste() {
                Clipboard clipboard = Clipboard.getSystemClipboard();
                String pasted = clipboard.hasString() ? clipboard.getString() : null;
                if (LongTextAttachment.shouldAttach(pasted)) app.attachLongText(project, selected, pasted, true);
                else super.paste();
            }
        };
        input = field;
        field.setPromptText(selected.isCodex() ? "Escreva para o Codex" : "Escreva uma mensagem");
        field.getStyleClass().addAll("chat-input", "file-chat-input");
        field.setWrapText(true);
        field.setPrefRowCount(2);
        field.setMinHeight(50);
        HBox.setHgrow(field, Priority.ALWAYS);
        field.textProperty().addListener((observable, before, after) -> app.drafts.put(key, after));
        field.addEventFilter(KeyEvent.KEY_PRESSED, event -> app.pasteChatAttachment(project, selected, event));
        List<Agent> agents = selected.isCodex() ? List.of() : selected.isPrivate()
                ? project.agents.stream().filter(agent -> agent.id.equals(selected.privateAgentId)).toList() : project.agents;
        ChatMentionMenu mentions = new ChatMentionMenu(field, agents, agent -> {},
                getClass().getResource("/app.css").toExternalForm());
        Runnable send = () -> {
            if (!app.sendComposerMessage(project, selected, field, history, true)) return;
            field.clear();
            refreshDraft();
            field.requestFocus();
        };
        field.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER && event.isShiftDown()) {
                field.replaceSelection("\n");
                event.consume();
            } else if (!mentions.handleKey(event) && event.getCode() == KeyCode.ENTER) {
                event.consume();
                send.run();
            }
        });
        Button submit = app.button("", "chat-send", send);
        submit.setGraphic(UiIcons.icon("send-horizontal", 18));
        submit.setAccessibleText("Enviar mensagem");
        Button attach = app.fileIconButton("paperclip", "Anexar arquivo", () -> app.attachFiles(project, selected));
        Button latest = app.fileIconButton("chevron-down", "Ir para as últimas mensagens", () -> history.goToEnd());
        HBox actions = app.row(6, attach, app.grow(), latest, submit);
        modelMenu = selected.isCodex() ? app.codexModelMenu(selected) : null;
        if (modelMenu != null) actions.getChildren().add(1, modelMenu);
        VBox box = new VBox(6, field, actions);
        box.getStyleClass().add("chat-composer");
        if (draftExtras.getParent() instanceof VBox previous) previous.getChildren().remove(draftExtras);
        VBox body = new VBox(6, draftExtras, box);
        body.getStyleClass().add("file-chat-composer");
        return body;
    }

    void refreshDraft() {
        String key = project.id + ":" + chat.id;
        draftExtras.getChildren().clear();
        ChatMessage reply = app.replyDrafts.get(key);
        if (reply != null) draftExtras.getChildren().add(app.replyDraftPreview(project, chat, reply));
        var notes = app.annotationDrafts.get(key);
        if (notes != null && !notes.isEmpty()) draftExtras.getChildren().add(app.annotationDraftPreview(project, chat, notes));
        var files = app.pendingAttachments.getOrDefault(key, List.of());
        if (!files.isEmpty()) {
            FlowPane previews = new FlowPane(5, 5);
            previews.getStyleClass().add("chat-attachment-list");
            for (String file : files) previews.getChildren().add(app.attachmentPreview(project, key, file, true));
            draftExtras.getChildren().add(previews);
        }
        draftExtras.setManaged(!draftExtras.getChildren().isEmpty());
    }

    void resume() {
        refresh();
        refreshChoices();
        configureOptions(chat);
        if (modelMenu != null) modelMenu.setText(app.chatModelLabel(chat));
        String draft = app.drafts.getOrDefault(project.id + ":" + chat.id, "");
        if (!draft.equals(input.getText())) {
            input.setText(draft);
            input.positionCaret(draft.length());
        }
        refreshDraft();
    }

    void refresh() {
        if (project.chat(chat.id) == null) {
            openConversation(project.activeChat());
            return;
        }
        if (!conversations.getItems().equals(project.chats)) refreshChoices();
        boolean follow = history.isAtEnd();
        history.preservePosition();
        app.renderFileChatTimeline(project, chat, messages);
        if (messages.getChildren().isEmpty()) {
            Label empty = app.label("Envie uma mensagem para começar.", "muted");
            empty.setWrapText(true);
            messages.getChildren().add(empty);
        }
        if (follow) history.goToEnd();
        status.setText(conversationStatus());
    }

    private String conversationStatus() {
        var tasks = QueuedMessages.forChat(project, chat);
        if (tasks.isEmpty()) return "";
        String count = tasks.size() + (tasks.size() == 1 ? " mensagem na fila" : " mensagens na fila");
        if (app.data.codexQueueQuota.blocked() && tasks.stream().anyMatch(task -> "Na fila".equals(task.status)))
            return count + " · Retoma após a renovação do limite";
        return count;
    }

    void focusComposer() { Platform.runLater(input::requestFocus); }

    void jumpToMessage(String id) { app.jumpToMessage(history, messages, id); }
}
