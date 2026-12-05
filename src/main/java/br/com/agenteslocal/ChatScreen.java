package br.com.agenteslocal;

import br.com.agenteslocal.application.ChatRemovalService;
import br.com.agenteslocal.window.ModalStyle;
import br.com.agenteslocal.character.AgentCharacterView;
import br.com.agenteslocal.chat.ChatMentionMenu;
import br.com.agenteslocal.chat.LongTextAttachment;
import br.com.agenteslocal.chat.QueuedMessages;
import br.com.agenteslocal.chat.SelectableMessageText;
import br.com.agenteslocal.codex.CodexModelCatalog.Model;
import br.com.agenteslocal.codex.CodexSpeed;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.Approval;
import br.com.agenteslocal.model.WorkspaceData.ChatAnnotation;
import br.com.agenteslocal.model.WorkspaceData.ChatMessage;
import br.com.agenteslocal.model.WorkspaceData.ChatThread;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.model.WorkspaceData.Task;
import br.com.agenteslocal.window.WindowsVoiceTyping;
import br.com.agenteslocal.window.UiIcons;
import javafx.animation.FadeTransition;
import javafx.animation.Animation;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyEvent;
import javafx.scene.image.Image;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Text;
import javafx.stage.Popup;
import javafx.util.Duration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Chat page layout, composer, and conversation navigation. */
abstract class ChatScreen extends ProjectsScreen {
    static final String DEFAULT_CODEX_MODEL = "Padrão do Codex";
    private static final double COLLAPSED_MESSAGE_HEIGHT = 220;
    private static final Object ROW_REVISION = new Object();
    private static final Object AVATAR_WORKING = new Object();
    private final Set<String> expandedMessages = new HashSet<>();
    private BorderPane chatLayout;
    private BorderPane chatCenter;
    private TextField chatSearch;
    private VBox chatQueueHost;
    private ScrollPane chatQueueScroll;
    private Button chatSchedules;
    private ScrollPane chatInspector;
    private boolean chatRefreshPending;

    Node chat() { return chat(false); }

    @Override void refreshVisibleChat() {
        if (chatRefreshPending) return;
        chatRefreshPending = true;
        Platform.runLater(() -> {
            chatRefreshPending = false;
            if ("files".equals(screen)) {
                refreshFileChat();
                if (project() != null) refreshChatNavigation(project());
                return;
            }
            if (!"chat".equals(screen) || project() == null || root.getCenter() != chatLayout) return;
            Project current = project();
            if (current.id.equals(lastChatProjectId) && current.activeChat().id.equals(lastChatId)) chat(true);
        });
    }

    abstract void refreshFileChat();

    abstract boolean refreshFileChatComposer(Project project, ChatThread chat);

    void refreshConversationComposer(Project project, ChatThread chat) {
        if (refreshFileChatComposer(project, chat)) return;
        show("chat");
        Platform.runLater(() -> {
            if (root.lookup(".chat-input") instanceof TextInputControl input) input.requestFocus();
        });
    }

    private Node chat(boolean activityOnly) {
        Project project = project();
        ChatThread chat = project.activeChat();
        Agent privateAgent = chat.isPrivate() ? project.agent(chat.privateAgentId) : null;
        String chatKey = project.id + ":" + chat.id;
        boolean reuseHistory = project.id.equals(lastChatProjectId) && chat.id.equals(lastChatId)
                && chatLayout != null && root.getCenter() == chatLayout;
        boolean followCompletion = reuseHistory && chatHistory.isAtEnd() && !chat.unseenCompletionIds.isEmpty();
        if (reuseHistory) {
            chatHistory.preservePosition();
        } else {
            chatLayout = new BorderPane();
            chatLayout.getStyleClass().add("chat-layout");
            chatCenter = new BorderPane();
            chatCenter.getStyleClass().add("chat-center");
            chatCenter.addEventFilter(KeyEvent.KEY_PRESSED, event -> pasteChatAttachment(project, event));
            chatLayout.setCenter(chatCenter);
        }
        BorderPane layout = chatLayout;
        BorderPane center = chatCenter;
        VBox messages = reuseHistory ? chatTimeline : new VBox(18);
        if (!reuseHistory) messages.getStyleClass().add("messages");
        String searchText = reuseHistory ? chatSearch.getText() : "";
        boolean searchOpen = reuseHistory && chatSearch.isVisible();
        renderChatSearch(project, chat, messages, searchText, reuseHistory, activityOnly);
        if (followCompletion && searchText.isBlank()) chatHistory.goToEnd();
        lastChatId = chat.id;
        lastChatProjectId = project.id;
        if (activityOnly) {
            replaceChatQueue(project, chat);
            refreshChatNavigation(project);
            if (chatSchedules != null) chatSchedules.setText(chatScheduleTitle(project, chat));
            double inspectorPosition = chatInspector.getVvalue();
            chatInspector.setContent(buildChatInspector(project, chat));
            chatInspector.setVvalue(inspectorPosition);
            return layout;
        }

        TextArea input = new TextArea(drafts.getOrDefault(chatKey, "")) {
            @Override public void paste() {
                Clipboard clipboard = Clipboard.getSystemClipboard();
                String pasted = clipboard.hasString() ? clipboard.getString() : null;
                if (LongTextAttachment.shouldAttach(pasted)) {
                    attachLongText(project, chat, pasted, true);
                    return;
                }
                super.paste();
            }
        };
        input.setPromptText(chat.isCodex() ? "Escreva para o Codex"
                : chat.isPrivate() ? "Escreva para " + (privateAgent == null ? "este agente" : privateAgent.name)
                : "Escreva uma mensagem. Use @ para chamar um agente");
        input.setWrapText(true);
        input.setMinHeight(38);
        input.setMaxHeight(170);
        input.setTooltip(new Tooltip("Enter para enviar; Shift + Enter para quebrar a linha"));
        input.getStyleClass().add("chat-input");
        input.textProperty().addListener((obs, before, after) -> resizeChatInput(input));
        input.widthProperty().addListener((obs, before, after) -> resizeChatInput(input));
        input.fontProperty().addListener((obs, before, after) -> resizeChatInput(input));
        Platform.runLater(() -> resizeChatInput(input));
        List<Agent> mentionable = chat.isCodex() ? List.of() : chat.isPrivate()
                ? privateAgent == null ? List.of() : List.of(privateAgent)
                : project.agents;
        ChatMentionMenu mentions = new ChatMentionMenu(input, mentionable,
                agent -> selectedAgentId = agent.id,
                getClass().getResource("/app.css").toExternalForm());
        input.textProperty().addListener((o, before, after) -> drafts.put(chatKey, after));
        input.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER && event.isShiftDown()) {
                input.replaceSelection("\n");
                event.consume();
                return;
            }
            if (mentions.handleKey(event)) return;
            if (event.getCode() == KeyCode.ENTER) {
                event.consume();
                sendComposerMessage(project, chat, input);
            }
        });

        String chatTitleText = chat.isPrivate() && privateAgent != null ? "Conversa com " + privateAgent.name : chat.name;
        String subtitle = chat.isCodex() ? "Chat individual com Codex · histórico independente"
                : chat.isPrivate()
                ? privateAgent == null ? "Agente removido do projeto" : "Conversa individual · só você e " + privateAgent.name
                : project.agents.isEmpty() ? "Nenhum agente no projeto"
                : project.agents.stream().limit(3).map(a -> a.name).reduce((a, b) -> a + ", " + b)
                        .orElse("Sem agentes") + " · " + project.agents.size() + " agentes";
        VBox headerTitle = new VBox(2, label(chatTitleText, "chat-title"), label(subtitle, "chat-subtitle"));
        HBox participants = new HBox(-6);
        participants.getStyleClass().add("chat-participants");
        if (privateAgent != null) participants.getChildren().add(smallAvatar(privateAgent, 14));
        for (Agent agent : chat.isPrivate() || chat.isCodex() ? List.<Agent>of() : project.agents.stream().limit(3).toList()) {
            Button person = new Button();
            person.setGraphic(smallAvatar(agent, 14));
            person.getStyleClass().add("participant-button");
            person.setTooltip(new Tooltip("Chamar " + agent.name));
            person.setOnAction(event -> {
                selectedAgentId = agent.id;
                input.insertText(input.getCaretPosition(), "@" + agent.name + " ");
                input.requestFocus();
            });
            participants.getChildren().add(person);
        }
        TextField search = field(searchText, "Buscar na conversa");
        chatSearch = search;
        search.getStyleClass().add("chat-search");
        search.setVisible(searchOpen);
        search.setManaged(searchOpen);
        participants.setVisible(!searchOpen);
        participants.setManaged(!searchOpen);
        search.textProperty().addListener((o, before, after) -> {
            chatHistory.scrollTo(0);
            renderChatSearch(project, chat, messages, after, false, false);
        });
        Button searchButton = new Button();
        searchButton.setGraphic(UiIcons.icon("search", 18));
        searchButton.getStyleClass().add("chat-header-icon");
        searchButton.setTooltip(new Tooltip("Buscar mensagens"));
        searchButton.setOnAction(event -> {
            boolean open = !search.isVisible();
            search.setVisible(open);
            search.setManaged(open);
            participants.setVisible(!open);
            participants.setManaged(!open);
            if (open) search.requestFocus();
            else search.clear();
        });
        Button options = new Button();
        options.setGraphic(UiIcons.icon("ellipsis", 18));
        options.getStyleClass().add("chat-header-icon");
        options.setAccessibleText("Opções da conversa");
        options.setTooltip(new Tooltip("Opções da conversa"));
        ContextMenu optionsMenu = conversationMenu(project, chat);
        options.setContextMenu(optionsMenu);
        options.setOnAction(event -> optionsMenu.show(options, Side.BOTTOM, 0, 0));
        HBox header = row(18, headerTitle, grow(), participants, search, searchButton, options);
        chatSchedules = null;
        if (chat.isCodex()) {
            header.setSpacing(10);
            headerTitle.setMinWidth(0);
            MenuButton model = codexModelMenu(chat);
            model.setMinWidth(112);
            model.visibleProperty().bind(search.visibleProperty().not());
            model.managedProperty().bind(model.visibleProperty());
            header.getChildren().set(header.getChildren().indexOf(participants), model);
        } else {
            Button pendingSchedules = button(chatScheduleTitle(project, chat), "link-button",
                    () -> showScheduledDialog(project, chat, input.getText()));
            chatSchedules = pendingSchedules;
            pendingSchedules.setTooltip(new Tooltip("Ver e cancelar mensagens agendadas"));
            header.getChildren().add(header.getChildren().indexOf(search), pendingSchedules);
        }
        VBox headerBlock = new VBox(6, header, conversationActivity(project, chat, false));
        headerBlock.getStyleClass().add("chat-header");
        center.setTop(headerBlock);

        if (!reuseHistory) {
            ChatHistory history = new ChatHistory(messages);
            observeConversationHistory(chat, history);
            chatTimeline = messages;
            chatHistory = history;
            messages.setAlignment(Pos.BOTTOM_LEFT);
            center.setCenter(history);
        }

        VBox composer = new VBox(7);
        composer.getStyleClass().add("composer-area");
        chatQueueHost = new VBox(7);
        if (!reuseHistory) chatQueueScroll = null;
        composer.getChildren().add(chatQueueHost);
        replaceChatQueue(project, chat);
        ChatMessage replying = replyDrafts.get(chatKey);
        if (replying != null) composer.getChildren().add(replyDraftPreview(project, chat, replying));
        List<ChatAnnotation> notes = annotationDrafts.get(chatKey);
        if (notes != null && !notes.isEmpty())
            composer.getChildren().add(annotationDraftPreview(project, chat, notes));
        Button attach = new Button();
        attach.setGraphic(UiIcons.icon("paperclip", 20));
        attach.getStyleClass().add("chat-attach");
        attach.setTooltip(new Tooltip("Anexar arquivo"));
        attach.setOnAction(event -> attachFiles(project));
        Button send = button("→", "chat-send", () -> sendComposerMessage(project, chat, input));
        Button schedule = button("◷", "chat-attach chat-schedule", () -> showScheduledDialog(project, chat, input.getText()));
        schedule.setTooltip(new Tooltip("Agendar envio desta mensagem"));
        Button microphone = new Button();
        microphone.setGraphic(UiIcons.icon("mic", 20));
        microphone.getStyleClass().add("chat-attach");
        microphone.setTooltip(new Tooltip("Ditar mensagem com o microfone do Windows (Windows + H)"));
        microphone.setOnAction(event -> WindowsVoiceTyping.open(input,
                reason -> alert("Transcrição por voz", reason)));
        HBox composerBar = chat.isCodex() ? row(14, attach, input, microphone, send)
                : row(14, attach, input, schedule, microphone, send);
        composerBar.getStyleClass().add("chat-composer");
        composerBar.setAlignment(Pos.BOTTOM_LEFT);
        composerBar.setMaxWidth(760);
        HBox.setHgrow(input, Priority.ALWAYS);
        StackPane composerPosition = new StackPane(composerBar);
        composer.getChildren().add(composerPosition);
        List<String> files = pendingAttachments.getOrDefault(chatKey, List.of());
        if (!files.isEmpty()) {
            FlowPane previews = new FlowPane(8, 8);
            previews.setMaxWidth(760);
            previews.getStyleClass().add("chat-attachment-list");
            for (String file : files) previews.getChildren().add(attachmentPreview(project, chatKey, file, true));
            composer.getChildren().add(new StackPane(previews));
        }
        center.setBottom(composer);
        if (!chat.isCodex() && !chat.isPrivate() && project.agents.isEmpty()) {
            HBox actions = row(8, button("+ Novo agente", "primary-button", () -> editAgent(null)),
                    button("+ Novo chat Codex", "outline-button", () -> createCodexChat(project)));
            actions.setAlignment(Pos.CENTER);
            composer.getChildren().setAll(chatQueueHost, actions);
        }

        chatInspector = new ScrollPane(buildChatInspector(project, chat));
        chatInspector.setFitToWidth(true);
        chatInspector.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        chatInspector.setPrefWidth(300);
        chatInspector.setMinWidth(300);
        chatInspector.setMaxWidth(300);
        chatInspector.getStyleClass().add("chat-inspector-scroll");
        layout.setRight(chatInspector);
        return layout;
    }

    MenuButton codexModelMenu(ChatThread chat) {
        MenuButton menu = new MenuButton(chatModelLabel(chat));
        menu.getStyleClass().add("chat-model-menu");
        menu.setMinWidth(0);
        menu.setMaxWidth(170);
        menu.accessibleTextProperty().bind(menu.textProperty().map(model -> "Modelo e velocidade do Codex, " + model));
        menu.setTooltip(new Tooltip("Alterar o modelo e a velocidade para as próximas mensagens"));
        menu.setOnShowing(event -> {
            Map<String, Model> catalog = codexService.selectableModels();
            List<String> models = modelChoices(catalog);
            if (!chat.codexModel.isBlank() && !models.contains(chat.codexModel)) models.add(chat.codexModel);
            ToggleGroup choices = new ToggleGroup();
            menu.getItems().setAll(chatSpeedMenu(chat), new SeparatorMenuItem());
            for (String model : models) {
                String id = DEFAULT_CODEX_MODEL.equals(model) ? "" : model;
                String name = id.isEmpty() ? model : modelDisplayName(model, catalog);
                Model entry = catalog.get(model);
                if (entry != null && !entry.listed()) name += " · oculto no CLI";
                RadioMenuItem option = new RadioMenuItem(name);
                option.setToggleGroup(choices);
                option.setSelected(id.equals(chat.codexModel));
                option.setOnAction(action -> setChatModel(chat, menu, id));
                menu.getItems().add(option);
            }
            MenuItem other = new MenuItem("Outro ID...");
            other.setOnAction(action -> {
                String id = promptModelId("Modelo de " + chat.name, chat.codexModel);
                if (id != null) setChatModel(chat, menu, id);
            });
            menu.getItems().addAll(new SeparatorMenuItem(), other);
        });
        return menu;
    }

    private Menu chatSpeedMenu(ChatThread chat) {
        Menu menu = new Menu("Velocidade · " + chat.codexSpeed);
        ToggleGroup choices = new ToggleGroup();
        for (CodexSpeed speed : CodexSpeed.values()) {
            String label = speed == CodexSpeed.FAST ? "Rápida (pode usar mais da cota)" : speed.toString();
            RadioMenuItem option = new RadioMenuItem(label);
            option.setToggleGroup(choices);
            option.setSelected(speed == chat.codexSpeed);
            option.setOnAction(event -> {
                CodexSpeed previous = chat.codexSpeed;
                if (speed == previous) return;
                chat.codexSpeed = speed;
                try {
                    repository.save(data);
                    menu.setText("Velocidade · " + speed);
                } catch (IOException error) {
                    chat.codexSpeed = previous;
                    alert("Velocidade do Codex", "Não foi possível salvar a escolha: " + error.getMessage());
                }
            });
            menu.getItems().add(option);
        }
        return menu;
    }

    String chatModelLabel(ChatThread chat) {
        return chat.codexModel.isBlank() ? DEFAULT_CODEX_MODEL
                : modelDisplayName(chat.codexModel, codexService.selectableModels());
    }

    private void setChatModel(ChatThread chat, MenuButton menu, String id) {
        if (DEFAULT_CODEX_MODEL.equals(id)) id = "";
        String previous = chat.codexModel;
        if (previous.equals(id)) return;
        chat.codexModel = id;
        try {
            repository.save(data);
            menu.setText(chatModelLabel(chat));
        } catch (IOException error) {
            chat.codexModel = previous;
            alert("Modelo do Codex", "Não foi possível salvar a escolha: " + error.getMessage());
        }
    }

    List<String> modelChoices(Map<String, Model> catalog) {
        List<String> models = new ArrayList<>();
        models.add(DEFAULT_CODEX_MODEL);
        if (catalog.isEmpty()) {
            models.addAll(List.of("gpt-6.1-sol", "gpt-6-astra", "gpt-6-sol", "gpt-6-luna",
                    "gpt-5.6-sol", "gpt-5.6-terra", "gpt-5.6-luna"));
        } else {
            models.addAll(catalog.keySet());
        }
        return models;
    }

    String modelDisplayName(String model, Map<String, Model> catalog) {
        Model entry = catalog.get(model);
        if (entry != null) return entry.displayName();
        return switch (model) {
            case DEFAULT_CODEX_MODEL -> "Padrão";
            case "gpt-6.1-sol" -> "GPT-6.1 Sol";
            case "gpt-6-astra" -> "GPT-6 Astra";
            case "gpt-6-sol" -> "GPT-6 Sol";
            case "gpt-6-luna" -> "GPT-6 Luna";
            case "gpt-5.6-sol" -> "GPT-5.6 Sol";
            case "gpt-5.6-terra" -> "GPT-5.6 Terra";
            case "gpt-5.6-luna" -> "GPT-5.6 Luna";
            default -> model;
        };
    }

    String promptModelId(String title, String currentModel) {
        Dialog<ButtonType> prompt = dialog(title);
        TextField id = field(currentModel == null || DEFAULT_CODEX_MODEL.equals(currentModel) ? "" : currentModel,
                "ID do modelo no Codex");
        VBox form = new VBox(10, label("Informe um modelo disponível para sua conta.", "muted"), id);
        form.setPadding(new Insets(8));
        prompt.getDialogPane().setContent(form);
        return prompt.showAndWait().orElse(ButtonType.CANCEL).getButtonData() == ButtonBar.ButtonData.OK_DONE
                && !id.getText().isBlank() ? id.getText().trim() : null;
    }

    private String chatScheduleTitle(Project project, ChatThread chat) {
        return "Agendadas " + project.scheduledMessages.stream().filter(item -> chat.id.equals(item.chatId)).count();
    }

    @Override ContextMenu conversationMenu(Project project, ChatThread chat) {
        ContextMenu menu = new ContextMenu();
        menu.getStyleClass().add("chat-context-menu");
        menu.getItems().addAll(conversationRemovalItems(project, chat, () -> {}));
        return menu;
    }

    List<MenuItem> conversationRemovalItems(Project project, ChatThread chat, Runnable onSuccess) {
        MenuItem clear = new MenuItem("Limpar histórico");
        clear.setOnAction(event -> {
            if (removeConversation(project, chat, false)) onSuccess.run();
        });
        MenuItem delete = new MenuItem("Excluir conversa");
        delete.setOnAction(event -> {
            if (removeConversation(project, chat, true)) onSuccess.run();
        });
        return List.of(clear, delete);
    }

    private boolean removeConversation(Project project, ChatThread chat, boolean delete) {
        String action = delete ? "Excluir conversa" : "Limpar histórico";
        if (!canRemoveConversation(project, chat)) return false;
        String details = "Serão apagados o histórico, o rascunho, as tarefas e aprovações desta conversa. "
                + "Mensagens na fila ou agendadas serão canceladas.";
        if (!delete) details += " A próxima mensagem iniciará uma nova sessão.";
        Dialog<ButtonType> prompt = dialog(action);
        ButtonType accept = new ButtonType(action, ButtonBar.ButtonData.OK_DONE);
        prompt.getDialogPane().getButtonTypes().setAll(ButtonType.CANCEL, accept);
        Button confirm = (Button) prompt.getDialogPane().lookupButton(accept);
        confirm.getStyleClass().add("danger-button");
        confirm.setDefaultButton(false);
        Label description = label(details, "muted");
        description.setWrapText(true);
        prompt.getDialogPane().setContent(new VBox(8, label("“" + chat.name + "”", "section-title"), description));
        if (prompt.showAndWait().orElse(ButtonType.CANCEL) != accept) return false;
        if (!canRemoveConversation(project, chat)) return false;

        String key = project.id + ":" + chat.id;
        try {
            ChatRemovalService.remove(repository, data, project, chat, delete,
                    pendingAttachments.getOrDefault(key, List.of()),
                    path -> pendingAttachments.entrySet().stream()
                            .anyMatch(draft -> !key.equals(draft.getKey()) && draft.getValue().contains(path)));
        } catch (IOException | RuntimeException error) {
            alert(action, "Não foi possível salvar a alteração: " + error.getMessage());
            return false;
        }
        drafts.remove(key);
        replyDrafts.remove(key);
        quoteDrafts.remove(key);
        annotationDrafts.remove(key);
        pendingAttachments.remove(key);
        refreshConversationActivity();
        if ("chat".equals(screen)) show("chat");
        else refreshChatNavigation(project);
        return true;
    }

    private boolean canRemoveConversation(Project project, ChatThread chat) {
        if (!data.projects.contains(project) || project.chat(chat.id) != chat) return false;
        if (!ChatRemovalService.inUse(project, chat, taskRuns::containsKey)) return true;
        alert("Conversa em uso", "Interrompa ou aguarde a tarefa em andamento antes de limpar ou excluir esta conversa.");
        return false;
    }

    private void replaceChatQueue(Project project, ChatThread chat) {
        double scrollPosition = chatQueueScroll == null ? 0 : chatQueueScroll.getVvalue();
        chatQueueScroll = null;
        List<Node> panels = new ArrayList<>();
        List<Task> queued = QueuedMessages.forChat(project, chat);
        if (data.codexQueueQuota.blocked() && queued.stream().anyMatch(task -> "Na fila".equals(task.status)))
            panels.add(new StackPane(quotaNotice()));
        if (!queued.isEmpty()) {
            VBox queuePanel = new VBox(6);
            queuePanel.getStyleClass().add("chat-queue");
            queuePanel.setMaxWidth(760);
            queuePanel.getChildren().add(label("FILA DA CONVERSA · " + queued.size(), "eyebrow"));
            VBox queueRows = new VBox(4);
            for (int position = 0; position < queued.size(); position++) {
                Task task = queued.get(position);
                Agent owner = project.agent(task.agentId);
                ChatMessage userMessage = QueuedMessages.userMessage(project, task);
                Label preview = label(shorten(userMessage == null ? task.title
                        : copyableMessageText(userMessage), 90), "chat-queue-text");
                String recipient = ChatThread.CODEX_ID.equals(task.agentId) ? "Codex"
                        : owner == null ? "Agente removido" : owner.name;
                Label detail = label(recipient
                        + (task.resumeAfterQuota ? " · Retoma primeiro" : "")
                        + ("Pausada".equals(task.status) ? " · Pausada" : ""), "tiny-muted");
                VBox content = new VBox(2, preview, detail);
                content.setMinWidth(0);
                HBox.setHgrow(content, Priority.ALWAYS);
                Button up = button("↑", "chat-queue-action", () -> moveQueuedMessage(project, task, "up"));
                up.setTooltip(new Tooltip("Subir na fila desta conversa"));
                Button down = button("↓", "chat-queue-action", () -> moveQueuedMessage(project, task, "down"));
                down.setTooltip(new Tooltip("Descer na fila desta conversa"));
                up.setDisable(task.resumeAfterQuota || queued.subList(0, position).stream()
                        .noneMatch(item -> !item.resumeAfterQuota && QueuedMessages.sameQueue(task, item)));
                down.setDisable(task.resumeAfterQuota || queued.subList(position + 1, queued.size()).stream()
                        .noneMatch(item -> !item.resumeAfterQuota && QueuedMessages.sameQueue(task, item)));
                HBox line = row(5, content, up, down);
                if (task.resumeAfterQuota) {
                    line.getChildren().add(button("Cancelar retomada", "chat-queue-action", () -> {
                        if (confirm("Cancelar retomada", "Cancelar a retomada automática desta tarefa?"))
                            deleteQueuedMessage(project, task);
                    }));
                } else if (userMessage != null) {
                    Button edit = button("Editar", "chat-queue-action", () -> editQueuedDialog(project, task));
                    Button remove = button("Apagar", "chat-queue-action", () -> {
                        if (confirm("Apagar mensagem", "Remover esta mensagem da fila antes de executar?"))
                            deleteQueuedMessage(project, task);
                    });
                    line.getChildren().addAll(edit, remove);
                }
                line.getStyleClass().add("chat-queue-row");
                queueRows.getChildren().add(line);
            }
            chatQueueScroll = scroll(queueRows);
            chatQueueScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
            chatQueueScroll.setPrefHeight(Math.min(156, queued.size() * 51 + 8));
            chatQueueScroll.setVvalue(scrollPosition);
            queuePanel.getChildren().add(chatQueueScroll);
            panels.add(new StackPane(queuePanel));
        }
        chatQueueHost.getChildren().setAll(panels);
        chatQueueHost.setManaged(!panels.isEmpty());
        chatQueueHost.setVisible(!panels.isEmpty());
    }

    private VBox buildChatInspector(Project project, ChatThread chat) {
        VBox inspector = new VBox(9);
        inspector.getStyleClass().add("chat-inspector");
        inspector.setPrefWidth(300);
        inspector.setMinWidth(0);
        inspector.getChildren().add(label(chat.isCodex() ? "CODEX" : chat.isPrivate() ? "AGENTE" : "AGENTES", "eyebrow"));
        List<Agent> visibleAgents = chat.isPrivate()
                ? project.agents.stream().filter(agent -> agent.id.equals(chat.privateAgentId)).toList()
                : chat.isCodex() ? List.of() : project.agents;
        if (chat.isCodex()) {
            inspector.getChildren().add(label("Conversa direta com o Codex, sem participação dos agentes.", "tiny-muted"));
            javafx.scene.control.CheckBox otherChats = new javafx.scene.control.CheckBox("Consultar outros chats do projeto");
            otherChats.setSelected(chat.codexMayReadOtherChats);
            otherChats.setOnAction(event -> {
                chat.codexMayReadOtherChats = otherChats.isSelected();
                save();
            });
            inspector.getChildren().add(otherChats);
            inspector.getChildren().add(label("O Codex recebe um índice dos chats e trechos recentes. Ao citar o nome de um chat no pedido, recebe mais histórico dele.", "tiny-muted"));
            javafx.scene.control.CheckBox write = new javafx.scene.control.CheckBox("Permitir editar arquivos neste chat");
            write.setSelected(chat.codexCanEditFiles);
            write.setDisable("bloquear".equals(project.writePolicy));
            write.setOnAction(event -> {
                if (write.isSelected() && !confirm("Permitir edição",
                        "Permitir que o Codex altere arquivos na pasta deste projeto neste chat?")) {
                    write.setSelected(false);
                    return;
                }
                chat.codexCanEditFiles = write.isSelected();
                save();
            });
            inspector.getChildren().add(write);
        }
        for (Agent agent : visibleAgents) {
            boolean workingHere = project.tasks.stream().anyMatch(task -> chat.id.equals(task.chatId)
                    && agent.id.equals(task.agentId) && "Em andamento".equals(task.status));
            String statusText = !agent.status.equals("disponível") && !workingHere
                    ? "em outra conversa" : agent.status;
            Label status = label(statusText, agent.status.equals("disponível") ? "chat-agent-idle" : "chat-agent-busy");
            if (!agent.status.equals("disponível") && agent.color != null)
                status.setStyle("-fx-text-fill: " + agent.color + ";");
            HBox line = row(9, smallAvatar(agent, 12),
                    label(agent.name, "chat-agent-name"), grow(), status);
            line.getStyleClass().add("chat-agent-row");
            inspector.getChildren().add(line);
        }
        inspector.getChildren().add(spacer(3));
        inspector.getChildren().add(label("TAREFAS EM ANDAMENTO", "eyebrow"));
        List<Task> running = project.tasks.stream().filter(t -> chat.id.equals(t.chatId)
                && t.status.equals("Em andamento")).toList();
        if (running.isEmpty()) inspector.getChildren().add(label("Nenhuma tarefa ativa", "tiny-muted"));
        running.stream().limit(4).forEach(task -> {
            Agent owner = project.agent(task.agentId);
            Button stop = button("Parar", "chat-task-stop", () -> showTaskDetails(project, task));
            stop.setTooltip(new Tooltip("Parar esta tarefa ou passar para a próxima da fila"));
            HBox title = row(5, label(shorten(task.title, 27), "chat-task-name"), grow(), stop);
            Node progress = activityBar(task, owner == null || owner.color == null ? "#78b98e" : owner.color);
            VBox item = new VBox(6, title, progress);
            item.getStyleClass().add("chat-task-row");
            inspector.getChildren().add(item);
        });
        inspector.getChildren().add(spacer(3));
        inspector.getChildren().add(label("CONHECIMENTO", "eyebrow"));
        VBox knowledgeBox = card();
        long indexed = project.knowledge.stream().filter(file -> file.status.equals("Indexado")).count();
        knowledgeBox.getChildren().add(label(indexed + (indexed == 1 ? " arquivo indexado" : " arquivos indexados") + " na base do projeto. "
                + "Os agentes consultam esse material ao responder.", "chat-knowledge-text"));
        inspector.getChildren().add(knowledgeBox);
        inspector.getChildren().add(spacer(8));
        VBox miniPlayerBox = card();
        miniPlayerBox.getChildren().add(miniPlayerSetting());
        inspector.getChildren().add(miniPlayerBox);
        inspector.getChildren().add(spacer(8));
        String executable = codexService.executable();
        chatUsageHost = new VBox(planUsageCard(executable));
        inspector.getChildren().add(chatUsageHost);
        refreshUsage(executable, false);
        return inspector;
    }

    private VBox quotaNotice() {
        String title = "Limite de uso do Codex atingido";
        long resetsAt = data.codexQueueQuota.resetsAt();
        if (resetsAt > 0) title += " · Renovação prevista em " + Instant.ofEpochMilli(resetsAt)
                .atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd/MM 'às' HH:mm"));
        String detail = "Os itens da fila serão enviados automaticamente quando o limite renovar.";
        VBox notice = new VBox(4, label(title, "chat-quota-title"), label(detail, "muted"));
        notice.getStyleClass().add("chat-quota-notice");
        notice.setMaxWidth(760);
        return notice;
    }

    private void resizeChatInput(TextArea input) {
        Text measure = new Text(input.getText().isEmpty() ? " " : input.getText() + " ");
        measure.setFont(input.getFont());
        measure.setWrappingWidth(Math.max(220, input.getWidth() - 20));
        input.setPrefHeight(Math.max(38, Math.min(170, Math.ceil(measure.getLayoutBounds().getHeight()) + 20)));
    }

    Node collapsibleMessageBody(Project project, ChatThread chat, ChatMessage message) {
        SelectableMessageText body = messageBody(project, chat, message);
        if (message.text == null || message.text.length() < 360 && message.text.lines().count() < 9)
            return body;

        StackPane viewport = new StackPane(body);
        viewport.setAlignment(Pos.TOP_LEFT);
        viewport.setMinWidth(0);
        viewport.setMinHeight(0);
        viewport.setMaxWidth(530);
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(viewport.widthProperty());
        clip.heightProperty().bind(viewport.heightProperty());
        viewport.setClip(clip);

        String key = project.id + ":" + chat.id + ":" + message.id;
        Button toggle = new Button();
        toggle.getStyleClass().add("chat-message-toggle");
        toggle.setVisible(false);
        toggle.setManaged(false);
        Node toggleArrow = UiIcons.icon("chevron-down", 14);
        toggle.setGraphic(toggleArrow);
        Button collapseAtTop = new Button("Recolher");
        collapseAtTop.getStyleClass().add("chat-message-toggle");
        collapseAtTop.setVisible(false);
        collapseAtTop.setManaged(false);
        Node topArrow = UiIcons.icon("chevron-down", 14);
        topArrow.setRotate(180);
        collapseAtTop.setGraphic(topArrow);
        VBox content = new VBox(4, collapseAtTop, viewport, toggle);
        content.setMinWidth(0);
        content.setMaxWidth(530);

        Runnable update = () -> {
            double width = viewport.getWidth() > 0 ? viewport.getWidth() : 530;
            double fullHeight = Math.ceil(body.prefHeight(width)) + 4;
            boolean longMessage = fullHeight > COLLAPSED_MESSAGE_HEIGHT;
            toggle.setVisible(longMessage);
            toggle.setManaged(longMessage);
            boolean expanded = longMessage && expandedMessages.contains(key);
            viewport.setPrefHeight(expanded || !longMessage ? fullHeight : COLLAPSED_MESSAGE_HEIGHT);
            viewport.setMaxHeight(expanded || !longMessage ? Double.MAX_VALUE : COLLAPSED_MESSAGE_HEIGHT);
            collapseAtTop.setVisible(expanded);
            collapseAtTop.setManaged(expanded);
            toggle.setText(expanded ? "Recolher" : "Expandir mensagem");
            toggleArrow.setRotate(expanded ? 180 : 0);
        };
        Runnable switchState = () -> {
            if (!expandedMessages.add(key)) expandedMessages.remove(key);
            update.run();
        };
        toggle.setOnAction(event -> switchState.run());
        collapseAtTop.setOnAction(event -> switchState.run());
        viewport.widthProperty().addListener((observable, before, after) -> update.run());
        update.run();
        return content;
    }

    private void sendComposerMessage(Project project, ChatThread chat, TextArea input) {
        sendComposerMessage(project, chat, input, chatHistory, false);
    }

    boolean sendComposerMessage(Project project, ChatThread chat, TextArea input, ChatHistory history, boolean docked) {
        String chatKey = project.id + ":" + chat.id;
        List<ChatAnnotation> notes = annotationDrafts.getOrDefault(chatKey, List.of());
        if (notes.stream().anyMatch(note -> note.comment == null || note.comment.isBlank())) {
            alert("Anotações", "Escreva um comentário em cada trecho ou remova a anotação vazia.");
            return false;
        }
        String text = input.getText();
        boolean converted = LongTextAttachment.shouldAttach(text);
        if (converted) {
            if (!attachLongText(project, chat, text, false)) return false;
            drafts.put(chatKey, "");
            text = "";
        }
        boolean followOwnMessage = history != null && history.isAtEnd();
        boolean sent = sendChat(project, chat, selectedChatAgent(project, chat), text,
                replyDrafts.get(chatKey), false, List.of(), false, null, false,
                notes, docked);
        if (sent && followOwnMessage) {
            if (docked) Platform.runLater(history::goToEnd);
            else chatHistory.goToEnd();
        }
        if (converted && !sent) {
            if (docked) input.clear();
            refreshConversationComposer(project, chat);
        }
        return sent;
    }

    boolean attachLongText(Project project, ChatThread chat, String text, boolean refresh) {
        if (text.length() > LongTextAttachment.MAX_CHARACTERS) {
            alert("Texto longo", "O texto ultrapassa " + LongTextAttachment.MAX_CHARACTERS
                    + " caracteres. Divida-o em partes menores antes de enviar.");
            return false;
        }
        try {
            Path stored = repository.storeAttachment(project.id, LongTextAttachment.filename(),
                    text.getBytes(StandardCharsets.UTF_8));
            String chatKey = project.id + ":" + chat.id;
            pendingAttachments.computeIfAbsent(chatKey, ignored -> new ArrayList<>()).add(stored.toString());
            if (refresh) refreshConversationComposer(project, chat);
            return true;
        } catch (IOException error) {
            alert("Texto longo", "Não foi possível criar o anexo de texto: " + error.getMessage());
            return false;
        }
    }

    Node replyDraftPreview(Project project, ChatThread chat, ChatMessage original) {
        QuoteSelection selected = quoteDrafts.get(project.id + ":" + chat.id);
        boolean quote = selected != null && original.id.equals(selected.messageId());
        Label excerpt = label(shorten(quote ? selected.text() : replyExcerpt(original), 360), "chat-reply-excerpt");
        excerpt.setWrapText(true);
        VBox summary = new VBox(2,
                label((quote ? "Comentando trecho de " : "Respondendo a ") + replySender(original), "chat-reply-sender"),
                excerpt);
        HBox.setHgrow(summary, Priority.ALWAYS);
        Button cancel = button("✕", "chat-reply-cancel", () -> cancelReply(project, chat));
        cancel.setTooltip(new Tooltip("Cancelar resposta"));
        HBox preview = row(10, summary, grow(), cancel);
        preview.getStyleClass().add("chat-reply-draft");
        preview.setMaxWidth(760);
        return new StackPane(preview);
    }

    Node annotationDraftPreview(Project project, ChatThread chat, List<ChatAnnotation> notes) {
        String key = project.id + ":" + chat.id;
        VBox panel = new VBox(7, label("ANOTAÇÕES · " + notes.size(), "chat-reply-sender"));
        panel.getStyleClass().add("chat-annotation-drafts");
        panel.setMaxWidth(760);
        for (ChatAnnotation note : List.copyOf(notes)) {
            Label excerpt = label("Trecho de " + note.sender + ": “" + shorten(note.quote, 220) + "”",
                    "chat-annotation-quote");
            excerpt.setWrapText(true);
            TextField comment = field(note.comment, "Seu comentário");
            comment.textProperty().addListener((observable, before, after) -> note.comment = after);
            HBox.setHgrow(comment, Priority.ALWAYS);
            Button remove = button("✕", "chat-reply-cancel", () -> {
                notes.remove(note);
                if (notes.isEmpty()) annotationDrafts.remove(key);
                refreshConversationComposer(project, chat);
            });
            remove.setTooltip(new Tooltip("Remover esta anotação"));
            VBox row = new VBox(4, excerpt, row(7, comment, remove));
            row.getStyleClass().add("chat-annotation-draft-item");
            panel.getChildren().add(row);
        }
        ScrollPane preview = scroll(panel);
        preview.setFitToWidth(true);
        preview.setMaxWidth(760);
        preview.setPrefHeight(Math.min(180, 40 + notes.size() * 79));
        preview.getStyleClass().add("chat-annotation-drafts-scroll");
        return new StackPane(preview);
    }

    void beginReply(Project project, ChatThread chat, ChatMessage original) {
        String key = project.id + ":" + chat.id;
        replyDrafts.put(key, original);
        quoteDrafts.remove(key);
        Agent owner = messageOwner(project, original);
        if (!chat.isPrivate() && owner != null) selectedAgentId = owner.id;
        refreshConversationComposer(project, chat);
    }

    void beginQuoteReply(Project project, ChatThread chat, ChatMessage original,
                                 SelectableMessageText selected) {
        if (selected == null || selected.selectedText().isBlank()) return;
        String key = project.id + ":" + chat.id;
        replyDrafts.put(key, original);
        quoteDrafts.put(key, new QuoteSelection(original.id, selected.selectionStart(),
                selected.selectionEnd(), selected.selectedText()));
        Agent owner = messageOwner(project, original);
        if (!chat.isPrivate() && owner != null) selectedAgentId = owner.id;
        refreshConversationComposer(project, chat);
    }

    void showInlineQuoteEditor(Project project, ChatThread chat, ChatMessage original,
                                       SelectableMessageText selected, double screenX, double screenY) {
        if (selected == null || selected.selectedText().isBlank()) return;
        QuoteSelection quote = new QuoteSelection(original.id, selected.selectionStart(),
                selected.selectionEnd(), selected.selectedText());
        Agent owner = messageOwner(project, original);
        Label title = label("Comentar trecho de " + replySender(original), "chat-reply-sender");
        Label excerpt = label("“" + shorten(quote.text(), 220) + "”", "chat-annotation-quote");
        excerpt.setWrapText(true);
        TextField comment = field("", "Escreva seu comentário...");
        comment.setMinWidth(310);
        Popup popup = new Popup();
        popup.setAutoFix(true);
        popup.setAutoHide(true);
        Button cancel = button("Cancelar", "outline-button", popup::hide);
        Button add = button("Adicionar anotação", "primary-button", () -> {
            if (comment.getText().isBlank()) {
                comment.requestFocus();
                return;
            }
            ChatAnnotation note = new ChatAnnotation();
            note.messageId = original.id;
            note.sender = replySender(original);
            note.quote = quote.text();
            note.start = quote.start();
            note.end = quote.end();
            note.comment = comment.getText().trim();
            String key = project.id + ":" + chat.id;
            annotationDrafts.computeIfAbsent(key, ignored -> new ArrayList<>()).add(note);
            if (!chat.isPrivate() && owner != null) selectedAgentId = owner.id;
            popup.hide();
            refreshConversationComposer(project, chat);
        });
        comment.setOnAction(event -> add.fire());
        VBox panel = new VBox(10, title, excerpt, comment, row(7, cancel, grow(), add));
        panel.getStyleClass().add("chat-inline-annotation");
        panel.setMaxWidth(400);
        excerpt.setMaxWidth(380);
        popup.getContent().add(panel);
        popup.getScene().getStylesheets().add(getClass().getResource("/app.css").toExternalForm());
        Platform.runLater(() -> {
            popup.show(stage, screenX, screenY);
            comment.requestFocus();
        });
    }

    void cancelReply(Project project, ChatThread chat) {
        String key = project.id + ":" + chat.id;
        replyDrafts.remove(key);
        quoteDrafts.remove(key);
        refreshConversationComposer(project, chat);
    }

    String replySender(ChatMessage message) {
        return "user".equals(message.kind) ? "Você"
                : message.sender == null || message.sender.isBlank() ? "Mensagem" : message.sender;
    }

    Agent messageOwner(Project project, ChatMessage message) {
        Agent direct = project.agent(message.agentId);
        if (direct != null) return direct;
        if ("approval".equals(message.kind)) {
            Approval approval = project.approvals.stream()
                    .filter(item -> item.id.equals(message.agentId)).findFirst().orElse(null);
            if (approval != null) return project.agent(approval.agentId);
        }
        return null;
    }

    String replyExcerpt(ChatMessage message) {
        if (message.text != null && !message.text.isBlank()) return message.text;
        if (message.attachments != null && !message.attachments.isEmpty())
            return attachmentName(message.attachments.getFirst());
        return "Mensagem sem texto";
    }

    Node replyQuote(ChatMessage message) {
        boolean selected = message.replySelectionStart >= 0;
        Label excerpt = label(shorten(message.replyText, selected ? 520 : 150), "chat-reply-excerpt");
        excerpt.setWrapText(true);
        VBox quote = new VBox(2,
                label((selected ? "Trecho de " : "Resposta a ")
                        + (message.replySender == null ? "Mensagem" : message.replySender), "chat-reply-sender"),
                excerpt);
        quote.getStyleClass().add("chat-reply-quote");
        if (message.replyToMessageId != null && !message.replyToMessageId.isBlank()) {
            quote.setOnMouseClicked(event -> jumpToMessage(message.replyToMessageId));
            quote.setCursor(javafx.scene.Cursor.HAND);
        }
        return quote;
    }

    Node sentAnnotations(ChatMessage message) {
        VBox list = new VBox(6);
        list.getStyleClass().add("chat-sent-annotations");
        for (ChatAnnotation note : message.annotations) {
            Label excerpt = label("Trecho de " + note.sender + ": “" + shorten(note.quote, 240) + "”",
                    "chat-annotation-quote");
            excerpt.setWrapText(true);
            Label comment = label(note.comment, "chat-annotation-comment");
            comment.setWrapText(true);
            VBox item = new VBox(3, excerpt, comment);
            item.getStyleClass().add("chat-annotation-card");
            if (note.messageId != null && !note.messageId.isBlank()) {
                item.setOnMouseClicked(event -> jumpToMessage(note.messageId));
                item.setCursor(javafx.scene.Cursor.HAND);
            }
            list.getChildren().add(item);
        }
        return list;
    }

    HBox messageFooter(Project project, ChatThread chat, ChatMessage message, String time) {
        Button reply = button("↩", "chat-reply-action", () -> beginReply(project, chat, message));
        reply.setTooltip(new Tooltip("Responder a esta mensagem"));
        reply.setFocusTraversable(false);
        HBox footer = row(0, reply);
        List<AnnotationEntry> annotations = annotationsFor(chat, message.id);
        if (!annotations.isEmpty()) {
            Button count = button(annotations.size() + (annotations.size() == 1 ? " anotação" : " anotações"),
                    "chat-annotation-count", () -> showAnnotations(annotations));
            count.setTooltip(new Tooltip("Ver comentários sobre trechos desta mensagem"));
            footer.getChildren().add(count);
        }
        footer.getChildren().addAll(grow(), label(time, "message-time"));
        return footer;
    }

    List<AnnotationEntry> annotationsFor(ChatThread chat, String messageId) {
        List<AnnotationEntry> result = new ArrayList<>();
        for (ChatMessage item : chat.messages) {
            if (!"user".equals(item.kind)) continue;
            if (item.annotations != null) for (ChatAnnotation note : item.annotations) {
                if (messageId.equals(note.messageId)) result.add(new AnnotationEntry(item, note));
            }
            if (messageId.equals(item.replyToMessageId) && item.replySelectionStart >= 0) {
                ChatAnnotation legacy = new ChatAnnotation();
                legacy.messageId = messageId;
                legacy.sender = item.replySender;
                legacy.quote = item.replyText;
                legacy.comment = item.text;
                legacy.start = item.replySelectionStart;
                legacy.end = item.replySelectionEnd;
                result.add(new AnnotationEntry(item, legacy));
            }
        }
        return result;
    }

    void showAnnotations(List<AnnotationEntry> annotations) {
        Dialog<ButtonType> dialog = new Dialog<>();
        VBox list = new VBox(12);
        for (AnnotationEntry entry : annotations) {
            ChatAnnotation note = entry.annotation();
            Label excerpt = label("“" + shorten(note.quote, 320) + "”", "chat-annotation-quote");
            excerpt.setWrapText(true);
            Label comment = label(note.comment, "chat-annotation-comment");
            comment.setWrapText(true);
            Button locate = button("Ir ao comentário", "link-button", () -> {
                dialog.close();
                Platform.runLater(() -> jumpToMessage(entry.response().id));
            });
            VBox card = new VBox(5, excerpt, comment, locate);
            card.getStyleClass().add("chat-annotation-card");
            list.getChildren().add(card);
        }
        dialog.setTitle("Anotações da mensagem");
        dialog.initOwner(stage);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        ScrollPane content = scroll(list);
        content.setPrefSize(440, Math.min(420, annotations.size() * 130));
        dialog.getDialogPane().setContent(content);
        ModalStyle.apply(dialog);
        dialog.showAndWait();
    }

    void jumpToMessage(String messageId) {
        jumpToMessage(chatHistory, chatTimeline, messageId);
    }

    void jumpToMessage(ChatHistory history, VBox timeline, String messageId) {
        if (timeline == null || history == null) return;
        Node target = timeline.getChildren().stream().filter(node -> {
            if (!(node.getUserData() instanceof String key)) return false;
            return key.equals(messageId) || key.startsWith(messageId + ":");
        }).findFirst().orElse(null);
        if (target == null) return;
        history.reveal(target);
        target.getStyleClass().add("chat-jump-highlight");
        Timeline clear = new Timeline(new KeyFrame(Duration.seconds(1.3),
                event -> target.getStyleClass().remove("chat-jump-highlight")));
        clear.play();
    }

    void decorateChatEntry(Node entry, Project project, ChatThread chat, ChatMessage message) {
        MenuItem copy = new MenuItem("Copiar mensagem");
        copy.setOnAction(event -> {
            String selected = selectedMessageText(entry);
            SelectableMessageText.copy(selected.isEmpty() ? copyableMessageText(message) : selected);
        });
        MenuItem reply = new MenuItem("Responder");
        reply.setOnAction(event -> beginReply(project, chat, message));
        MenuItem annotate = new MenuItem("Comentar trecho selecionado");
        double[] click = new double[2];
        annotate.setOnAction(event -> showInlineQuoteEditor(project, chat, message,
                selectedMessageFlow(entry), click[0], click[1]));
        ContextMenu menu = new ContextMenu(copy, reply, annotate);
        menu.setOnShowing(event -> annotate.setDisable(selectedMessageFlow(entry) == null));
        if (message.attachments != null) message.attachments.stream()
                .filter(path -> isImageAttachment(path) && Files.isRegularFile(Path.of(path)))
                .findFirst().ifPresent(path -> {
                    MenuItem copyImage = new MenuItem("Copiar imagem");
                    copyImage.setOnAction(event -> {
                        Image image = new Image(Path.of(path).toUri().toString());
                        if (image.isError()) {
                            alert("Copiar imagem", "Não foi possível abrir esta imagem.");
                            return;
                        }
                        ClipboardContent content = new ClipboardContent();
                        content.putImage(image);
                        Clipboard.getSystemClipboard().setContent(content);
                    });
                    menu.getItems().add(1, copyImage);
                });
        menu.getStyleClass().add("chat-context-menu");
        entry.setOnContextMenuRequested(event -> {
            click[0] = event.getScreenX();
            click[1] = event.getScreenY();
            menu.show(entry, event.getScreenX(), event.getScreenY());
            event.consume();
        });
    }

    String selectedMessageText(Node node) {
        if (node instanceof SelectableMessageText text && !text.selectedText().isEmpty())
            return text.selectedText();
        if (node instanceof javafx.scene.Parent parent)
            for (Node child : parent.getChildrenUnmodifiable()) {
                String selected = selectedMessageText(child);
                if (!selected.isEmpty()) return selected;
            }
        return "";
    }

    SelectableMessageText selectedMessageFlow(Node node) {
        if (node instanceof SelectableMessageText text && !text.selectedText().isBlank()) return text;
        if (node instanceof javafx.scene.Parent parent)
            for (Node child : parent.getChildrenUnmodifiable()) {
                SelectableMessageText selected = selectedMessageFlow(child);
                if (selected != null) return selected;
            }
        return null;
    }

    String copyableMessageText(ChatMessage message) {
        if (message.text != null && !message.text.isBlank()) return message.text;
        if (message.attachments != null && !message.attachments.isEmpty())
            return message.attachments.stream().map(this::attachmentName)
                    .reduce((first, next) -> first + "\n" + next).orElse("");
        return message.sender == null ? "" : message.sender;
    }

    Agent selectedChatAgent(Project project) {
        return selectedChatAgent(project, project.activeChat());
    }

    private Agent selectedChatAgent(Project project, ChatThread chat) {
        if (chat.isPrivate()) return project.agent(chat.privateAgentId);
        return project.defaultAgent();
    }

    StackPane smallAvatar(Agent agent, double radius) {
        boolean working = agentWorking(agent);
        StackPane avatar = new AgentCharacterView(agent.visualId, radius * 2, !data.reduceAnimations, false,
                agent.color, agent.eyeColor, working, agent.animations);
        avatar.getProperties().put(AVATAR_WORKING, working);
        return avatar;
    }

    private void refreshMessageAvatar(Node entry, Agent agent) {
        if (agent == null || !(entry instanceof HBox line) || line.getChildren().isEmpty()) return;
        Node avatar = line.getChildren().getFirst();
        if (avatar instanceof AgentCharacterView
                && !Boolean.valueOf(agentWorking(agent)).equals(avatar.getProperties().get(AVATAR_WORKING))) {
            line.getChildren().set(0, smallAvatar(agent, 16));
        }
    }

    private void renderChatSearch(Project project, ChatThread chat, VBox messages, String text,
                                  boolean animateNew, boolean activityOnly) {
        String query = text.trim().toLowerCase(Locale.ROOT);
        if (query.isBlank()) {
            renderChatTimeline(project, chat, messages, chat.messages, animateNew, true, activityOnly);
            return;
        }
        List<ChatMessage> results = chat.messages.stream().filter(message ->
                message.text.toLowerCase(Locale.ROOT).contains(query)
                        || message.sender.toLowerCase(Locale.ROOT).contains(query)).toList();
        renderChatTimeline(project, chat, messages, results, false, false, activityOnly);
        if (messages.getChildren().isEmpty()) messages.getChildren().add(label("Nenhuma mensagem encontrada.", "muted"));
    }

    private void renderChatTimeline(Project project, ChatThread chat, VBox container, List<ChatMessage> entries,
                                    boolean animateNew, boolean showTyping, boolean activityOnly) {
        stopChatAnimations();
        List<Node> rows = new ArrayList<>();
        Map<String, Node> existing = new HashMap<>();
        if (activityOnly) for (Node row : container.getChildren()) {
            if (row.getUserData() instanceof String id) existing.put(id, row);
        }
        for (int index = 0; index < entries.size();) {
            ChatMessage message = entries.get(index);
            if ("progress".equals(message.kind)) {
                List<ChatMessage> group = new ArrayList<>();
                boolean hasNote = false;
                String taskId = message.taskId;
                String agentId = message.agentId;
                while (index < entries.size()) {
                    ChatMessage next = entries.get(index);
                    if (!"progress".equals(next.kind) || !java.util.Objects.equals(taskId, next.taskId)
                            || !java.util.Objects.equals(agentId, next.agentId)) break;
                    if (hasNote && isProgressNote(next)) break;
                    group.add(next);
                    hasNote |= isProgressNote(next);
                    index++;
                }
                ChatMessage note = group.stream().filter(this::isProgressNote).findFirst().orElse(null);
                if (note != null) {
                    String revision = group.getLast().id;
                    Node entry = existing.get(note.id);
                    if (entry != null && revision.equals(entry.getProperties().get(ROW_REVISION))) {
                        refreshMessageAvatar(entry, project.agent(note.agentId));
                        rows.add(entry);
                    } else {
                        entry = progressBubble(project, chat, group, note);
                        entry.getProperties().put(ROW_REVISION, revision);
                        decorateChatEntry(entry, project, chat, note);
                        addChatEntry(rows, entry, note.id, note.id, animateNew);
                    }
                }
            } else {
                String visualKey = message.id;
                String revision = "";
                boolean liveApproval = false;
                String avatarAgentId = message.agentId;
                if ("approval".equals(message.kind)) {
                    Approval approval = project.approvals.stream().filter(a -> a.id.equals(message.agentId))
                            .findFirst().orElse(null);
                    if (approval != null) {
                        avatarAgentId = approval.agentId;
                        visualKey += ":" + approval.status;
                        Task task = project.task(approval.taskId);
                        liveApproval = task != null && "Em andamento".equals(task.status);
                        revision = approval.status + ":" + (task == null ? "" : task.status);
                    }
                }
                Node entry = existing.get(message.id);
                if (!liveApproval && entry != null && revision.equals(entry.getProperties().get(ROW_REVISION))) {
                    refreshMessageAvatar(entry, project.agent(avatarAgentId));
                    rows.add(entry);
                } else {
                    entry = chatMessage(project, chat, message);
                    entry.getProperties().put(ROW_REVISION, revision);
                    decorateChatEntry(entry, project, chat, message);
                    addChatEntry(rows, entry, message.id, visualKey, animateNew);
                }
                index++;
            }
        }
        if (showTyping) {
            int visible = 0;
            for (int index = project.tasks.size() - 1; index >= 0 && visible < 1; index--) {
                Task task = project.tasks.get(index);
                if (!chat.id.equals(task.chatId) || !"Em andamento".equals(task.status)) continue;
                if (chat.isCodex()) {
                    String typingId = "typing:" + task.id;
                    addChatEntry(rows, row(9, UiIcons.icon("terminal", 18),
                            label("Codex trabalhando...", "muted")), typingId, typingId, animateNew);
                    visible++;
                    continue;
                }
                Agent agent = project.agent(task.agentId);
                if (agent == null) continue;
                boolean hasNote = chat.messages.stream().anyMatch(message -> task.id.equals(message.taskId)
                        && "progress".equals(message.kind) && isProgressNote(message));
                boolean awaiting = project.approvals.stream().anyMatch(approval -> task.id.equals(approval.taskId)
                        && "Pendente".equals(approval.status));
                if (!hasNote && !awaiting) {
                    String typingId = "typing:" + task.id;
                    addChatEntry(rows, typingIndicator(agent), typingId, typingId, animateNew);
                    visible++;
                }
            }
        }
        var children = container.getChildren();
        Set<Node> retained = new HashSet<>(rows);
        children.removeIf(node -> !retained.contains(node));
        for (int index = 0; index < rows.size(); index++) {
            Node row = rows.get(index);
            if (index < children.size() && children.get(index) == row) continue;
            children.remove(row);
            children.add(index, row);
        }
    }

    void renderFileChatTimeline(Project project, ChatThread chat, VBox container) {
        renderChatTimeline(project, chat, container, chat.messages, false, false, true);
    }

    boolean isProgressNote(ChatMessage message) {
        if ("note".equals(message.progressType)) return true;
        return (message.progressType == null || message.progressType.isBlank())
                && message.text != null && message.text.length() > 85 && !message.text.endsWith("...");
    }

    Node progressBubble(Project project, ChatThread chat, List<ChatMessage> group,
                                ChatMessage note) {
        Agent agent = project.agent(note.agentId);
        String color = agent == null || agent.color == null ? "#7cbb90" : agent.color;
        VBox bubble = new VBox(7);
        bubble.getStyleClass().addAll("message-bubble", "agent-message");
        bubble.setMaxWidth(560);
        Label author = label(note.sender, "message-author");
        author.setStyle("-fx-text-fill: " + color + ";");
        bubble.getChildren().addAll(author, collapsibleMessageBody(project, chat, note));
        boolean afterNote = false;
        ChatMessage latestActivity = null;
        for (ChatMessage message : group) {
            if (message == note) { afterNote = true; continue; }
            if (afterNote && !isProgressNote(message)) latestActivity = message;
        }
        if (latestActivity != null) {
            String text = latestActivity.text.replaceAll("\\.{3}$", "");
            boolean done = text.endsWith("concluídos.") || text.endsWith("concluída.")
                    || text.endsWith("atualizados.");
            Label tool = label(text, "chat-tool-chip");
            tool.setGraphic(UiIcons.icon(done ? "check" : "ellipsis", 13));
            tool.setWrapText(false);
            tool.setTextOverrun(OverrunStyle.ELLIPSIS);
            tool.setMaxWidth(Region.USE_PREF_SIZE);
            bubble.getChildren().add(tool);
        }
        String time = note.time == null ? "" : note.time;
        if (time.length() >= 16) time = time.substring(11, 16);
        bubble.getChildren().add(messageFooter(project, chat, note, time));
        HBox line = row(12, agent == null ? dot(color) : smallAvatar(agent, 16), bubble, grow());
        line.setAlignment(Pos.TOP_LEFT);
        return line;
    }

    Node typingIndicator(Agent agent) {
        HBox dots = new HBox(4);
        dots.getStyleClass().add("chat-typing-dots");
        for (int index = 0; index < 3; index++) {
            Circle dot = new Circle(3.5, Color.web("#a4a4a3"));
            dots.getChildren().add(dot);
            if (!data.reduceAnimations) {
                FadeTransition pulse = new FadeTransition(Duration.millis(490), dot);
                pulse.setFromValue(0.3);
                pulse.setToValue(1);
                pulse.setAutoReverse(true);
                pulse.setCycleCount(Animation.INDEFINITE);
                pulse.setDelay(Duration.millis(index * 170));
                pulse.play();
                chatAnimations.add(pulse);
            }
        }
        HBox line = row(9, smallAvatar(agent, 14), dots,
                label(agent.name + " está digitando...", "chat-typing-label"), grow());
        line.getStyleClass().add("chat-typing-line");
        return line;
    }

    private void addChatEntry(List<Node> rows, Node node, String id, String visualKey, boolean animateNew) {
        node.setUserData(id);
        rows.add(node);
        boolean firstAppearance = shownChatMessages.add(visualKey);
        if (animateNew && firstAppearance && !data.reduceAnimations) {
            node.setOpacity(0);
            node.setTranslateY(12);
            FadeTransition fade = new FadeTransition(Duration.millis(260), node);
            fade.setFromValue(0);
            fade.setToValue(1);
            TranslateTransition slide = new TranslateTransition(Duration.millis(300), node);
            slide.setFromY(12);
            slide.setToY(0);
            slide.setInterpolator(Interpolator.EASE_OUT);
            fade.play();
            slide.play();
        }
    }

    void stopChatAnimations() {
        chatAnimations.forEach(Animation::stop);
        chatAnimations.clear();
    }

}
