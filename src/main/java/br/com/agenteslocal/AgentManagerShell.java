package br.com.agenteslocal;

import br.com.agenteslocal.board.BoardWorkspaceView;
import br.com.agenteslocal.calendar.CalendarAccountStore;
import br.com.agenteslocal.calendar.CalendarRemoteService;
import br.com.agenteslocal.git.GitWorkspaceView;
import br.com.agenteslocal.git.GitFolderSelection;
import br.com.agenteslocal.model.WorkspaceData;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.Approval;
import br.com.agenteslocal.model.WorkspaceData.ChatMessage;
import br.com.agenteslocal.model.WorkspaceData.ChatThread;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.model.WorkspaceData.Task;
import br.com.agenteslocal.mobile.MobileApi;
import br.com.agenteslocal.mobile.MobileBridgeServer;
import br.com.agenteslocal.mobile.PushNotificationService;
import br.com.agenteslocal.mobile.FirebaseRemoteSettings;
import br.com.agenteslocal.terminal.TerminalSession;
import br.com.agenteslocal.window.WindowsTitleBar;
import br.com.agenteslocal.window.MiniPlayer;
import br.com.agenteslocal.window.DesktopReminderNotifier;
import br.com.agenteslocal.window.UiIcons;
import javafx.animation.FadeTransition;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.stage.Stage;
import javafx.stage.DirectoryChooser;
import javafx.stage.Screen;
import javafx.stage.Window;
import javafx.util.Duration;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Application startup, navigation, sidebar, and desktop window lifecycle. */
abstract class AgentManagerShell extends AgentManagerCore {
    private long sidebarChatApprovals;
    private long sidebarTaskApprovals;
    private final SimpleIntegerProperty conversationActivityRevision = new SimpleIntegerProperty();
    @Override
    public void start(Stage primaryStage) {
        stage = primaryStage;
        try (InputStream sora = getClass().getResourceAsStream("/fonts/Sora.ttf");
             InputStream mono = getClass().getResourceAsStream("/fonts/JetBrainsMono-Regular.ttf")) {
            if (sora != null) Font.loadFont(sora, 14);
            if (mono != null) Font.loadFont(mono, 11);
        } catch (IOException error) {
            System.err.println("Maestro: fontes do mini player indisponíveis: " + error.getMessage());
        }
        try {
            data = repository.load();
        } catch (IOException e) {
            data = new WorkspaceData();
            alert("Dados locais", "Não foi possível carregar os dados: " + e.getMessage());
        }
        codexService.setConfiguredExecutable(data.codexPath);
        try { calendarRemoteService = new CalendarRemoteService(new CalendarAccountStore(repository.home())); }
        catch (IOException error) { calendarSetupError = error.getMessage(); }
        try {
            remoteSettings = FirebaseRemoteSettings.load(repository.home());
            if (!remoteSettings.configured()) {
                Path configFile = Path.of(System.getProperty("user.home"), "Projetos", "Pessoais",
                        "maestro-mobile", "src", "firebase-config.local.ts");
                if (!Files.isRegularFile(configFile)) {
                    configFile = Path.of(System.getProperty("user.home"), "Projetos", "Pessoais",
                            "maestro-mobile", "src", "firebaseConfig.local.ts");
                }
                if (Files.isRegularFile(configFile)) remoteSettings.importWebConfig(configFile);
            }
        }
        catch (IOException error) { remoteBridgeError = error.getMessage(); }
        try { pushNotifications = new PushNotificationService(repository.home()); }
        catch (IOException error) { mobileBridgeError = error.getMessage(); }
        try {
            mobileApi = new MobileApi(() -> data, repository, new MobileApi.Actions() {
                @Override public boolean send(Project project, ChatThread chat, Agent agent, String text,
                                              ChatMessage reply, List<String> attachments) {
                    return sendChat(project, chat, agent, text, reply, true, attachments);
                }
                @Override public void approve(Project project, Approval approval, boolean accept) {
                    if (accept) AgentManagerShell.this.approve(project, approval);
                    else reject(project, approval);
                }
                @Override public void answer(Project project, Approval question, int choice, String response, boolean skip) {
                    question.selectedChoice = choice;
                    question.responseDraft = response;
                    answerQuestion(project, question, skip, true);
                }
                @Override public void stop(Project project, Task task, boolean next) {
                    stopTask(project, task, next);
                }
                @Override public boolean editQueued(Project project, Task task, String text) {
                    return editQueuedMessage(project, task, text);
                }
                @Override public boolean deleteQueued(Project project, Task task) {
                    return deleteQueuedMessage(project, task);
                }
                @Override public boolean moveQueued(Project project, Task task, String direction) {
                    return moveQueuedMessage(project, task, direction);
                }
                @Override public void changed(Project project) {
                    if (!data.activeProjectId.equals(project.id)) return;
                    if ("files".equals(screen)) refreshVisibleChat();
                    else show(screen);
                }
                @Override public void registerPush(String token) throws IOException {
                    if (pushNotifications == null) throw new IOException("Notificações indisponíveis neste computador.");
                    pushNotifications.register(token);
                }
                @Override public void unregisterPush(String token) throws IOException {
                    if (pushNotifications != null) pushNotifications.unregister(token);
                }
            });
            mobileBridge = new MobileBridgeServer(repository.home(), mobileApi);
            mobileBridge.start();
            if (!mobileBridge.running()) mobileBridgeError = mobileBridge.error();
        } catch (IOException error) {
            mobileBridgeError = error.getMessage();
        }
        root = new BorderPane();
        root.getStyleClass().add("app-root");
        root.setMinHeight(0);
        Rectangle2D workArea = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(root, Math.max(1, Math.min(1440, workArea.getWidth() - 16)),
                Math.max(1, Math.min(860, workArea.getHeight() - 48)));
        scene.getStylesheets().add(getClass().getResource("/app.css").toExternalForm());
        stage.setTitle("maestro");
        stage.getIcons().add(new Image(getClass().getResource("/brand/maestro-icon.png").toExternalForm()));
        stage.setMinWidth(Math.min(1020, workArea.getWidth()));
        stage.setMinHeight(Math.min(680, workArea.getHeight()));
        stage.setScene(scene);
        stage.setOnCloseRequest(event -> {
            if (!canCloseWithFiles()) event.consume();
        });
        show(data.activeProject() == null ? "projects" : "overview");
        stage.show();
        fitWindowToWorkArea(scene);
        scene.heightProperty().addListener((obs, previous, current) -> keepContentAboveTaskbar(scene));
        stage.xProperty().addListener((obs, previous, current) -> keepContentAboveTaskbar(scene));
        stage.yProperty().addListener((obs, previous, current) -> keepContentAboveTaskbar(scene));
        stage.widthProperty().addListener((obs, previous, current) -> keepContentAboveTaskbar(scene));
        stage.heightProperty().addListener((obs, previous, current) -> keepContentAboveTaskbar(scene));
        keepContentAboveTaskbar(scene);
        WindowsTitleBar.apply(stage.getTitle());
        desktopReminderNotifier = new DesktopReminderNotifier(this::restoreMainWindow);
        if (data.miniPlayerEnabled) createMiniPlayer();
        stage.requestFocus();
        stage.focusedProperty().addListener((obs, oldValue, focused) -> {
            Platform.runLater(this::syncMiniPlayer);
            if (focused) root.lookupAll(".chat-history").forEach(node -> ((ChatHistory) node).requestLayout());
        });
        stage.iconifiedProperty().addListener((obs, oldValue, newValue) -> Platform.runLater(this::syncMiniPlayer));
        stage.showingProperty().addListener((obs, oldValue, newValue) -> Platform.runLater(this::syncMiniPlayer));
        Platform.runLater(this::resumeQueuedTasks);
        scheduledTimer = new Timeline(new KeyFrame(Duration.seconds(10), event -> {
            processScheduledMessages();
            processBoardReminders();
        }));
        scheduledTimer.setCycleCount(Animation.INDEFINITE);
        scheduledTimer.play();
        Platform.runLater(this::processScheduledMessages);
        Platform.runLater(this::processBoardReminders);
        if (remoteSettings != null && remoteSettings.signedIn()) restoreRemoteBridge();
    }

    private void fitWindowToWorkArea(Scene scene) {
        if (stage.isMaximized()) return;
        Rectangle2D area = workAreaForStage();
        stage.setWidth(Math.min(stage.getWidth(), area.getWidth()));
        stage.setHeight(Math.min(stage.getHeight(), area.getHeight()));
        stage.setX(Math.max(area.getMinX(), Math.min(stage.getX(), area.getMaxX() - stage.getWidth())));
        stage.setY(Math.max(area.getMinY(), Math.min(stage.getY(), area.getMaxY() - stage.getHeight())));
        keepContentAboveTaskbar(scene);
    }

    private Rectangle2D workAreaForStage() {
        return Screen.getScreensForRectangle(stage.getX() + stage.getWidth() / 2,
                stage.getY() + stage.getHeight() / 2, 1, 1).stream()
                .findFirst().orElse(Screen.getPrimary()).getVisualBounds();
    }

    private void keepContentAboveTaskbar(Scene scene) {
        double overlap = stage.getY() + scene.getY() + scene.getHeight() - workAreaForStage().getMaxY();
        root.setPadding(new Insets(0, 0, Math.max(0, Math.ceil(overlap)), 0));
    }

    void createMiniPlayer() {
        if (miniPlayer != null) return;
        miniPlayer = new MiniPlayer(stage, this::miniPlayerEntries, () -> !data.reduceAnimations,
                this::restoreMainWindow,
                entry -> {
                    Project current = project();
                    Task task = current == null ? null : current.task(entry.taskId());
                    if (task != null) stopTask(current, task, false);
                }, entry -> {
                    Project current = project();
                    Agent agent = current == null ? null : current.agent(entry.agentId());
                    if (agent != null) resumeAgentQueue(current, agent);
                }, getClass().getResource("/app.css").toExternalForm());
    }

    @Override
    public void stop() {
        if (scheduledTimer != null) scheduledTimer.stop();
        if (mobileBridge != null) mobileBridge.close();
        if (remoteBridge != null) remoteBridge.close();
        if (pushNotifications != null) pushNotifications.close();
        if (desktopReminderNotifier != null) desktopReminderNotifier.close();
        jiraBoardService.close();
        agentMessageSound.stop();
        if (miniPlayer != null) miniPlayer.close();
        terminalsByProject.values().forEach(sessions -> sessions.forEach(TerminalSession::close));
        workers.shutdownNow();
        gitWorkers.shutdownNow();
        calendarWorkers.shutdownNow();
        scheduleWorker.shutdownNow();
        pluginWorkers.shutdownNow();
    }

    Project project() {
        return data.activeProject();
    }

    Node boardPage(Project project) {
        if (boardWorkspaceView == null || boardWorkspaceView.project() != project)
            boardWorkspaceView = new BoardWorkspaceView(project, stage, jiraBoardService,
                    () -> {
                        save();
                        if (screen.equals("board")) show("board");
                    });
        return boardWorkspaceView.render();
    }

    private GitWorkspaceView gitWorkspaceView;

    Node gitPage(Project project) {
        if (project.folder == null || project.folder.isBlank()) {
            VBox page = page();
            page.getChildren().addAll(heading("Histórico e branches", "Explore os commits e worktrees do projeto."),
                    label("Vincule uma pasta ao projeto para abrir o histórico Git.", "muted"),
                    button("Escolher projeto", "primary-button", () -> show("projects")));
            return scroll(page);
        }
        Path folder;
        try { folder = Path.of(project.folder); }
        catch (RuntimeException error) {
            return label("A pasta do projeto não é válida: " + error.getMessage(), "muted");
        }
        Path repository = GitFolderSelection.repository(project, gitService);
        if (repository == null) {
            VBox page = page();
            page.getChildren().addAll(heading("Histórico e branches", "Selecione a pasta Git deste projeto."),
                    label("A pasta atual não contém um repositório Git selecionado.", "muted"),
                    button("Escolher pasta Git", "primary-button", () -> chooseFileGitFolder(project, folder.toAbsolutePath().normalize(), "git")));
            return scroll(page);
        }
        if (gitWorkspaceView == null) gitWorkspaceView = new GitWorkspaceView(gitWorkers,
                () -> show("files"), () -> chooseFileGitFolder(project(), Path.of(project().folder).toAbsolutePath().normalize(), "git"));
        return gitWorkspaceView.render(repository);
    }

    void chooseFileGitFolder(Project project, Path workspace, String returnScreen) {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("Escolha uma pasta com repositório Git");
        Path selected = GitFolderSelection.repository(project, gitService);
        Path initial = selected != null && selected.startsWith(workspace) ? selected : workspace;
        chooser.setInitialDirectory(initial.toFile());
        java.io.File selection = chooser.showDialog(stage);
        if (selection == null) return;
        Path chosen = GitFolderSelection.canonical(selection.toPath());
        if (!chosen.startsWith(GitFolderSelection.canonical(workspace))) {
            alert("Pasta Git", "Escolha a pasta do projeto ou uma subpasta dele.");
            return;
        }
        if (gitService.repositoryRoot(chosen) == null) {
            alert("Pasta Git", "A pasta escolhida não pertence a um repositório Git.");
            return;
        }
        project.gitFolder = chosen.toString();
        save();
        show(returnScreen);
    }

    void save() {
        try {
            repository.save(data);
        } catch (IOException e) {
            alert("Salvar dados", "Não foi possível salvar: " + e.getMessage());
        }
        Runnable refresh = () -> {
            refreshConversationActivity();
            if (miniPlayer != null && miniPlayer.isShowing()) miniPlayer.refresh();
        };
        if (Platform.isFxApplicationThread()) refresh.run();
        else Platform.runLater(refresh);
    }

    void refreshConversationActivity() {
        conversationActivityRevision.set(conversationActivityRevision.get() + 1);
    }

    ConversationActivity conversationActivity(Project project, ChatThread chat, boolean compact) {
        return new ConversationActivity(project, chat, compact, conversationActivityRevision);
    }

    void observeConversationHistory(ChatThread chat, ChatHistory history) {
        history.setOnVisibleMessagesChanged(() -> {
            if (chat.unseenCompletionIds.isEmpty() || stage == null || !stage.isFocused()) return;
            Platform.runLater(() -> {
                if (!stage.isFocused() || stage.isIconified() || history.getScene() != stage.getScene()
                        || history.getScene() == null) return;
                if (chat.unseenCompletionIds.removeAll(history.visibleMessageIds())) save();
            });
        });
    }

    List<MiniPlayer.Entry> miniPlayerEntries() {
        Project current = project();
        if (current == null) return List.of();
        List<MiniPlayer.Entry> entries = new ArrayList<>();
        for (Agent agent : current.agents) {
            Task active = current.tasks.stream().filter(task -> agent.id.equals(task.agentId)
                    && List.of("Em andamento", "Interrompendo").contains(task.status)).findFirst().orElse(null);
            boolean resumable = "disponível".equals(agent.status) && current.tasks.stream().anyMatch(task -> agent.id.equals(task.agentId)
                    && "Pausada".equals(task.status));
            String activity = active == null ? "Disponível · " + current.name : active.title;
            entries.add(new MiniPlayer.Entry(agent.id, agent.visualId, agent.color, agent.eyeColor,
                    agent.animations, agent.name, activity,
                    active == null ? "" : active.id, active != null && "Em andamento".equals(active.status),
                    resumable));
        }
        entries.sort((first, second) -> Boolean.compare(second.running(), first.running()));
        if (entries.stream().anyMatch(MiniPlayer.Entry::running))
            return entries.stream().filter(MiniPlayer.Entry::running).toList();
        if (entries.stream().anyMatch(MiniPlayer.Entry::resumable))
            return entries.stream().filter(MiniPlayer.Entry::resumable).toList();
        return entries;
    }

    void syncMiniPlayer() {
        if (miniPlayer == null) return;
        if (!data.miniPlayerEnabled) {
            miniPlayer.hide();
            return;
        }
        boolean childDialogOpen = Window.getWindows().stream().anyMatch(window ->
                window.isShowing() && window instanceof Stage child && child.getOwner() == stage);
        if (stage.isShowing() && (stage.isIconified() || !stage.isFocused()) && !childDialogOpen)
            miniPlayer.show(stage);
        else miniPlayer.hide();
    }

    void setMiniPlayerEnabled(boolean enabled) {
        if (data.miniPlayerEnabled == enabled) return;
        data.miniPlayerEnabled = enabled;
        if (enabled) createMiniPlayer();
        else if (miniPlayer != null) {
            miniPlayer.close();
            miniPlayer = null;
        }
        save();
        syncMiniPlayer();
    }

    void restoreMainWindow() {
        stage.setIconified(false);
        stage.show();
        stage.toFront();
        stage.requestFocus();
        if (miniPlayer != null) miniPlayer.hide();
    }

    void processBoardReminders() {
        if (data == null || desktopReminderNotifier == null) return;
        var due = boardReminderService.collectDue(data, System.currentTimeMillis());
        if (due.isEmpty()) return;
        save();
        for (var reminder : due) desktopReminderNotifier.show(reminder.cardTitle() + " · " + reminder.projectName(),
                reminder.text().isBlank() ? "Lembrete do quadro " + reminder.boardName() : reminder.text());
    }

    void show(String nextScreen) {
        String previousScreen = screen;
        ChatHistory previousHistory = chatHistory;
        String focusedChatField = "";
        int chatCaret = 0;
        if (previousScreen.equals("chat") && nextScreen.equals("chat") && chatTimeline != null) {
            Node focus = root.getScene() == null ? null : root.getScene().getFocusOwner();
            if (focus instanceof TextInputControl field) {
                if (field.getStyleClass().contains("chat-input")) focusedChatField = ".chat-input";
                else if (field.getStyleClass().contains("chat-search")) focusedChatField = ".chat-search";
                chatCaret = field.getCaretPosition();
            }
        }
        screen = nextScreen;
        Project project = project();
        if (project == null && !nextScreen.equals("projects")) {
            screen = "projects";
        }
        if (previousScreen.equals("chat") && !screen.equals("chat")) stopChatAnimations();
        root.setLeft(sidebar());
        Node content = switch (screen) {
            case "overview" -> overview();
            case "chat" -> chat();
            case "agents" -> agents();
            case "tasks" -> tasks();
            case "board" -> boardPage(project);
            case "calendar" -> CalendarScreen.render(this, project);
            case "git" -> gitPage(project);
            case "files" -> files();
            case "terminals" -> terminals();
            case "knowledge" -> knowledge();
            case "integrations", "plugins" -> plugins();
            case "mcps" -> mcps();
            case "models" -> models();
            case "settings" -> settings();
            default -> projects();
        };
        root.setCenter(content);
        if (screen.equals("chat")) {
            root.applyCss();
            root.layout();
            if (chatHistory != previousHistory) chatHistory.goToEnd();
            if (!focusedChatField.isEmpty() && chatHistory == previousHistory
                    && root.lookup(focusedChatField) instanceof TextInputControl input) {
                input.requestFocus();
                input.positionCaret(Math.min(chatCaret, input.getLength()));
            }
        }
        if (data.reduceAnimations || previousScreen.equals(screen)) return;
        FadeTransition fade = new FadeTransition(Duration.millis(180), content);
        fade.setFromValue(0.55);
        fade.setToValue(1);
        fade.play();
        TranslateTransition slide = new TranslateTransition(Duration.millis(220), content);
        slide.setFromY(10);
        slide.setToY(0);
        slide.play();
    }

    ScrollPane sidebar() {
        boolean collapsed = data.sidebarCollapsed;
        VBox bar = new VBox(4);
        bar.getStyleClass().add("sidebar");
        if (collapsed) bar.getStyleClass().add("collapsed");
        bar.setMinHeight(Region.USE_PREF_SIZE);

        Button toggle = new Button();
        toggle.setGraphic(UiIcons.icon(collapsed ? "panel-left-open" : "panel-left-close", 18));
        toggle.getStyleClass().add("sidebar-toggle");
        toggle.setTooltip(new Tooltip(collapsed ? "Expandir menu" : "Recolher menu"));
        toggle.setAccessibleText(collapsed ? "Expandir menu lateral" : "Recolher menu lateral");
        toggle.setOnAction(event -> {
            data.sidebarCollapsed = !data.sidebarCollapsed;
            save();
            root.setLeft(sidebar());
        });
        HBox brand;
        if (collapsed) {
            brand = row(0, toggle);
            brand.setAlignment(Pos.CENTER);
        } else {
            ImageView logo = new ImageView(new Image(getClass().getResource("/brand/maestro-icon.png").toExternalForm()));
            logo.setFitWidth(27);
            logo.setFitHeight(27);
            logo.setPreserveRatio(true);
            Label title = label("maestro", "brand-title");
            brand = row(12, logo, title, grow(), toggle);
        }
        brand.getStyleClass().add("brand");
        bar.getChildren().add(brand);

        if (!collapsed) bar.getChildren().add(label("PROJETO", "eyebrow"));
        Project project = project();
        Button projectButton = button(collapsed ? "" : project == null ? "+ Escolher projeto" : project.name,
                "project-selector", () -> show("projects"));
        if (collapsed) projectButton.setGraphic(UiIcons.icon("folder-open", 18));
        projectButton.setTooltip(new Tooltip(project == null ? "Escolher projeto" : "Projetos: " + project.name));
        projectButton.setAccessibleText(project == null ? "Escolher projeto" : "Abrir projetos. Atual: " + project.name);
        projectButton.setMaxWidth(Double.MAX_VALUE);
        bar.getChildren().add(projectButton);
        bar.getChildren().add(spacer(8));

        if (project != null) {
            bar.getChildren().addAll(nav("layout-dashboard", "Visão geral", "overview"),
                    nav("message-circle", "Chat", "chat"));
            if (screen.equals("chat") && !collapsed) bar.getChildren().add(chatThreadList(project));
            bar.getChildren().addAll(
                    nav("bot", "Agentes", "agents"),
                    nav("list-todo", "Tarefas", "tasks"),
                    nav("columns-3", "Quadro", "board"),
                    nav("calendar-days", "Agenda", "calendar"),
                    nav("files", "Arquivos", "files"),
                    nav("git-branch", "Git", "git"),
                    nav("terminal", "Terminais", "terminals"),
                    nav("database", "Conhecimento", "knowledge"),
                    nav("plug-zap", "MCPs e plugins", "plugins"),
                    nav("cpu", "Modelos", "models"));
        }
        bar.getChildren().add(nav("settings", "Configurações", "settings"));
        Region fill = new Region();
        VBox.setVgrow(fill, Priority.ALWAYS);
        bar.getChildren().add(fill);
        if (!collapsed) {
            bar.getChildren().add(label("OUTROS PROJETOS", "eyebrow"));
            for (Project other : data.projects) {
                if (project != null && other.id.equals(project.id)) continue;
                Button b = button(other.name, "sidebar-project", () -> {
                    data.activeProjectId = other.id;
                    selectedAgentId = "";
                    selectedFile = "";
                    save();
                    show("overview");
                });
                b.setMaxWidth(Double.MAX_VALUE);
                b.setMinWidth(0);
                HBox.setHgrow(b, Priority.ALWAYS);
                bar.getChildren().add(row(3, b, conversationActivity(other, null, true)));
            }
            if (data.projects.isEmpty()) bar.getChildren().add(label("Nenhum projeto ainda", "muted"));
        }
        HBox status = new HBox(8, dot(codexService.available() ? "#76bb8b" : "#d7a352"));
        if (collapsed) {
            status.setAlignment(Pos.CENTER);
            Tooltip.install(status, new Tooltip(codexService.available() ? "Codex disponível" : "Codex não encontrado"));
        } else {
            status.getChildren().add(label(codexService.available() ? "Codex disponível" : "Codex não encontrado", "sidebar-status"));
        }
        status.getStyleClass().add("sidebar-footer");
        bar.getChildren().add(status);
        ScrollPane scroll = new ScrollPane(bar);
        scroll.getStyleClass().add("sidebar-scroll");
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setPrefWidth(collapsed ? 70 : 252);
        scroll.setMinWidth(collapsed ? 70 : 230);
        scroll.setMaxWidth(collapsed ? 70 : 252);
        return scroll;
    }

    Node chatThreadList(Project project) {
        VBox section = new VBox(3);
        section.getStyleClass().add("chat-thread-section");
        Button create = button("+", "chat-thread-create", () -> createChat(project));
        create.setTooltip(new Tooltip("Criar conversa em grupo"));
        section.getChildren().add(row(5, label("CONVERSAS", "eyebrow"), grow(), create));
        VBox entries = new VBox(3);
        long groupCount = project.chats.stream().filter(chat -> !chat.isPrivate() && !chat.isCodex()).count();
        for (ChatThread chat : project.chats) {
            if (chat.isPrivate() || chat.isCodex()) continue;
            Button open = button(shorten(chat.name, 23),
                    chat.id.equals(project.activeChatId) ? "chat-thread-button selected" : "chat-thread-button",
                    () -> selectChat(project, chat));
            open.setGraphic(UiIcons.icon("message-circle", 14));
            open.setTooltip(new Tooltip(chat.name));
            open.setContextMenu(conversationMenu(project, chat));
            open.setMinWidth(0);
            open.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(open, Priority.ALWAYS);
            Button rename = button("✎", "chat-thread-rename", () -> renameChat(project, chat));
            rename.setTooltip(new Tooltip("Renomear conversa"));
            HBox line = row(2, open, conversationActivity(project, chat, true), rename);
            line.getStyleClass().add("chat-thread-row");
            entries.getChildren().add(line);
        }
        if (groupCount == 0) entries.getChildren().add(label("Nenhuma conversa em grupo", "tiny-muted"));
        Button createCodex = button("+", "chat-thread-create", () -> createCodexChat(project));
        createCodex.setTooltip(new Tooltip("Criar chat individual com o Codex"));
        HBox codexHeader = row(5, label("CODEX", "eyebrow"), grow(), createCodex);
        VBox.setMargin(codexHeader, new Insets(10, 0, 4, 0));
        entries.getChildren().add(codexHeader);
        for (ChatThread chat : project.chats) {
            if (!chat.isCodex()) continue;
            Button open = button(shorten(chat.name, 22),
                    chat.id.equals(project.activeChatId) ? "chat-thread-button selected" : "chat-thread-button",
                    () -> selectChat(project, chat));
            open.setGraphic(UiIcons.icon("terminal", 14));
            open.setTooltip(new Tooltip("Chat individual com o Codex"));
            open.setContextMenu(conversationMenu(project, chat));
            open.setMinWidth(0);
            open.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(open, Priority.ALWAYS);
            Button rename = button("✎", "chat-thread-rename", () -> renameChat(project, chat));
            entries.getChildren().add(row(2, open, conversationActivity(project, chat, true), rename));
        }
        Label individualTitle = label("INDIVIDUAIS", "eyebrow");
        VBox.setMargin(individualTitle, new Insets(10, 0, 4, 0));
        entries.getChildren().add(individualTitle);
        for (Agent agent : project.agents) {
            ChatThread privateChat = project.chats.stream()
                    .filter(chat -> agent.id.equals(chat.privateAgentId)).findFirst().orElse(null);
            Button open = button(shorten(agent.name, 22),
                    privateChat != null && privateChat.id.equals(project.activeChatId)
                            ? "chat-thread-button selected" : "chat-thread-button",
                    () -> openPrivateChat(project, agent));
            open.setGraphic(smallAvatar(agent, 9));
            open.setTooltip(new Tooltip("Conversa individual com " + agent.name));
            if (privateChat != null) open.setContextMenu(conversationMenu(project, privateChat));
            open.setMaxWidth(Double.MAX_VALUE);
            if (privateChat == null) entries.getChildren().add(open);
            else {
                open.setMinWidth(0);
                HBox.setHgrow(open, Priority.ALWAYS);
                entries.getChildren().add(row(2, open, conversationActivity(project, privateChat, true)));
            }
        }
        for (ChatThread chat : project.chats) {
            if (!chat.isPrivate() || project.agent(chat.privateAgentId) != null) continue;
            Button open = button(shorten(chat.name + " (agente removido)", 27),
                    chat.id.equals(project.activeChatId) ? "chat-thread-button selected" : "chat-thread-button",
                    () -> selectChat(project, chat));
            open.setContextMenu(conversationMenu(project, chat));
            open.setMinWidth(0);
            open.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(open, Priority.ALWAYS);
            entries.getChildren().add(row(2, open, conversationActivity(project, chat, true)));
        }
        ScrollPane list = new ScrollPane(entries);
        list.setFitToWidth(true);
        list.setMaxHeight(320);
        list.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        list.getStyleClass().add("chat-thread-scroll");
        section.getChildren().add(list);
        return section;
    }

    abstract ContextMenu conversationMenu(Project project, ChatThread chat);

    void createChat(Project project) {
        Dialog<ButtonType> prompt = dialog("Nova conversa");
        long groupCount = project.chats.stream().filter(chat -> !chat.isPrivate() && !chat.isCodex()).count();
        TextField name = field("Nova conversa " + (groupCount + 1), "Nome da conversa");
        prompt.getDialogPane().setContent(new VBox(8, label("Nome", "row-title"), name));
        if (prompt.showAndWait().orElse(ButtonType.CANCEL).getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
        String title = name.getText().trim();
        if (title.isBlank()) { alert("Conversa", "Informe um nome para a conversa."); return; }
        if (project.chats.stream().anyMatch(chat -> chat.name.equalsIgnoreCase(title))) {
            alert("Conversa", "Já existe uma conversa com esse nome.");
            return;
        }
        ChatThread chat = new ChatThread();
        chat.name = title;
        project.chats.add(chat);
        selectChat(project, chat);
    }

    void createCodexChat(Project project) {
        ChatThread chat = promptCodexChat(project);
        if (chat != null) selectChat(project, chat);
    }

    ChatThread promptCodexChat(Project project) {
        Dialog<ButtonType> prompt = dialog("Novo chat Codex");
        long count = project.chats.stream().filter(ChatThread::isCodex).count();
        TextField name = field("Codex " + (count + 1), "Nome do chat");
        prompt.getDialogPane().setContent(new VBox(8, label("Nome", "row-title"), name,
                label("Cada chat tem seu próprio histórico. O Codex pode usar contexto das outras conversas deste projeto quando for relevante.", "muted")));
        if (prompt.showAndWait().orElse(ButtonType.CANCEL).getButtonData() != ButtonBar.ButtonData.OK_DONE) return null;
        String title = name.getText().trim();
        if (title.isBlank() || title.length() > 80) {
            alert("Chat Codex", "Informe um nome de até 80 caracteres.");
            return null;
        }
        if (project.chats.stream().anyMatch(chat -> chat.name.equalsIgnoreCase(title))) {
            alert("Chat Codex", "Já existe uma conversa com esse nome.");
            return null;
        }
        ChatThread chat = new ChatThread();
        chat.name = title;
        chat.codexChat = true;
        project.chats.add(chat);
        return chat;
    }

    void openPrivateChat(Project project, Agent agent) {
        ChatThread chat = project.chats.stream()
                .filter(existing -> agent.id.equals(existing.privateAgentId)).findFirst().orElse(null);
        if (chat == null) {
            chat = new ChatThread();
            chat.name = "Conversa com " + agent.name;
            chat.privateAgentId = agent.id;
            project.chats.add(chat);
        }
        selectChat(project, chat);
    }

    void renameChat(Project project, ChatThread chat) {
        Dialog<ButtonType> prompt = dialog("Renomear conversa");
        TextField name = field(chat.name, "Nome da conversa");
        prompt.getDialogPane().setContent(new VBox(8, label("Nome", "row-title"), name));
        if (prompt.showAndWait().orElse(ButtonType.CANCEL).getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
        String title = name.getText().trim();
        if (title.isBlank()) { alert("Conversa", "Informe um nome para a conversa."); return; }
        if (project.chats.stream().anyMatch(other -> other != chat && other.name.equalsIgnoreCase(title))) {
            alert("Conversa", "Já existe uma conversa com esse nome.");
            return;
        }
        chat.name = title;
        save();
        show("chat");
    }

    void selectChat(Project project, ChatThread chat) {
        project.activeChatId = chat.id;
        selectedAgentId = "";
        save();
        show("chat");
    }

    Button nav(String icon, String title, String page) {
        long count = switch (page) {
            case "chat" -> sidebarChatApprovals = pendingApprovals(project(), true);
            case "tasks" -> sidebarTaskApprovals = pendingApprovals(project(), false);
            default -> 0;
        };
        Button button = new Button();
        if (data.sidebarCollapsed) {
            StackPane content = new StackPane(UiIcons.icon(icon, 18));
            content.setPrefSize(28, 28);
            if (count > 0) {
                Label badge = label(String.valueOf(count), "nav-compact-badge");
                StackPane.setAlignment(badge, Pos.TOP_RIGHT);
                content.getChildren().add(badge);
            }
            button.setGraphic(content);
            button.getStyleClass().add("compact");
            button.setTooltip(new Tooltip(title + (count > 0 ? " · " + count + " pendentes" : "")));
        } else {
            Label caption = label(title, "nav-text");
            caption.setWrapText(false);
            HBox content = row(8, UiIcons.icon(icon, 18), caption);
            if (page.equals("chat")) content.getChildren().add(conversationActivity(project(), null, true));
            if (count > 0) {
                content.getChildren().addAll(grow(), label(String.valueOf(count),
                        "nav-count", page.equals("chat") ? "chat-count" : "tasks-count"));
                content.setPrefWidth(210);
            }
            button.setGraphic(content);
        }
        button.setAccessibleText(title);
        button.setMaxWidth(Double.MAX_VALUE);
        button.setMinHeight(34);
        button.setPrefHeight(34);
        button.setMaxHeight(34);
        button.getStyleClass().add("nav-button");
        if (screen.equals(page) || (page.equals("plugins") && screen.equals("mcps"))) button.getStyleClass().add("selected");
        button.setOnAction(event -> show(page));
        return button;
    }

    void refreshChatNavigation(Project project) {
        if (sidebarChatApprovals != pendingApprovals(project, true)
                || sidebarTaskApprovals != pendingApprovals(project, false)) {
            root.setLeft(sidebar());
        }
    }

    private long pendingApprovals(Project project, boolean chatOnly) {
        if (project == null) return 0;
        String chatId = project.activeChat().id;
        return project.approvals.stream().filter(approval -> "Pendente".equals(approval.status)
                && (!chatOnly || ("question".equals(approval.kind)
                && chatId.equals(project.chatFor(project.task(approval.taskId)).id)))).count();
    }

}
