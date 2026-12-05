package br.com.agenteslocal;

import br.com.agenteslocal.window.ModalStyle;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.Approval;
import br.com.agenteslocal.model.WorkspaceData.ChatMessage;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.model.WorkspaceData.Task;
import br.com.agenteslocal.terminal.TerminalSession;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.geometry.Rectangle2D;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/** Project list, overview, and project configuration interface. */
abstract class ProjectsScreen extends AgentManagerShell {
    Node projects() {
        VBox page = page();
        ImageView banner = new ImageView(new Image(getClass().getResource("/brand/logo-principal.png").toExternalForm()));
        banner.setViewport(new Rectangle2D(250, 247, 830, 215));
        banner.setFitWidth(580);
        banner.setPreserveRatio(true);
        HBox brandBanner = row(0, banner);
        brandBanner.getStyleClass().add("maestro-banner");
        page.getChildren().add(brandBanner);
        HBox header = row(16, heading("Projetos", "Selecione uma pasta de trabalho e reúna agentes, conversas e arquivos."),
                grow(), button("+ Novo projeto", "primary-button", () -> editProject(null)));
        page.getChildren().add(header);
        if (data.projects.isEmpty()) {
            VBox empty = card();
            empty.getStyleClass().add("empty-large");
            empty.getChildren().addAll(label("Seu espaço de trabalho começa aqui", "section-title"),
                    label("Crie um projeto e escolha a pasta onde os agentes vão trabalhar.", "muted"),
                    button("Criar primeiro projeto", "primary-button", () -> editProject(null)));
            page.getChildren().add(empty);
        } else {
            FlowPane grid = new FlowPane(16, 16);
            for (Project project : data.projects) {
                VBox card = card();
                card.setPrefWidth(350);
                card.setMinHeight(190);
                card.getChildren().addAll(label(project.name, "card-title"),
                        label(project.description.isBlank() ? "Sem descrição" : project.description, "muted"),
                        label(project.folder.isBlank() ? "Pasta ainda não vinculada" : project.folder, "tiny-muted"),
                        conversationActivity(project, null, false),
                        growV(), row(8, badge(project.agents.size() + " agentes"),
                                badge(project.tasks.size() + " tarefas"), grow(),
                                button("Excluir", "danger-button", () -> deleteProject(project)),
                                button("Abrir", "outline-button", () -> {
                                    data.activeProjectId = project.id;
                                    save();
                                    show("overview");
                                })));
                grid.getChildren().add(card);
            }
            page.getChildren().add(grid);
        }
        return scroll(page);
    }

    void editProject(Project existing) {
        if (existing != null && existing.agents.stream().anyMatch(agent -> !agent.status.equals("disponível"))) {
            alert("Projeto em uso", "Aguarde os agentes terminarem antes de alterar a pasta do projeto.");
            return;
        }
        Dialog<ButtonType> dialog = dialog(existing == null ? "Novo projeto" : "Editar projeto");
        TextField name = field(existing == null ? "" : existing.name, "Nome do projeto");
        TextArea description = area(existing == null ? "" : existing.description, "Objetivo do projeto", 3);
        TextField folder = field(existing == null ? "" : existing.folder, "Pasta no computador");
        Button browse = button("Escolher pasta", "outline-button", () -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle("Selecione a pasta do projeto");
            java.io.File selected = chooser.showDialog(stage);
            if (selected != null) folder.setText(selected.getAbsolutePath());
        });
        VBox form = new VBox(12, label("Nome", "field-label"), name,
                label("Descrição", "field-label"), description,
                label("Pasta de trabalho", "field-label"), folder, browse);
        if (existing != null) form.getChildren().add(button("Excluir projeto", "danger-button", () -> {
            dialog.close();
            Platform.runLater(() -> deleteProject(existing));
        }));
        form.setPadding(new Insets(8));
        dialog.getDialogPane().setContent(form);
        dialog.showAndWait().ifPresent(result -> {
            if (result.getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
            if (name.getText().isBlank()) { alert("Projeto", "Informe um nome para o projeto."); return; }
            String path = folder.getText().trim();
            if (!path.isBlank() && !Files.isDirectory(Path.of(path))) {
                alert("Pasta inválida", "Selecione uma pasta que existe no computador.");
                return;
            }
            if (existing == null) {
                Project created = Project.create(name.getText(), description.getText(), path);
                data.projects.add(created);
                data.activeProjectId = created.id;
            } else {
                if (!existing.folder.equals(path)) {
                    existing.gitFolder = "";
                    existing.agents.forEach(agent -> {
                        agent.sessionId = "";
                        agent.chatSessions.clear();
                    });
                }
                existing.name = name.getText().trim();
                existing.description = description.getText().trim();
                existing.folder = path;
            }
            save();
            show("overview");
        });
    }

    void deleteProject(Project project) {
        if (!data.projects.contains(project)) return;
        if (projectDeletionBlocked(project)) {
            alert("Projeto em uso", "Interrompa ou conclua as tarefas e a indexação antes de excluir o projeto.");
            return;
        }
        Dialog<ButtonType> confirmation = new Dialog<>();
        confirmation.setTitle("Excluir projeto");
        confirmation.initOwner(stage);
        ButtonType delete = new ButtonType("Excluir projeto", ButtonBar.ButtonData.OK_DONE);
        confirmation.getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, delete);
        ModalStyle.apply(confirmation);
        confirmation.getDialogPane().setPrefWidth(500);
        Label details = label("Serão removidos os agentes, conversas, tarefas, quadros e as cópias de anexos "
                + "e da base de conhecimento guardadas pelo Maestro. A pasta de trabalho vinculada e seus "
                + "arquivos originais não serão apagados. Backups já exportados não serão alterados.", "muted");
        details.setWrapText(true);
        confirmation.getDialogPane().setContent(new VBox(12,
                label("Excluir “" + project.name + "”?", "section-title"), details));
        ((Button) confirmation.getDialogPane().lookupButton(delete)).getStyleClass().add("danger-button");
        if (confirmation.showAndWait().orElse(ButtonType.CANCEL) != delete) return;
        if (projectDeletionBlocked(project)) {
            alert("Projeto em uso", "Uma tarefa começou enquanto a confirmação estava aberta. "
                    + "Interrompa ou conclua a tarefa antes de excluir o projeto.");
            return;
        }

        int index = data.projects.indexOf(project);
        String previousActive = data.activeProjectId;
        data.projects.remove(index);
        if (project.id.equals(previousActive))
            data.activeProjectId = data.projects.isEmpty() ? "" : data.projects.getFirst().id;
        try {
            repository.save(data);
        } catch (IOException error) {
            data.projects.add(index, project);
            data.activeProjectId = previousActive;
            alert("Excluir projeto", "Não foi possível salvar a exclusão: " + error.getMessage());
            return;
        }

        List<TerminalSession> sessions = terminalsByProject.remove(project.id);
        if (sessions != null) sessions.forEach(TerminalSession::close);
        selectedTerminalByProject.remove(project.id);
        terminalNumbers.remove(project.id);
        String prefix = project.id + ":";
        drafts.keySet().removeIf(key -> key.startsWith(prefix));
        replyDrafts.keySet().removeIf(key -> key.startsWith(prefix));
        quoteDrafts.keySet().removeIf(key -> key.startsWith(prefix));
        annotationDrafts.keySet().removeIf(key -> key.startsWith(prefix));
        pendingAttachments.keySet().removeIf(key -> key.startsWith(prefix));
        if (boardWorkspaceView != null && boardWorkspaceView.project() == project) boardWorkspaceView = null;
        if (filesProjectId.equals(project.id)) {
            filesProjectId = "";
            selectedFile = "";
            openFiles.clear();
            expandedFileFolders.clear();
        }
        selectedAgentId = "";
        show("projects");
        if (miniPlayer != null && miniPlayer.isShowing()) miniPlayer.refresh();
        try {
            repository.deleteProjectData(project.id);
        } catch (IOException error) {
            alert("Projeto removido", "O projeto saiu do Maestro, mas não foi possível apagar todas as cópias "
                    + "internas dos arquivos: " + error.getMessage());
        }
    }

    boolean projectDeletionBlocked(Project project) {
        return project.agents.stream().anyMatch(agent -> !"disponível".equals(agent.status))
                || project.tasks.stream().anyMatch(task -> taskRuns.containsKey(task.id))
                || knowledgeJobs.getOrDefault(project.id, 0) > 0;
    }

    Node overview() {
        Project project = project();
        VBox page = page();
        HBox header = row(14, heading(project.name,
                project.description.isBlank() ? "Acompanhe tudo o que acontece neste projeto." : project.description),
                grow(), button("Excluir projeto", "danger-button", () -> deleteProject(project)),
                button("Configurações", "outline-button", () -> editProject(project)),
                button("Abrir chat", "primary-button", () -> show("chat")));
        page.getChildren().add(header);

        long active = project.agents.stream().filter(a -> !a.status.equals("disponível")).count();
        long open = project.tasks.stream().filter(t -> !t.status.equals("Concluída") && !t.status.equals("Cancelada")).count();
        long pending = project.approvals.stream().filter(a -> a.status.equals("Pendente")).count();
        HBox metrics = row(16,
                metric("Agentes", String.valueOf(project.agents.size()), active + " ativos agora", "green"),
                metric("Tarefas abertas", String.valueOf(open), "no projeto", ""),
                metric("Aprovações pendentes", String.valueOf(pending), pending > 0 ? "Aguardando você" : "Tudo em dia", "amber"),
                metric("Conhecimento", String.valueOf(project.knowledge.size()), "arquivos indexados", ""));
        page.getChildren().add(metrics);

        HBox columns = row(18);
        VBox left = new VBox(18);
        VBox right = new VBox(18);
        HBox.setHgrow(left, Priority.ALWAYS);
        HBox.setHgrow(right, Priority.ALWAYS);
        left.setMinWidth(400);
        right.setMinWidth(340);
        columns.getChildren().addAll(left, right);

        VBox taskCard = card();
        taskCard.getChildren().add(row(8, label("Tarefas", "section-title"), grow(),
                link("Ver todas", () -> show("tasks"))));
        if (project.tasks.isEmpty()) taskCard.getChildren().add(emptyText("Nenhuma tarefa ainda. Envie uma mensagem no chat."));
        project.tasks.stream().sorted(Comparator.comparing((Task t) -> t.createdAt).reversed()).limit(5)
                .forEach(t -> taskCard.getChildren().add(taskRow(project, t)));
        left.getChildren().add(taskCard);

        VBox activity = card();
        activity.setMinHeight(260);
        activity.getChildren().add(label("Atividade recente", "section-title"));
        if (project.allMessages().isEmpty()) activity.getChildren().add(emptyText("As ações dos agentes aparecerão aqui."));
        project.allMessages().stream().sorted(Comparator.comparing((ChatMessage m) -> m.time).reversed()).limit(6)
                .forEach(m -> activity.getChildren().add(activityRow(m, 92)));
        left.getChildren().add(activity);

        VBox approvalCard = card();
        approvalCard.getChildren().add(label("Pedidos de aprovação", "section-title amber-text"));
        List<Approval> approvals = project.approvals.stream().filter(a -> a.status.equals("Pendente")).toList();
        if (approvals.isEmpty()) approvalCard.getChildren().add(emptyText("Nenhuma aprovação pendente."));
        approvals.stream().limit(2).forEach(a -> approvalCard.getChildren().add(approvalInline(project, a)));
        right.getChildren().add(approvalCard);

        VBox agentCard = card();
        agentCard.getChildren().add(row(8, label("Agentes do projeto", "section-title"), grow(),
                link("+ Adicionar", () -> editAgent(null))));
        project.agents.stream().limit(6).forEach(agent -> agentCard.getChildren().add(row(12,
                avatar(agent), new VBox(2, label(agent.name, "row-title"), label(agent.role, "tiny-muted")),
                grow(), label(agent.status, agent.status.equals("disponível") ? "muted" : "green-text"))));
        right.getChildren().add(agentCard);

        VBox integrationCard = card();
        integrationCard.getChildren().addAll(label("Integrações ativas", "section-title"),
                row(8, badge("Terminal"), badge("Sistema de arquivos"), badge("Git"),
                        badge(project.mcps.stream().filter(m -> m.enabled).count() + " MCPs")));
        right.getChildren().add(integrationCard);
        page.getChildren().add(columns);
        return scroll(page);
    }

    Node taskRow(Project project, Task task) {
        Agent agent = project.agent(task.agentId);
        HBox row = row(12, agent == null ? dot("#888888") : smallAvatar(agent, 12),
                label(shorten(task.title, 55), "row-title"), grow(),
                label(agent == null ? "—" : agent.name, "tiny-muted"),
                badge(task.status));
        row.getStyleClass().add("list-row");
        return row;
    }

    HBox activityRow(ChatMessage message, int maxLength) {
        Label time = label(message.time.length() >= 16 ? message.time.substring(11) : message.time, "tiny-muted");
        time.setMinWidth(40);
        time.setMaxWidth(40);
        time.setWrapText(false);
        Label summary = label(shorten(message.sender + " · " + message.text, maxLength), "activity-text");
        summary.setMinWidth(0);
        HBox.setHgrow(summary, Priority.ALWAYS);
        return row(10, time, summary);
    }

    Node approvalInline(Project project, Approval approval) {
        VBox box = new VBox(9);
        box.getStyleClass().add("approval-inline");
        if ("question".equals(approval.kind)) {
            box.getStyleClass().add("question-inline");
            box.getChildren().addAll(label(approval.title, "row-title"),
                    label("O agente precisa da sua resposta para continuar.", "muted"),
                    button("Responder", "primary-button", () -> show("tasks")));
            return box;
        }
        box.getChildren().addAll(label(approval.title, "row-title"),
                label(approval.detail, "muted"), row(8,
                        button("Aprovar", "primary-button", () -> approve(project, approval)),
                        button("Negar", "outline-button", () -> reject(project, approval))));
        return box;
    }

    VBox metric(String title, String value, String subtitle, String tint) {
        VBox box = card();
        box.getStyleClass().add("metric-card");
        HBox.setHgrow(box, Priority.ALWAYS);
        box.setMaxWidth(Double.MAX_VALUE);
        box.getChildren().addAll(label(title, "muted"), label(value, "metric-value"),
                label(subtitle, tint.isBlank() ? "tiny-muted" : tint + "-text"));
        return box;
    }

}
