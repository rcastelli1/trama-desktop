package br.com.agenteslocal;

import br.com.agenteslocal.files.FileEditorPane;
import br.com.agenteslocal.files.EditorFonts;
import br.com.agenteslocal.files.ExplorerDivider;
import br.com.agenteslocal.files.CodeHighlighting;
import br.com.agenteslocal.files.FileKindIcon;
import br.com.agenteslocal.files.ProjectFileEditor;
import br.com.agenteslocal.git.GitService;
import br.com.agenteslocal.git.GitFolderSelection;
import br.com.agenteslocal.git.DiffParser;
import br.com.agenteslocal.model.WorkspaceData.ChatThread;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.window.UiIcons;
import javafx.collections.FXCollections;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.DoubleBinding;
import javafx.beans.binding.NumberBinding;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuButton;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TitledPane;
import javafx.scene.control.CheckBox;
import javafx.scene.input.MouseButton;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;
import br.com.agenteslocal.terminal.TerminalSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.nio.file.FileVisitResult;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;

/** Project file explorer and Git changes interface. */
abstract class FilesScreen extends TerminalsScreen {
    private static final double DEFAULT_EXPLORER_WIDTH = 382;
    private static final double MIN_EXPLORER_WIDTH = 175;
    private static final double MAX_EXPLORER_WIDTH = 620;
    private static final double DIFF_LINE_NUMBER_WIDTH = 36;
    private static final double DIFF_LIST_SCROLLBAR_SPACE = 20;
    private static final int DIFF_SYNTAX_LIMIT = 1_000;
    private final ProjectFileEditor projectFileEditor = new ProjectFileEditor();
    private final Map<String, ProjectFileEditor.Document> fileDocuments = new HashMap<>();
    private String fileViewMode = "Código";
    private FileEditorPane activeEditor;
    private HBox fileTabs;
    private final Map<String, GitService.Change> fileGitChanges = new HashMap<>();
    private Path fileGitRoot;
    private String fileBottomTab = "Problemas";
    private boolean fileBottomVisible = true;
    private VBox fileProblemView;
    private Button fileProblemsTabButton;
    private BorderPane filesLayout;
    private FileChatPane fileChatPane;
    private boolean fileChatOpen;
    private Button fileChatToggle;
    private List<String> fileEditorFonts;
    private Region fileDiffSurface;

    Node files() {
        fileDiffSurface = null;
        if (filesLayout != null) filesLayout.setRight(null);
        if (activeEditor != null) {
            if (data.fileAutoSave && activeEditor.document().dirty()) activeEditor.saveNow();
            activeEditor.cancelPendingSave();
            activeEditor = null;
        }
        Project project = project();
        if (project.folder.isBlank() || !Files.isDirectory(Path.of(project.folder))) {
            VBox page = page();
            page.getChildren().addAll(heading("Arquivos", "Explore o projeto e revise as mudanças dos agentes."),
                    emptyText("Vincule uma pasta ao projeto para abrir os arquivos."),
                    button("Escolher pasta", "primary-button", () -> editProject(project)));
            return scroll(page);
        }
        if (!filesProjectId.equals(project.id)) {
            filesProjectId = project.id;
            selectedFile = "";
            fileViewMode = "Código";
            openFiles.clear();
            expandedFileFolders.clear();
            fileChangesScrollPosition = 0;
            fileChatOpen = false;
            fileChatPane = null;
        }
        Path folder = Path.of(project.folder).toAbsolutePath().normalize();
        Path gitRoot = GitFolderSelection.repository(project, gitService);
        fileGitRoot = gitRoot;
        boolean isGit = gitRoot != null;
        List<GitService.Change> changes = isGit ? gitService.changes(gitRoot) : List.of();
        Map<String, GitService.Change> byPath = new HashMap<>();
        List<GitService.Change> visibleChanges = new ArrayList<>();
        for (GitService.Change change : changes) {
            String workspacePath = GitFolderSelection.workspacePath(folder, gitRoot, change.path());
            if (workspacePath == null) continue;
            byPath.put(workspacePath, change);
            visibleChanges.add(change);
        }
        fileGitChanges.clear();
        fileGitChanges.putAll(byPath);
        if (!selectedFile.isBlank() && !openFiles.contains(selectedFile)) openFiles.add(selectedFile);
        if (!selectedFile.isBlank()) rememberFileFolders(selectedFile);
        BorderPane layout = new BorderPane();
        filesLayout = layout;
        layout.getStyleClass().add("files-layout");
        Region explorer = fileSidebar(project, folder, gitRoot, visibleChanges, byPath);
        var requestedWidth = new SimpleDoubleProperty(normalizedExplorerWidth(data.fileExplorerWidth));
        var availableWidth = Bindings.createDoubleBinding(() -> {
            double width = layout.getWidth();
            double dockWidth = layout.getRight() == null ? 0 : fileChatWidth(width);
            return width <= 0 ? MAX_EXPLORER_WIDTH
                    : Math.max(MIN_EXPLORER_WIDTH, Math.min(MAX_EXPLORER_WIDTH, width - dockWidth - 318));
        }, layout.widthProperty(), layout.rightProperty());
        explorer.prefWidthProperty().bind(Bindings.min(requestedWidth, availableWidth));
        explorer.minWidthProperty().bind(explorer.prefWidthProperty());
        explorer.maxWidthProperty().bind(explorer.prefWidthProperty());
        ExplorerDivider splitter = new ExplorerDivider(explorer::getWidth,
                width -> requestedWidth.set(Math.min(normalizedExplorerWidth(width), availableWidth.get())),
                () -> {
                    data.fileExplorerWidth = requestedWidth.get();
                    save();
                }, DEFAULT_EXPLORER_WIDTH);
        HBox sidebar = new HBox(explorer, splitter);
        sidebar.setFillHeight(true);
        layout.setLeft(sidebar);
        Region viewer = (Region) fileViewer(project, folder, byPath.get(selectedFile.replace('\\', '/')));
        viewer.setMinSize(0, 0);
        clipFileRegion(viewer);
        layout.setCenter(viewer);
        if (fileChatOpen) openFileChat(project);
        return layout;
    }

    private static double normalizedExplorerWidth(double width) {
        if (!Double.isFinite(width)) return DEFAULT_EXPLORER_WIDTH;
        return Math.clamp(width, MIN_EXPLORER_WIDTH, MAX_EXPLORER_WIDTH);
    }

    private static double fileChatWidth(double windowWidth) {
        return Math.clamp(windowWidth * .34, 245, 356);
    }

    private static void clipFileRegion(Region region) {
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(region.widthProperty());
        clip.heightProperty().bind(region.heightProperty());
        region.setClip(clip);
    }

    private void openFileChat(Project project) {
        if (fileChatPane == null) {
            fileChatPane = new FileChatPane(this, project, this::closeFileChat);
            clipFileRegion(fileChatPane);
        }
        fileChatOpen = true;
        fileChatPane.prefWidthProperty().bind(Bindings.createDoubleBinding(
                () -> fileChatWidth(filesLayout.getWidth()), filesLayout.widthProperty()));
        filesLayout.setRight(fileChatPane);
        updateFileChatToggle();
        fileChatPane.resume();
    }

    private void closeFileChat() {
        fileChatOpen = false;
        filesLayout.setRight(null);
        fileChatPane.prefWidthProperty().unbind();
        updateFileChatToggle();
        stopChatAnimations();
    }

    private void updateFileChatToggle() {
        fileChatToggle.setTooltip(new Tooltip(fileChatOpen ? "Fechar chat lateral" : "Abrir chat lateral"));
        fileChatToggle.getStyleClass().remove("selected");
        if (fileChatOpen) fileChatToggle.getStyleClass().add("selected");
    }

    @Override void refreshFileChat() {
        if (fileChatOpen && fileChatPane != null && fileChatPane.getScene() != null) fileChatPane.refresh();
    }

    @Override boolean refreshFileChatComposer(Project project, ChatThread chat) {
        if (!"files".equals(screen) || !fileChatOpen || fileChatPane == null || !fileChatPane.isShowing(project, chat))
            return false;
        fileChatPane.refreshDraft();
        fileChatPane.focusComposer();
        return true;
    }

    @Override void jumpToMessage(String messageId) {
        if ("files".equals(screen) && fileChatOpen && fileChatPane != null) fileChatPane.jumpToMessage(messageId);
        else super.jumpToMessage(messageId);
    }

    VBox fileSidebar(Project project, Path folder, Path gitRoot, List<GitService.Change> changes,
                             Map<String, GitService.Change> byPath) {
        boolean isGit = gitRoot != null;
        VBox sidebar = new VBox(7);
        sidebar.getStyleClass().add("files-sidebar");
        clipFileRegion(sidebar);
        Label title = label("Arquivos", "files-title");
        title.setWrapText(false);
        Label branch = label(isGit ? gitService.branch(gitRoot) : "Sem Git", "files-branch");
        branch.setWrapText(false);
        branch.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        branch.setMaxWidth(255);
        branch.setTooltip(new Tooltip(branch.getText()));
        Button chooseGit = fileIconButton("git-branch", "Pasta Git", () -> chooseFileGitFolder(project, folder, "files"));
        chooseGit.setTooltip(new Tooltip(isGit ? "Pasta Git: " + gitRoot : "Escolher um repositório dentro do projeto"));
        HBox top = row(7, title, grow(), chooseGit, fileIconButton("refresh-cw", "Atualizar arquivos", this::refreshFileView));
        top.getStyleClass().add("files-top");
        HBox branchBar = row(8, UiIcons.icon("git-branch", 16), branch);
        branchBar.getStyleClass().add("files-branch-bar");
        if (isGit) {
            long modified = changes.stream().filter(change -> !GitFolderSelection.badge(change).equals("U")
                    && !GitFolderSelection.badge(change).equals("A")).count();
            long created = changes.size() - modified;
            HBox counts = row(7, label(modified + " modificados", "files-count-modified"),
                    label(created + " novos", "files-count-new"));
            counts.getStyleClass().add("files-change-counts");
            VBox summary = new VBox(7, branchBar, counts);
            summary.getStyleClass().add("files-git-summary");
            sidebar.getChildren().addAll(top, summary);
        } else {
            sidebar.getChildren().addAll(top, branchBar,
                    label("Escolha a subpasta que contém o repositório Git.", "files-no-git"));
        }
        TextField search = field("", "Ir para arquivo… (Enter)");
        search.getStyleClass().add("files-search");
        search.setOnAction(event -> {
            String found = findProjectFile(folder, search.getText());
            if (found == null) alert("Arquivo", "Nenhum arquivo encontrado com esse nome.");
            else openFile(found);
        });

        VBox version = new VBox(7);
        if (isGit) {
            TextField commit = field("", "Mensagem do commit");
            commit.setMaxWidth(Double.MAX_VALUE);
            long staged = changes.stream().filter(GitService.Change::staged).count();
            Button commitButton = button("Fazer commit de " + staged + " arquivo(s) preparado(s)", "primary-button files-commit", () -> {
                if (fileDocuments.values().stream().anyMatch(ProjectFileEditor.Document::dirty)) {
                    alert("Commit", "Salve ou descarte as alterações abertas no editor antes de fazer o commit.");
                    return;
                }
                if (commit.getText().isBlank()) { alert("Commit", "Escreva uma mensagem para o commit."); return; }
                if (!confirm("Fazer commit", "Confirmar o commit dos arquivos preparados?")) return;
                String output = gitService.commit(gitRoot, commit.getText().trim());
                if (!output.isBlank()) alert("Git", output);
                show("files");
            });
            commitButton.setDisable(staged == 0);
            commitButton.setMaxWidth(Double.MAX_VALUE);
            version.getChildren().addAll(commit, commitButton);
            int ahead = gitService.aheadCount(gitRoot);
            if (ahead > 0) {
                Button push = button("↑ Enviar " + ahead + " commit(s)", "files-push-button", () -> {
                    if (!confirm("Enviar commits", "Enviar os commits locais desta branch para o remoto?")) return;
                    String result = gitService.push(gitRoot);
                    if (!result.isBlank()) alert("Git push", result);
                    show("files");
                });
                push.setMaxWidth(Double.MAX_VALUE);
                version.getChildren().add(push);
            }
        } else {
            version.getChildren().add(label("Esta pasta não é um repositório Git.", "tiny-muted"));
        }
        VBox changed = new VBox(2);
        long staged = changes.stream().filter(GitService.Change::staged).count();
        changed.getChildren().add(label("PREPARADAS · " + staged, "files-eyebrow"));
        changes.stream().filter(GitService.Change::staged).forEach(c -> changed.getChildren().add(fileChangeRow(folder, gitRoot, c)));
        long working = changes.stream().filter(this::hasWorkingChange).count();
        changed.getChildren().add(label("ALTERAÇÕES · " + working, "files-eyebrow"));
        changes.stream().filter(this::hasWorkingChange).forEach(c -> changed.getChildren().add(fileChangeRow(folder, gitRoot, c)));
        if (changes.isEmpty()) changed.getChildren().add(label("Nenhuma alteração", "tiny-muted"));
        ScrollPane changeScroll = new ScrollPane(changed);
        changeScroll.setFitToWidth(true);
        changeScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        changeScroll.getStyleClass().add("files-changes-scroll");
        changeScroll.setPrefHeight(Math.min(292, Math.max(95, 56 + changes.size() * 31)));
        changeScroll.setMinHeight(80);
        changeScroll.setVvalue(fileChangesScrollPosition);
        changeScroll.vvalueProperty().addListener((obs, old, value) -> fileChangesScrollPosition = value.doubleValue());
        VBox sourceControl = new VBox(6, version, changeScroll);
        if (isGit) {
            sourceControl.getStyleClass().add("files-source-control");
            sidebar.getChildren().add(sourceControl);
        }
        sidebar.getChildren().add(search);
        sidebar.getChildren().add(label("EXPLORADOR", "files-eyebrow"));
        TreeItem<Path> rootItem = new TreeItem<>(folder);
        rootItem.setExpanded(true);
        populateFileFolder(rootItem, folder, byPath);
        TreeView<Path> explorer = new TreeView<>(rootItem);
        explorer.setShowRoot(false);
        explorer.getStyleClass().add("files-tree");
        explorer.setCellFactory(view -> new TreeCell<>() {
            @Override protected void updateItem(Path item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) { setText(null); setGraphic(null); setTooltip(null); return; }
                boolean directory = Files.isDirectory(item);
                Path parent = getTreeItem() == null || getTreeItem().getParent() == null
                        ? folder : getTreeItem().getParent().getValue();
                String name = parent == null ? item.getFileName().toString()
                        : parent.relativize(item).toString().replace('\\', '/');
                Label nameLabel = label(name, "files-tree-name");
                nameLabel.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
                nameLabel.setMaxWidth(Double.MAX_VALUE);
                HBox.setHgrow(nameLabel, Priority.ALWAYS);
                HBox graphic = row(7, FileKindIcon.forPath(item, directory,
                        getTreeItem() != null && getTreeItem().isExpanded()), nameLabel);
                setTooltip(new Tooltip(item.toString()));
                getStyleClass().removeAll("files-tree-changed", "files-tree-untracked", "files-tree-added", "files-tree-deleted");
                String relative = folder.relativize(item).toString().replace('\\', '/');
                GitService.Change change = byPath.get(relative);
                if (directory && change == null) {
                    change = byPath.entrySet().stream().filter(entry -> entry.getKey().startsWith(relative + "/"))
                            .map(Map.Entry::getValue).findFirst().orElse(null);
                }
                if (change != null) {
                    getStyleClass().add(GitFolderSelection.statusClass(change));
                    Label badge = label(directory ? "●" : GitFolderSelection.badge(change), gitBadgeClass(change));
                    graphic.getChildren().add(badge);
                }
                graphic.prefWidthProperty().bind(view.widthProperty().subtract(62));
                setText(null);
                setGraphic(graphic);
            }
        });
        explorer.getSelectionModel().selectedItemProperty().addListener((obs, old, item) -> {
            if (item != null && item.getValue() != null && Files.isRegularFile(item.getValue())) {
                openFile(folder.relativize(item.getValue()).toString().replace('\\', '/'));
            }
        });
        VBox.setVgrow(explorer, Priority.ALWAYS);
        sidebar.getChildren().add(explorer);
        return sidebar;
    }

    Node fileChangeRow(Path folder, Path gitRoot, GitService.Change change) {
        String path = GitFolderSelection.workspacePath(folder, gitRoot, change.path());
        String name = path.substring(path.lastIndexOf('/') + 1);
        String parent = path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : "";
        String status = GitFolderSelection.badge(change);
        Label filename = label(name, "files-change-name");
        filename.getStyleClass().add(GitFolderSelection.statusClass(change));
        filename.setWrapText(false);
        filename.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        HBox.setHgrow(filename, Priority.ALWAYS);
        Label parentLabel = label(parent, "files-change-parent");
        parentLabel.setWrapText(false);
        parentLabel.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        parentLabel.setMaxWidth(74);
        Label marker = label(status, gitBadgeClass(change));
        HBox content = row(8, FileKindIcon.forPath(Path.of(path), false, false), filename, parentLabel, marker);
        Button button = button("", "files-change-button", () -> openFile(path, !isNewFile(change)));
        button.setGraphic(content);
        button.setMaxWidth(Double.MAX_VALUE);
        button.setTooltip(new Tooltip(path));
        if (path.equals(selectedFile.replace('\\', '/'))) button.getStyleClass().add("selected");
        if (status.equals("D")) marker.getStyleClass().add("files-deleted");
        return button;
    }

    private static boolean isNewFile(GitService.Change change) {
        return change.untracked() || change.status().indexOf('A') >= 0;
    }

    private String gitBadgeClass(GitService.Change change) {
        return switch (GitFolderSelection.statusClass(change)) {
            case "files-tree-untracked" -> "files-tree-badge-new";
            case "files-tree-added" -> "files-tree-badge-added";
            case "files-tree-deleted" -> "files-tree-badge-deleted";
            default -> "files-tree-badge";
        };
    }


    void openFile(String path) {
        openFile(path, false);
    }

    private void openFile(String path, boolean showDiff) {
        if (activeEditor != null) {
            if (data.fileAutoSave && activeEditor.document().dirty()) activeEditor.saveNow();
            activeEditor.cancelPendingSave();
        }
        fileViewMode = showDiff ? "Diff" : "Código";
        if (showDiff) fileDiffMode = "Lado a lado";
        selectedFile = path;
        rememberFileFolders(path);
        openFiles.remove(path);
        openFiles.add(path);
        Project current = project();
        String key = current.id + ":" + path;
        ProjectFileEditor.Document old = fileDocuments.get(key);
        if (old != null && !old.dirty()) fileDocuments.remove(key);
        show("files");
    }

    void refreshFileView() {
        if (activeEditor != null && data.fileAutoSave && activeEditor.document().dirty()) activeEditor.saveNow();
        fileDocuments.entrySet().removeIf(entry -> !entry.getValue().dirty());
        show("files");
    }

    boolean canCloseWithFiles() {
        if (data.fileAutoSave) {
            for (ProjectFileEditor.Document document : fileDocuments.values()) {
                if (!document.dirty()) continue;
                try { document.save(); }
                catch (IOException error) {
                    alert("Salvar antes de sair", document.path() + ": " + error.getMessage());
                    return false;
                }
            }
            return true;
        }
        long dirty = fileDocuments.values().stream().filter(ProjectFileEditor.Document::dirty).count();
        return dirty == 0 || confirm("Alterações não salvas",
                "Há " + dirty + " arquivo(s) com alterações não salvas. Fechar o Maestro e descartar essas alterações?");
    }

    void closeFile(String path) {
        Project current = project();
        ProjectFileEditor.Document document = fileDocuments.get(current.id + ":" + path);
        if (document != null && document.dirty() && data.fileAutoSave && selectedFile.equals(path)
                && activeEditor != null) activeEditor.saveNow();
        if (document != null && document.dirty()
                && !confirm("Fechar arquivo", "Descartar as alterações não salvas de " + path + "?")) return;
        if (activeEditor != null && selectedFile.equals(path)) activeEditor.cancelPendingSave();
        fileDocuments.remove(current.id + ":" + path);
        openFiles.remove(path);
        if (selectedFile.equals(path)) {
            selectedFile = openFiles.isEmpty() ? "" : openFiles.getLast();
            fileViewMode = "Código";
        }
        show("files");
    }

    ProjectFileEditor.Document fileDocument(Project project, Path folder, String path) throws IOException {
        String key = project.id + ":" + path;
        ProjectFileEditor.Document document = fileDocuments.get(key);
        if (document == null) {
            document = projectFileEditor.open(folder, path);
            fileDocuments.put(key, document);
        }
        return document;
    }

    String findProjectFile(Path folder, String query) {
        if (query == null || query.isBlank()) return null;
        String wanted = query.toLowerCase(Locale.ROOT).trim();
        AtomicReference<Path> found = new AtomicReference<>();
        try {
            Files.walkFileTree(folder, java.util.Set.of(), 9, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                    return !dir.equals(folder) && excludedFileFolder(dir)
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (attributes.isRegularFile()
                            && file.getFileName().toString().toLowerCase(Locale.ROOT).contains(wanted)) {
                        found.set(file);
                        return FileVisitResult.TERMINATE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override public FileVisitResult visitFileFailed(Path file, IOException error) {
                    return FileVisitResult.CONTINUE;
                }
            });
            Path result = found.get();
            return result == null ? null : folder.relativize(result).toString().replace('\\', '/');
        } catch (IOException error) {
            alert("Buscar arquivo", error.getMessage());
            return null;
        }
    }

    boolean hasWorkingChange(GitService.Change change) {
        return change.untracked() || change.status().length() > 1 && change.status().charAt(1) != ' ';
    }

    void rememberFileFolders(String path) {
        String normalized = path.replace('\\', '/');
        int slash = normalized.indexOf('/');
        while (slash >= 0) {
            expandedFileFolders.add(normalized.substring(0, slash).replace('/', '\\'));
            slash = normalized.indexOf('/', slash + 1);
        }
    }

    void populateFileFolder(TreeItem<Path> item, Path folder, Map<String, GitService.Change> byPath) {
        if (!Files.isDirectory(item.getValue())) return;
        item.getChildren().clear();
        try (var stream = Files.list(item.getValue())) {
            stream.filter(path -> !excludedFileFolder(path))
                    .sorted(Comparator.comparing((Path p) -> !Files.isDirectory(p))
                            .thenComparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .limit(200).forEach(path -> {
                        Path displayPath = compactFileFolder(path);
                        TreeItem<Path> child = new TreeItem<>(displayPath);
                        if (Files.isDirectory(displayPath)) {
                            child.getChildren().add(new TreeItem<>());
                            child.expandedProperty().addListener((obs, old, expanded) -> {
                                String key = folder.relativize(displayPath).toString();
                                if (expanded) { expandedFileFolders.add(key); populateFileFolder(child, folder, byPath); }
                                else expandedFileFolders.remove(key);
                            });
                            if (expandedFileFolders.contains(folder.relativize(displayPath).toString())) child.setExpanded(true);
                        }
                        item.getChildren().add(child);
                    });
        } catch (IOException ignored) { }
    }

    Path compactFileFolder(Path path) {
        if (!Files.isDirectory(path) || !path.getFileName().toString().equalsIgnoreCase("src")) return path;
        Path current = path;
        for (int depth = 0; depth < 5; depth++) {
            try (var contents = Files.list(current)) {
                List<Path> children = contents.filter(child -> !excludedFileFolder(child)).limit(2).toList();
                if (children.size() != 1 || !Files.isDirectory(children.getFirst())) break;
                current = children.getFirst();
            } catch (IOException error) { break; }
        }
        return current;
    }

    boolean excludedFileFolder(Path path) {
        String name = path.getFileName().toString();
        return Files.isSymbolicLink(path) || name.equals(".git") || name.equals("target") || name.equals("node_modules")
                || name.equals(".next") || name.equals(".tools") || name.equals(".idea");
    }

    Node fileViewer(Project project, Path folder, GitService.Change change) {
        if (fileViewMode.equals("Diff")) return fileDiffViewer(project, folder, change);
        return fileCodeViewer(project, folder, change);
    }

    Node fileCodeViewer(Project project, Path folder, GitService.Change change) {
        BorderPane viewer = new BorderPane();
        viewer.getStyleClass().add("file-viewer");
        VBox top = new VBox(0, fileTabStrip());
        if (selectedFile.isBlank()) {
            viewer.setTop(top);
            viewer.setCenter(label("Escolha um arquivo no explorador para visualizar e editar.", "files-editor-empty"));
            return viewer;
        }

        Label pathLabel = label(selectedFile.replace("/", "  ›  "), "files-breadcrumb");
        pathLabel.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        pathLabel.setMaxWidth(490);
        pathLabel.setMinWidth(0);
        pathLabel.setWrapText(false);
        HBox.setHgrow(pathLabel, Priority.ALWAYS);
        HBox breadcrumb = row(5, pathLabel);
        breadcrumb.getStyleClass().add("files-breadcrumb-row");
        Button diffButton = button("Ver alterações", "outline-button files-action", () -> {
            fileViewMode = "Diff";
            fileDiffMode = isNewFile(change) ? "Unificado" : "Lado a lado";
            show("files");
        });
        diffButton.setDisable(change == null);
        breadcrumb.getChildren().add(diffButton);
        top.getChildren().add(breadcrumb);
        viewer.setTop(top);

        try {
            ProjectFileEditor.Document document = fileDocument(project, folder, selectedFile);
            Button saveButton = button("Salvar", "primary-button files-action", () -> {
                if (activeEditor != null) activeEditor.saveNow();
            });
            saveButton.setGraphic(UiIcons.icon("save", 15));
            saveButton.setDisable(!document.dirty());
            CheckBox autoSave = new CheckBox("Salvar automaticamente");
            autoSave.getStyleClass().add("files-autosave");
            autoSave.setSelected(data.fileAutoSave);
            autoSave.setTooltip(new Tooltip("Salva o arquivo após uma breve pausa na digitação"));
            autoSave.selectedProperty().addListener((ignored, before, after) -> {
                data.fileAutoSave = after;
                save();
                if (after) {
                    for (ProjectFileEditor.Document openDocument : fileDocuments.values()) {
                        if (!openDocument.dirty()) continue;
                        try { openDocument.save(); }
                        catch (IOException failure) { alert("Salvar arquivo", openDocument.path() + ": " + failure.getMessage()); }
                    }
                    if (activeEditor != null) activeEditor.refreshStatus();
                    updateFileTabs();
                }
            });
            var compact = viewer.widthProperty().lessThan(455);
            autoSave.textProperty().bind(Bindings.when(compact).then("").otherwise("Salvar automaticamente"));
            autoSave.setAccessibleText("Salvar automaticamente");
            saveButton.textProperty().bind(Bindings.when(compact).then("").otherwise("Salvar"));
            saveButton.setAccessibleText("Salvar arquivo");
            saveButton.setTooltip(new Tooltip("Salvar arquivo (Ctrl+S)"));
            breadcrumb.getChildren().addAll(autoSave, saveButton);
            Runnable update = () -> {
                        saveButton.setDisable(!document.dirty());
                        updateFileTabs();
                        if (fileBottomTab.equals("Problemas") && fileProblemView != null && activeEditor != null)
                            updateFileProblems(document, activeEditor);
                    };
            FileEditorPane editor = new FileEditorPane(document, () -> data.fileAutoSave,
                    message -> alert("Salvar arquivo", message), update, update);
            editor.setCodeFont(data.fileEditorFont);
            activeEditor = editor;
            viewer.setCenter(editor);
            viewer.setBottom(fileBottomPanel(project, document, editor));
        } catch (IOException error) {
            activeEditor = null;
            viewer.setCenter(label(error.getMessage(), "files-editor-empty"));
        }
        return viewer;
    }

    private record FileMarker(int line, String text) { }

    private List<FileMarker> fileMarkers(ProjectFileEditor.Document document) {
        List<FileMarker> markers = new ArrayList<>();
        String[] lines = document.text().split("\n", -1);
        for (int index = 0; index < Math.min(lines.length, 20_000) && markers.size() < 40; index++) {
            String upper = lines[index].toUpperCase(Locale.ROOT);
            if (!upper.contains("TODO") && !upper.contains("FIXME") && !upper.contains("HACK")) continue;
            String detail = lines[index].trim();
            markers.add(new FileMarker(index + 1, detail.length() > 145 ? detail.substring(0, 145) + "…" : detail));
        }
        return markers;
    }

    private void updateFileProblems(ProjectFileEditor.Document document, FileEditorPane editor) {
        if (fileProblemView == null) return;
        List<FileMarker> markers = fileMarkers(document);
        if (fileProblemsTabButton != null) fileProblemsTabButton.setText("Problemas (" + markers.size() + ")");
        fileProblemView.getChildren().clear();
        if (markers.isEmpty()) {
            fileProblemView.getChildren().add(label("Nenhum marcador TODO, FIXME ou HACK neste arquivo.", "files-problems-empty"));
            return;
        }
        for (FileMarker marker : markers) {
            Label detail = label(marker.text(), "files-problem-detail");
            detail.setTextOverrun(OverrunStyle.ELLIPSIS);
            detail.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(detail, Priority.ALWAYS);
            Label location = label(Path.of(document.path()).getFileName() + ":" + marker.line(), "files-problem-location");
            Button item = button("", "files-problem-row", () -> editor.goToLine(marker.line()));
            item.setGraphic(row(9, new Circle(3.5, Color.web("#e4b55d")), detail, location));
            item.setMaxWidth(Double.MAX_VALUE);
            fileProblemView.getChildren().add(item);
        }
    }

    private Node fileBottomPanel(Project project, ProjectFileEditor.Document document, FileEditorPane editor) {
        VBox panel = new VBox();
        panel.getStyleClass().add("files-bottom-panel");
        Button problems = button("Problemas", "files-bottom-tab", () -> {
            fileBottomTab = "Problemas";
            fileBottomVisible = true;
            show("files");
        });
        Button terminal = button("Terminal", "files-bottom-tab", () -> {
            fileBottomTab = "Terminal";
            fileBottomVisible = true;
            show("files");
        });
        if (fileBottomTab.equals("Problemas")) problems.getStyleClass().add("selected");
        else terminal.getStyleClass().add("selected");
        fileProblemsTabButton = problems;
        Button collapse = button(fileBottomVisible ? "⌄" : "⌃", "files-bottom-collapse", () -> {
            fileBottomVisible = !fileBottomVisible;
            show("files");
        });
        collapse.setTooltip(new Tooltip(fileBottomVisible ? "Ocultar painel" : "Mostrar painel"));
        HBox tabs = row(3, problems, terminal, grow(), collapse);
        tabs.getStyleClass().add("files-bottom-tabs");
        panel.getChildren().add(tabs);
        if (fileBottomVisible) {
            Node content;
            if (fileBottomTab.equals("Terminal")) {
                fileProblemView = null;
                content = fileInlineTerminal(project);
            } else {
                fileProblemView = new VBox(3);
                fileProblemView.getStyleClass().add("files-problems-content");
                updateFileProblems(document, editor);
                ScrollPane scroll = new ScrollPane(fileProblemView);
                scroll.setFitToWidth(true);
                scroll.getStyleClass().add("files-problems-scroll");
                content = scroll;
            }
            panel.getChildren().add(content);
            VBox.setVgrow(content, Priority.ALWAYS);
            panel.setPrefHeight(205);
        } else {
            fileProblemView = null;
        }
        HBox footer = row(9,
                button(fileBottomVisible ? "Ocultar painel" : "Mostrar painel", "files-panel-button", () -> {
                    fileBottomVisible = !fileBottomVisible;
                    show("files");
                }), grow(), editor.statusBar());
        footer.getStyleClass().add("files-lower-panel");
        panel.getChildren().add(footer);
        return panel;
    }

    private Node fileInlineTerminal(Project project) {
        TerminalSession session = selectedTerminal(project.id);
        if (session == null) {
            VBox empty = new VBox(9, label("Nenhum terminal aberto neste projeto.", "files-problems-empty"),
                    button("+ Abrir terminal", "outline-button", () -> startFileTerminal(project)));
            empty.getStyleClass().add("files-terminal-empty");
            return empty;
        }
        terminalViewSessionId = session.id();
        TextArea output = new TextArea(session.output());
        terminalOutputView = output;
        output.setEditable(false);
        output.setWrapText(false);
        output.getStyleClass().add("files-terminal-output");
        VBox.setVgrow(output, Priority.ALWAYS);
        terminalDirectoryView = label(session.currentDirectory(), "files-terminal-directory");
        terminalDirectoryView.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        terminalStatusView = label(session.busy() ? "Executando" : "Pronto", "files-terminal-directory");
        TextField command = field("", "Digite um comando e pressione Enter");
        terminalCommandView = command;
        terminalCommandView.setDisable(!session.running());
        terminalRunView = button("Executar ↵", "files-panel-button", () -> sendTerminalCommand(session, command));
        terminalRunView.setDisable(!session.running());
        command.setOnAction(event -> sendTerminalCommand(session, command));
        HBox input = row(7, label("❯", "terminal-prompt"), command, terminalRunView);
        HBox.setHgrow(command, Priority.ALWAYS);
        VBox terminal = new VBox(2, row(6, terminalDirectoryView, grow(), terminalStatusView), output, input);
        terminal.getStyleClass().add("files-inline-terminal");
        return terminal;
    }

    private void startFileTerminal(Project project) {
        int number = terminalNumbers.merge(project.id, 1, Integer::sum);
        try {
            TerminalSession session = new TerminalSession(project.id, "Terminal " + number,
                    Path.of(project.folder).toAbsolutePath().normalize(), this::terminalChanged);
            terminalsByProject.computeIfAbsent(project.id, ignored -> new ArrayList<>()).add(session);
            selectedTerminalByProject.put(project.id, session.id());
            show("files");
        } catch (IOException exception) {
            alert("Terminal", "Não foi possível abrir o terminal: " + exception.getMessage());
        }
    }

    Node fileTabStrip() {
        fileTabs = new HBox(0);
        fileTabs.getStyleClass().add("files-tabs");
        updateFileTabs();
        ScrollPane scroll = new ScrollPane(fileTabs);
        scroll.getStyleClass().add("files-tab-scroll");
        scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        scroll.setFitToHeight(true);
        scroll.setMinHeight(40);
        scroll.setMaxHeight(42);
        scroll.setMinWidth(0);
        HBox.setHgrow(scroll, Priority.ALWAYS);
        fileChatToggle = fileIconButton("message-circle", "Chat lateral", () -> {
            if (fileChatOpen) closeFileChat();
            else openFileChat(project());
        });
        fileChatToggle.getStyleClass().add("files-chat-toggle");
        updateFileChatToggle();
        HBox header = row(8, scroll, fileFontMenu(), fileChatToggle);
        header.getStyleClass().add("files-workspace-tabs");
        return header;
    }

    private MenuButton fileFontMenu() {
        if (fileEditorFonts == null) fileEditorFonts = EditorFonts.available();
        MenuButton menu = new MenuButton("Fonte");
        menu.getStyleClass().add("files-font-menu");
        menu.setAccessibleText("Fonte do código");
        menu.setTooltip(new Tooltip("Alterar fonte do editor e das diferenças Git"));
        ToggleGroup fonts = new ToggleGroup();
        addFontChoice(menu, fonts, "Padrão", "");
        for (String family : fileEditorFonts) addFontChoice(menu, fonts, family, family);
        if (fonts.getSelectedToggle() == null) fonts.selectToggle((RadioMenuItem) menu.getItems().getFirst());
        return menu;
    }

    private void addFontChoice(MenuButton menu, ToggleGroup fonts, String label, String family) {
        RadioMenuItem option = new RadioMenuItem(label);
        option.setToggleGroup(fonts);
        option.setSelected(family.equals(data.fileEditorFont));
        option.setOnAction(event -> {
            data.fileEditorFont = family;
            if (activeEditor != null) activeEditor.setCodeFont(family);
            if (fileDiffSurface != null) fileDiffSurface.setStyle(EditorFonts.style(family));
            save();
        });
        menu.getItems().add(option);
    }

    Button fileIconButton(String icon, String title, Runnable action) {
        Button button = button("", "files-icon-action", action);
        button.setGraphic(UiIcons.icon(icon, 16));
        button.setAccessibleText(title);
        button.setTooltip(new Tooltip(title));
        return button;
    }

    void updateFileTabs() {
        if (fileTabs == null) return;
        fileTabs.getChildren().clear();
        if (openFiles.isEmpty()) {
            fileTabs.getChildren().add(label("Nenhum arquivo aberto", "files-empty-tab"));
            return;
        }
        Project current = project();
        for (String path : List.copyOf(openFiles)) {
            ProjectFileEditor.Document document = fileDocuments.get(current.id + ":" + path);
            String name = Path.of(path).getFileName().toString();
            String title = name + (document != null && document.dirty() ? "  ●" : "");
            Button tab = button(title, "files-tab-name", () -> openFile(path));
            tab.setGraphic(FileKindIcon.forPath(Path.of(path), false, false));
            tab.setTooltip(new Tooltip(path));
            GitService.Change change = fileGitChanges.get(path.replace('\\', '/'));
            Label state = change == null ? null : label(GitFolderSelection.badge(change), gitBadgeClass(change));
            Button close = button("×", "files-tab-close", () -> closeFile(path));
            close.setTooltip(new Tooltip("Fechar " + name));
            HBox wrapper = state == null ? row(0, tab, close) : row(0, tab, state, close);
            wrapper.getStyleClass().add("files-tab-item");
            if (path.equals(selectedFile)) wrapper.getStyleClass().add("selected");
            fileTabs.getChildren().add(wrapper);
        }
    }

    Node fileDiffViewer(Project project, Path folder, GitService.Change change) {
        BorderPane viewer = new BorderPane();
        viewer.getStyleClass().add("file-viewer");
        activeEditor = null;
        VBox top = new VBox(0, fileTabStrip());

        String content = "";
        DiffParser.Result diff;
        boolean source = change == null;
        if (selectedFile.isBlank()) {
            diff = diffParser.source("Selecione um arquivo à esquerda para abrir.");
        } else if (change != null) {
            content = gitService.fullDiff(fileGitRoot, change);
            diff = change.untracked() ? diffParser.addedSource(content) : diffParser.parse(content);
        } else {
            Path file = folder.resolve(selectedFile).normalize();
            if (!file.startsWith(folder) || !Files.isRegularFile(file)) content = "Arquivo indisponível.";
            else try {
                if (Files.size(file) > 2_000_000) content = "Arquivo grande demais para a prévia.";
                else content = Files.readString(file, StandardCharsets.UTF_8);
            } catch (IOException e) { content = "Não foi possível ler este arquivo: " + e.getMessage(); }
            diff = diffParser.source(content);
        }
        FlowPane toolbar = new FlowPane(7, 5);
        toolbar.getStyleClass().add("files-toolbar");
        Label pathLabel = label(selectedFile.isBlank() ? "Arquivos do projeto" : selectedFile, "files-path");
        pathLabel.setWrapText(false);
        pathLabel.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        pathLabel.maxWidthProperty().bind(Bindings.min(350, viewer.widthProperty().subtract(24)));
        pathLabel.setTooltip(new Tooltip(selectedFile));
        toolbar.getChildren().add(pathLabel);
        boolean editable = !selectedFile.isBlank() && Files.isRegularFile(folder.resolve(selectedFile));
        Button edit = new Button("Editar arquivo", UiIcons.icon("pencil", 15));
        edit.getStyleClass().add("files-mode-button");
        IntConsumer editLine = line -> {
            if (source || isNewFile(change)) {
                fileViewMode = "Código";
                show("files");
                if (activeEditor != null) activeEditor.goToLine(line);
            } else {
                editFileInDiff(project, folder, viewer, toolbar, edit, diff, line);
            }
        };
        if (editable) {
            edit.setOnAction(event -> editLine.accept(1));
            toolbar.getChildren().add(edit);
        }
        if (!source) {
            Label counts = label("+" + diff.added() + "  −" + diff.removed(), "files-diff-count");
            counts.setWrapText(false);
            toolbar.getChildren().add(counts);
        }
        Button unified = button("Unificado", "files-mode-button", () -> { fileDiffMode = "Unificado"; show("files"); });
        Button split = button("Lado a lado", "files-mode-button", () -> { fileDiffMode = "Lado a lado"; show("files"); });
        if (fileDiffMode.equals("Unificado")) unified.getStyleClass().add("selected");
        else split.getStyleClass().add("selected");
        toolbar.getChildren().addAll(unified, split);
        if (change != null) {
            if (!isNewFile(change)) {
                toolbar.getChildren().add(button("Reverter", "outline-button files-action", () -> {
                    String documentKey = project.id + ":" + selectedFile;
                    ProjectFileEditor.Document pending = fileDocuments.get(documentKey);
                    if (pending != null && pending.dirty()) {
                        alert("Reverter alteração", "Salve ou feche as alterações não salvas antes de reverter este arquivo.");
                        return;
                    }
                    if (!confirm("Reverter alteração", "Descartar todas as alterações de " + change.path() + "?")) return;
                    String result = gitService.discard(fileGitRoot, change);
                    if (!result.isBlank()) alert("Git", result);
                    fileDocuments.remove(documentKey);
                    show("files");
                }));
            }
            toolbar.getChildren().add(button("Pedir ajuste", "outline-button files-action",
                    () -> draftFileAdjustment(project, change.path())));
            toolbar.getChildren().add(button(change.staged() ? "Retirar" : "Preparar", "primary-button files-action", () -> {
                ProjectFileEditor.Document pending = fileDocuments.get(project.id + ":" + selectedFile);
                if (pending != null && pending.dirty()) {
                    alert("Preparar alteração", "Salve as alterações de " + pending.path() + " antes de preparar ou retirar o arquivo.");
                    return;
                }
                String result = change.staged() ? gitService.unstage(fileGitRoot, change) : gitService.stage(fileGitRoot, change);
                if (!result.isBlank()) alert("Git", result);
                show("files");
            }));
        }
        top.getChildren().add(toolbar);
        viewer.setTop(top);
        fileDiffSurface = fileDiffList(diff, editable ? editLine : null);
        fileDiffSurface.setStyle(EditorFonts.style(data.fileEditorFont));
        viewer.setCenter(fileDiffSurface);
        String extension = selectedFile.contains(".") ? selectedFile.substring(selectedFile.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT) : "Texto";
        Label status = label(extension + "    UTF-8    " + diff.hunks() + " trecho(s) alterado(s)"
                + (diff.truncated() ? "    Prévia limitada a 1.000 linhas" : ""), "files-status");
        status.setWrapText(false);
        viewer.setBottom(status);
        return viewer;
    }

    private void editFileInDiff(Project project, Path folder, BorderPane viewer, FlowPane toolbar,
                                Button edit, DiffParser.Result diff, int line) {
        fileDocuments.computeIfPresent(project.id + ":" + selectedFile,
                (key, document) -> document.dirty() ? document : null);
        ProjectFileEditor.Document document;
        try {
            document = fileDocument(project, folder, selectedFile);
        } catch (IOException error) {
            alert("Editar arquivo", error.getMessage());
            return;
        }

        Button saveButton = new Button("Salvar", UiIcons.icon("save", 15));
        saveButton.getStyleClass().addAll("primary-button", "files-action");
        saveButton.setTooltip(new Tooltip("Salvar arquivo (Ctrl+S)"));
        Runnable update = () -> {
            saveButton.setDisable(!document.dirty());
            updateFileTabs();
        };
        FileEditorPane editor = new FileEditorPane(document, () -> data.fileAutoSave,
                message -> alert("Salvar arquivo", message), update, update);
        editor.setCodeFont(data.fileEditorFont);
        editor.setMiniMapVisible(false);
        saveButton.setOnAction(event -> editor.saveNow());
        activeEditor = editor;
        update.run();

        List<DiffParser.Line> oldLines = diff.lines().stream().filter(row -> row.oldNumber() > 0).toList();
        ScrollBar previousScroll = new ScrollBar();
        ListView<DiffParser.Line> previous = fileSingleDiffList(oldLines, true, null, previousScroll);
        previous.setPlaceholder(label("Versão anterior sem prévia textual.", "files-editor-empty"));
        fileDiffSurface = fileScrollableDiff(previous, oldLines, previousScroll, 1, 1);
        fileDiffSurface.setStyle(EditorFonts.style(data.fileEditorFont));
        BorderPane before = fileDiffEditColumn("Versão anterior", fileDiffSurface);
        before.getStyleClass().add("files-diff-previous");
        BorderPane current = fileDiffEditColumn("Arquivo atual", editor);
        SplitPane columns = new SplitPane(before, current);
        columns.getStyleClass().add("files-diff-editor");
        columns.setDividerPositions(0.5);
        viewer.setCenter(columns);
        viewer.setBottom(editor.statusBar());

        edit.setText("Voltar à comparação");
        edit.setGraphic(null);
        edit.setOnAction(event -> show("files"));
        toolbar.getChildren().add(toolbar.getChildren().indexOf(edit) + 1, saveButton);
        int previousRow = 0;
        for (DiffParser.SideLine row : diffParser.sideBySide(diff.lines())) {
            if (row.right() != null && row.right().newNumber() >= line) break;
            if (row.left() != null && row.left().oldNumber() > 0) previousRow++;
        }
        if (!oldLines.isEmpty()) previous.scrollTo(Math.min(previousRow, oldLines.size() - 1));
        editor.goToLine(line);
    }

    private BorderPane fileDiffEditColumn(String title, Region content) {
        BorderPane column = new BorderPane(content);
        Label heading = label(title, "files-diff-editor-heading");
        heading.setWrapText(false);
        heading.setMaxWidth(Double.MAX_VALUE);
        column.setTop(heading);
        column.setMinSize(0, 0);
        return column;
    }

    private void draftFileAdjustment(Project project, String path) {
        ChatThread chat = project.activeChat();
        boolean hasRecipient = chat.isPrivate() ? project.agent(chat.privateAgentId) != null
                : project.defaultAgent() != null;
        if (!chat.isCodex() && !hasRecipient) {
            chat = project.chats.stream().filter(ChatThread::isCodex).findFirst()
                    .orElseGet(() -> promptCodexChat(project));
            if (chat == null) return;
        }
        String key = project.id + ":" + chat.id;
        String instruction = "Revise e ajuste o arquivo " + path + ": ";
        drafts.merge(key, instruction, (draft, request) -> draft.isBlank() ? request : draft + "\n\n" + request);
        selectChat(project, chat);
    }

    private Region fileDiffList(DiffParser.Result diff, IntConsumer editLine) {
        ScrollBar horizontal = new ScrollBar();
        if (fileDiffMode.equals("Lado a lado")) {
            ListView<DiffParser.SideLine> list = new ListView<>(FXCollections.observableArrayList(diffParser.sideBySide(diff.lines())));
            list.getStyleClass().add("files-diff-list");
            list.setFixedCellSize(23);
            NumberBinding columnWidth = fileDiffColumnWidth(list, 2);
            list.setCellFactory(view -> new ListCell<>() {
                @Override protected void updateItem(DiffParser.SideLine item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(null);
                    if (empty || item == null) setGraphic(null);
                    else {
                        HBox left = fileDiffHalf(item.left(), false, horizontal);
                        HBox right = fileDiffHalf(item.right(), false, horizontal);
                        left.getStyleClass().add("files-diff-left");
                        left.prefWidthProperty().bind(columnWidth);
                        right.prefWidthProperty().bind(columnWidth);
                        fileDiffEditOnDoubleClick(right, item.right(), editLine);
                        setGraphic(row(0, left, right));
                    }
                    getStyleClass().removeAll("files-row-add", "files-row-remove", "files-row-hunk");
                }
            });
            return fileScrollableDiff(list, diff.lines(), horizontal, 2, 2);
        }
        var list = fileSingleDiffList(diff.lines(), false, editLine, horizontal);
        return fileScrollableDiff(list, diff.lines(), horizontal, 1, 2);
    }

    private ListView<DiffParser.Line> fileSingleDiffList(List<DiffParser.Line> lines, boolean previousVersion,
                                                         IntConsumer editLine, ScrollBar horizontal) {
        ListView<DiffParser.Line> list = new ListView<>(FXCollections.observableArrayList(lines));
        list.getStyleClass().add("files-diff-list");
        list.setFixedCellSize(23);
        NumberBinding columnWidth = fileDiffColumnWidth(list, 1);
        list.setCellFactory(view -> new ListCell<>() {
            @Override protected void updateItem(DiffParser.Line item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().removeAll("files-row-add", "files-row-remove", "files-row-hunk", "files-row-section");
                if (empty || item == null) { setGraphic(null); setTooltip(null); return; }
                HBox line = fileDiffHalf(item, previousVersion, horizontal);
                line.prefWidthProperty().bind(columnWidth);
                fileDiffEditOnDoubleClick(line, item, editLine);
                setGraphic(line);
                if (item.kind() == '+') getStyleClass().add("files-row-add");
                else if (item.kind() == '-') getStyleClass().add("files-row-remove");
                else if (item.kind() == 'h') getStyleClass().add("files-row-hunk");
                else if (item.kind() == 's') getStyleClass().add("files-row-section");
                setTooltip(item.text().length() > 240 ? new Tooltip(item.text().substring(0, Math.min(1000, item.text().length()))) : null);
            }
        });
        return list;
    }

    private NumberBinding fileDiffColumnWidth(ListView<?> list, int columns) {
        return Bindings.max(0, list.widthProperty().subtract(DIFF_LIST_SCROLLBAR_SPACE).divide(columns));
    }

    private Region fileScrollableDiff(ListView<?> list, List<DiffParser.Line> lines, ScrollBar horizontal,
                                      int columns, int lineNumbers) {
        // Match the rendered font even before a long line enters the virtualized list viewport.
        Text measurement = new Text();
        measurement.getStyleClass().add("files-code-token");
        HBox probe = new HBox(measurement);
        probe.getStyleClass().add("files-code");
        probe.setManaged(false);
        probe.setVisible(false);
        DoubleBinding longestLine = Bindings.createDoubleBinding(() -> {
            double width = 0;
            for (DiffParser.Line line : lines) {
                measurement.setText(line.text());
                width = Math.max(width, measurement.getLayoutBounds().getWidth());
            }
            return Math.ceil(width) + probe.getInsets().getLeft() + probe.getInsets().getRight();
        }, measurement.fontProperty(), probe.insetsProperty());
        NumberBinding viewport = Bindings.max(0, fileDiffColumnWidth(list, columns)
                .subtract(lineNumbers * DIFF_LINE_NUMBER_WIDTH + (columns - 1)));
        horizontal.setAccessibleText("Rolagem horizontal do comparador");
        horizontal.getStyleClass().add("files-diff-horizontal");
        horizontal.setUnitIncrement(32);
        horizontal.maxProperty().bind(Bindings.max(0, longestLine.subtract(viewport)));
        horizontal.blockIncrementProperty().bind(viewport.multiply(0.9));
        horizontal.visibleAmountProperty().bind(horizontal.maxProperty().multiply(viewport)
                .divide(Bindings.max(1, longestLine)));
        horizontal.visibleProperty().bind(horizontal.maxProperty().greaterThan(0));
        horizontal.managedProperty().bind(horizontal.visibleProperty());
        horizontal.maxProperty().addListener((ignored, before, after) -> {
            if (horizontal.getValue() > after.doubleValue()) horizontal.setValue(after.doubleValue());
        });
        list.addEventFilter(ScrollEvent.SCROLL, event -> {
            double delta = event.getDeltaX();
            if (event.isShiftDown() && delta == 0) delta = event.getDeltaY();
            if (horizontal.isVisible() && delta != 0
                    && (event.isShiftDown() || Math.abs(delta) > Math.abs(event.getDeltaY()))) {
                horizontal.setValue(Math.clamp(horizontal.getValue() - delta, 0, horizontal.getMax()));
                event.consume();
            }
        });
        list.setMinSize(0, 0);
        VBox.setVgrow(list, Priority.ALWAYS);
        VBox surface = new VBox(list, horizontal, probe);
        surface.setMinSize(0, 0);
        return surface;
    }

    private void fileDiffEditOnDoubleClick(Node row, DiffParser.Line line, IntConsumer editLine) {
        if (editLine == null || line == null || line.newNumber() == 0 || line.kind() == 'm') return;
        row.setOnMouseClicked(event -> {
            if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2) {
                event.consume();
                editLine.accept(line.newNumber());
            }
        });
    }

    private HBox fileDiffHalf(DiffParser.Line line, boolean previousVersion, ScrollBar horizontal) {
        String text = line == null ? "" : line.text();
        Label oldNumber = label(line == null || line.oldNumber() == 0 ? "" : Integer.toString(line.oldNumber()), "files-line-number");
        Label newNumber = label(line == null || line.newNumber() == 0 ? "" : Integer.toString(line.newNumber()), "files-line-number");
        oldNumber.setWrapText(false);
        newNumber.setWrapText(false);
        HBox code = new HBox();
        code.getStyleClass().add("files-code");
        code.setAlignment(Pos.CENTER_LEFT);
        TextFlow tokens = new TextFlow();
        if (text.length() > DIFF_SYNTAX_LIMIT
                || (line != null && (line.kind() == 'h' || line.kind() == 's' || line.kind() == 'm'))) {
            Text plain = new Text(text);
            plain.getStyleClass().addAll("files-code-token", "code-plain");
            tokens.getChildren().add(plain);
        } else {
            for (CodeHighlighting.Segment segment : CodeHighlighting.segments(text)) {
                Text token = new Text(segment.text());
                token.getStyleClass().addAll("files-code-token", segment.style().isEmpty() ? "code-plain" : segment.style());
                tokens.getChildren().add(token);
            }
        }
        Group scrollingCode = new Group(tokens);
        scrollingCode.translateXProperty().bind(horizontal.valueProperty().negate());
        code.getChildren().add(scrollingCode);
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(code.widthProperty());
        clip.heightProperty().bind(code.heightProperty());
        code.setClip(clip);
        code.setMinWidth(0);
        code.setPrefWidth(0);
        code.setMaxWidth(Double.MAX_VALUE);
        HBox half = previousVersion ? row(0, oldNumber, code) : row(0, oldNumber, newNumber, code);
        HBox.setHgrow(code, Priority.ALWAYS);
        HBox.setHgrow(half, Priority.ALWAYS);
        half.setMinWidth(0);
        half.maxWidthProperty().bind(half.prefWidthProperty());
        if (line != null && line.kind() == '+') half.getStyleClass().add("files-row-add");
        if (line != null && line.kind() == '-') half.getStyleClass().add("files-row-remove");
        if (line != null && line.kind() == 'h') half.getStyleClass().add("files-row-hunk");
        return half;
    }

}
