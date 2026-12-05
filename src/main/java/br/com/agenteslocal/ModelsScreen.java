package br.com.agenteslocal;

import br.com.agenteslocal.window.ModalStyle;
import br.com.agenteslocal.codex.CodexConnectionService;
import br.com.agenteslocal.codex.CodexModelCatalog.Model;
import br.com.agenteslocal.codex.CodexSpeed;
import br.com.agenteslocal.codex.CodexUsageService;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.Project;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/** Codex connection, model selection, and usage interface. */
abstract class ModelsScreen extends IntegrationsScreen {
    Node models() {
        Project project = project();
        VBox page = page();
        page.getChildren().add(row(14,
                heading("Modelos e conexão", "Conecte sua conta Codex e ajuste o modelo e a velocidade de cada agente."),
                grow(), button("Testar conexão", "outline-button", () -> show("models"))));

        HBox columns = row(18);
        VBox left = new VBox(16);
        VBox right = new VBox(16);
        left.setPrefWidth(690);
        right.setPrefWidth(380);
        HBox.setHgrow(left, Priority.ALWAYS);
        HBox.setHgrow(right, Priority.ALWAYS);

        VBox configured = card();
        Map<String, Model> catalog = codexService.selectableModels();
        Label catalogNote = label(catalog.isEmpty()
                ? "Catálogo local indisponível. As opções abaixo incluem modelos conhecidos pelo Maestro."
                : "Catálogo local do Codex. O CLI confirma o acesso da sua conta ao executar.", "tiny-muted");
        catalogNote.setWrapText(true);
        configured.getChildren().addAll(label("Modelos para selecionar", "section-title"),
                catalogNote);
        List<String> modelNames = modelChoices(catalog);
        project.agents.stream().map(agent -> agent.model).filter(model -> model != null && !model.isBlank())
                .distinct().filter(model -> !modelNames.contains(model)).forEach(modelNames::add);
        for (String modelName : modelNames) {
            long count = project.agents.stream().filter(agent -> modelName.equals(agent.model)).count();
            Model entry = catalog.get(modelName);
            String status = "";
            if (entry != null && !entry.listed()) status = "Oculto no CLI";
            else if (entry == null && !catalog.isEmpty() && !modelName.equals(DEFAULT_CODEX_MODEL)) {
                status = "Fora do catálogo";
            }
            configured.getChildren().add(row(10, label(modelDisplayName(modelName, catalog), "row-title"), grow(),
                    status.isEmpty() ? new Region() : label(status, "tiny-muted"),
                    label(count + (count == 1 ? " agente" : " agentes"), "tiny-muted")));
        }
        left.getChildren().add(configured);

        VBox assignments = card();
        assignments.getChildren().addAll(label("Modelo e velocidade por agente", "section-title"),
                label("Padrão usa a escolha do Codex CLI. Níveis de raciocínio variam por modelo.", "tiny-muted"));
        for (Agent agent : project.agents) {
            ComboBox<String> model = new ComboBox<>();
            model.getStyleClass().add("model-select");
            model.getItems().addAll(modelNames);
            model.getItems().add("Outro ID...");
            model.setCellFactory(list -> modelOptionCell(catalog));
            model.setButtonCell(modelOptionCell(catalog));
            model.setValue(agent.model == null || agent.model.isBlank() ? DEFAULT_CODEX_MODEL : agent.model);
            model.setPrefWidth(195);
            model.setDisable(!agent.status.equals("disponível"));
            model.valueProperty().addListener((o, before, after) -> {
                if (after == null) return;
                if (after.equals("Outro ID...")) {
                    editModelId(agent);
                } else {
                    agent.model = after;
                    save();
                    show("models");
                }
            });
            ComboBox<String> effort = new ComboBox<>();
            effort.getStyleClass().add("model-select");
            effort.getItems().addAll("Padrão", "low", "medium", "high", "xhigh", "max");
            effort.setValue(agent.reasoningEffort == null ? "Padrão" : agent.reasoningEffort);
            effort.setPrefWidth(113);
            effort.setDisable(!agent.status.equals("disponível"));
            effort.valueProperty().addListener((o, before, after) -> {
                if (after == null) return;
                agent.reasoningEffort = after;
                save();
            });
            ComboBox<CodexSpeed> speed = codexSpeedPicker(agent.codexSpeed);
            speed.setOnAction(event -> {
                CodexSpeed previous = agent.codexSpeed;
                CodexSpeed selected = speed.getValue();
                if (selected == null || selected == previous) return;
                agent.codexSpeed = selected;
                try {
                    repository.save(data);
                } catch (IOException error) {
                    agent.codexSpeed = previous;
                    speed.setValue(previous);
                    alert("Velocidade do Codex", "Não foi possível salvar a escolha: " + error.getMessage());
                }
            });
            Label modelLabel = label("Modelo", "field-label");
            modelLabel.setLabelFor(model);
            Label effortLabel = label("Raciocínio", "field-label");
            effortLabel.setLabelFor(effort);
            Label speedLabel = label("Velocidade", "field-label");
            speedLabel.setLabelFor(speed);
            FlowPane settings = new FlowPane(10, 8, new VBox(4, modelLabel, model),
                    new VBox(4, effortLabel, effort), new VBox(4, speedLabel, speed));
            settings.setPrefWrapLength(320);
            VBox line = new VBox(8, row(10, avatar(agent), label(agent.name, "row-title")), settings);
            line.getStyleClass().add("list-row");
            assignments.getChildren().add(line);
        }
        left.getChildren().add(assignments);

        VBox connection = card();
        String executable = codexService.executable();
        Label connectionState = label(executable == null ? "Codex CLI não encontrado" : "Verificando autenticação...", "row-title");
        Label connectionDetail = label(executable == null
                ? "Escolha o executável do Codex instalado neste computador." : "", "tiny-muted");
        Label version = label("", "tiny-muted");
        Button login = button("Entrar com ChatGPT", "outline-button", () -> {
            connectionState.setText("Aguardando login no navegador...");
            workers.submit(() -> {
                try {
                    connectionService.login(executable);
                    Platform.runLater(() -> { if (screen.equals("models")) show("models"); });
                } catch (Exception e) {
                    Platform.runLater(() -> {
                        connectionState.setText("Não foi possível conectar");
                        connectionDetail.setText(e.getMessage());
                    });
                }
            });
        });
        login.setDisable(executable == null);
        Button locate = button("Localizar Codex CLI", "outline-button", () -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Selecionar executável do Codex CLI");
            chooser.getExtensionFilters().addAll(
                    new FileChooser.ExtensionFilter("Executável do Codex", "*.cmd", "*.exe"),
                    new FileChooser.ExtensionFilter("Todos os arquivos", "*.*"));
            java.io.File selected = chooser.showOpenDialog(stage);
            if (selected == null) return;
            data.codexPath = selected.getAbsolutePath();
            codexService.setConfiguredExecutable(data.codexPath);
            save();
            show("models");
        });
        connection.getChildren().addAll(label("Conta do Codex", "section-title"), connectionState,
                connectionDetail, version, label(executable == null ? "Caminho ainda não configurado" : executable, "tiny-muted"),
                row(8, login, locate));
        right.getChildren().add(connection);
        if (executable != null) workers.submit(() -> {
            CodexConnectionService.Status status = connectionService.status(executable);
            Platform.runLater(() -> {
                connectionState.setText(status.connected() ? "Conectado por " + status.method() : "Não conectado");
                connectionDetail.setText(status.connected()
                        ? "Autenticação confirmada pelo Codex CLI." : status.detail());
                version.setText(status.version());
                login.setText(status.connected() ? "Reconectar" : "Entrar com ChatGPT");
            });
        });

        refreshUsage(executable, false);
        right.getChildren().add(planUsageCard(executable));
        columns.getChildren().addAll(left, right);
        page.getChildren().add(columns);
        return scroll(page);
    }

    VBox planUsageCard(String executable) {
        VBox usage = card();
        usage.getStyleClass().add("usage-card");
        Button resets = button("↺", "usage-reset-icon", () -> showResetCredits(executable));
        resets.setTooltip(new Tooltip("Ver resets disponíveis"));
        resets.setDisable(executable == null || usageSnapshot == null || resetApplying);
        Button update = button("Atualizar", "link-button", () -> refreshUsage(executable, true));
        update.setDisable(executable == null || usageLoading);
        usage.getChildren().add(row(8, label("Uso do seu plano", "section-title"), grow(),
                resets, update));
        if (executable == null) {
            usage.getChildren().add(label("Localize o Codex CLI para consultar seus limites.", "muted"));
        } else if (usageSnapshot == null) {
            usage.getChildren().add(label(usageLoading ? "Consultando limites do Codex..."
                    : usageError.isBlank() ? "Ainda não há dados de uso disponíveis." : usageError, "muted"));
        } else {
            usage.getChildren().add(usageWindow("Limite de 5 horas", usageSnapshot.shortWindow()));
            usage.getChildren().add(usageWindow("Limite semanal", usageSnapshot.weeklyWindow()));
            String count = resetApplying ? "Aplicando reset..."
                    : usageSnapshot.availableResets() == null ? "Resets não informados"
                    : usageSnapshot.availableResets() + (usageSnapshot.availableResets() == 1
                    ? " reset disponível" : " resets disponíveis");
            usage.getChildren().add(label(count, "tiny-muted"));
            if (!usageError.isBlank()) usage.getChildren().add(label(usageError, "tiny-muted"));
        }
        return usage;
    }

    VBox usageWindow(String expectedTitle, CodexUsageService.Window window) {
        VBox section = new VBox(5);
        section.getStyleClass().add("usage-window");
        if (window == null) {
            section.getChildren().addAll(label(expectedTitle, "row-title"),
                    label("O Codex não informou este limite.", "tiny-muted"));
            return section;
        }
        String title = expectedTitle;
        if (expectedTitle.contains("5 horas") && window.durationMinutes() != 300)
            title = "Janela de " + durationLabel(window.durationMinutes());
        if (expectedTitle.contains("semanal") && window.durationMinutes() != 10_080)
            title = "Janela de " + durationLabel(window.durationMinutes());
        int used = (int) Math.round(window.usedPercent());
        ProgressBar bar = new ProgressBar(window.usedPercent() / 100.0);
        bar.getStyleClass().add("usage-progress");
        bar.setMaxWidth(Double.MAX_VALUE);
        Label resetLabel = label("Resta " + (100 - used) + "% · Reinicia em "
                + resetTime(window.resetsAt()), "tiny-muted");
        resetLabel.setWrapText(true);
        section.getChildren().addAll(row(6, label(title, "row-title"), grow(),
                        label(used + "% usado", "usage-percent")), bar, resetLabel);
        return section;
    }

    String durationLabel(int minutes) {
        if (minutes >= 1_440 && minutes % 1_440 == 0) return minutes / 1_440 + " dia(s)";
        if (minutes >= 60 && minutes % 60 == 0) return minutes / 60 + " hora(s)";
        return minutes + " min";
    }

    String resetTime(Long unixSeconds) {
        if (unixSeconds == null || unixSeconds <= 0) return "horário não informado";
        try {
            return Instant.ofEpochSecond(unixSeconds).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm"));
        } catch (RuntimeException ignored) {
            return "horário não informado";
        }
    }

    void refreshUsage(String executable, boolean force) {
        if (executable == null || usageLoading) return;
        if (!executable.equals(usageExecutable)) {
            usageExecutable = executable;
            usageSnapshot = null;
            usageLastFetchedAt = 0;
        }
        long now = System.currentTimeMillis();
        long reset = data.codexQueueQuota.resetsAt();
        boolean justRenewed = data.codexQueueQuota.blocked() && reset > usageLastFetchedAt && now >= reset;
        if (!force && !justRenewed && now - usageLastFetchedAt < data.codexQueueQuota.pollInterval(now)) return;
        usageLoading = true;
        usageLastFetchedAt = now;
        scheduleWorker.submit(() -> {
            CodexUsageService.UsageSnapshot latest = null;
            String error = "";
            try { latest = usageService.read(executable); }
            catch (IOException exception) { error = exception.getMessage(); }
            CodexUsageService.UsageSnapshot result = latest;
            String failure = error;
            Platform.runLater(() -> {
                usageLoading = false;
                if (now != usageLastFetchedAt) {
                    refreshUsage(executable, true);
                    return;
                }
                if (result != null) usageSnapshot = result;
                usageError = failure;
                boolean quotaChanged = observeQueueUsage(result, now, System.currentTimeMillis());
                if (screen.equals("models")) show(screen);
                else if (quotaChanged && ("chat".equals(screen) || "files".equals(screen))) refreshVisibleChat();
                else if (screen.equals("chat") && chatUsageHost != null)
                    chatUsageHost.getChildren().setAll(planUsageCard(executable));
            });
        });
    }

    void showResetCredits(String executable) {
        if (resetApplying) return;
        if (usageSnapshot == null) {
            alert("Resets", "Atualize os dados de uso para ver os resets disponíveis.");
            return;
        }
        Dialog<ButtonType> modal = dialog("Resets disponíveis");
        modal.getDialogPane().getButtonTypes().setAll(
                new ButtonType("Fechar", ButtonBar.ButtonData.CANCEL_CLOSE));
        VBox content = new VBox(12);
        Integer count = usageSnapshot.availableResets();
        if (count == null) {
            content.getChildren().add(label("O Codex não informou quantos resets estão disponíveis.", "muted"));
        } else if (count == 0) {
            content.getChildren().add(label("Você não tem resets disponíveis no momento.", "muted"));
        } else {
            content.getChildren().add(label(count + (count == 1 ? " reset disponível" : " resets disponíveis"),
                    "section-title"));
            for (CodexUsageService.ResetCredit credit : usageSnapshot.resets()) {
                String title = credit.title().isBlank() ? "Reset do limite do Codex" : credit.title();
                Button choice = button(title, "usage-credit-button", () -> confirmReset(modal, executable,
                        credit.id(), title));
                choice.setMaxWidth(Double.MAX_VALUE);
                choice.setWrapText(true);
                VBox detail = new VBox(4, choice);
                detail.getStyleClass().add("usage-credit-row");
                if (!credit.description().isBlank()) detail.getChildren().add(label(credit.description(), "tiny-muted"));
                if (credit.expiresAt() != null)
                    detail.getChildren().add(label("Expira em " + resetTime(credit.expiresAt()), "tiny-muted"));
                content.getChildren().add(detail);
            }
            if (count > usageSnapshot.resets().size()) {
                Button next = button("Outro reset disponível", "usage-credit-button",
                        () -> confirmReset(modal, executable, null, "Outro reset disponível"));
                next.setMaxWidth(Double.MAX_VALUE);
                content.getChildren().add(next);
            }
        }
        modal.getDialogPane().setContent(content);
        modal.showAndWait();
    }

    void confirmReset(Dialog<ButtonType> listModal, String executable, String creditId, String title) {
        ButtonType cancel = new ButtonType("Cancelar", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType confirm = new ButtonType("Confirmar e usar reset", ButtonBar.ButtonData.OK_DONE);
        Alert confirmation = new Alert(Alert.AlertType.CONFIRMATION,
                "Deseja mesmo usar este reset? Esta ação consome um reset disponível: " + title,
                cancel, confirm);
        confirmation.setTitle("Confirmar uso do reset");
        confirmation.setHeaderText("Usar reset do Codex?");
        confirmation.initOwner(stage);
        ModalStyle.apply(confirmation);
        ((Button) confirmation.getDialogPane().lookupButton(cancel)).setDefaultButton(true);
        ((Button) confirmation.getDialogPane().lookupButton(confirm)).setDefaultButton(false);
        if (confirmation.showAndWait().orElse(cancel) != confirm) return;
        listModal.close();
        resetApplying = true;
        if (screen.equals("models")) show("models");
        workers.submit(() -> {
            String outcome = "";
            String error = "";
            try { outcome = usageService.consume(executable, creditId); }
            catch (Exception exception) { error = exception.getMessage() == null
                    ? "Não foi possível aplicar o reset." : exception.getMessage(); }
            String result = outcome;
            String failure = error;
            Platform.runLater(() -> {
                resetApplying = false;
                if ("reset".equals(result) || "alreadyRedeemed".equals(result)) {
                    data.codexQueueQuota.resetRedeemed();
                    usageLastFetchedAt = 0;
                    save();
                }
                if (!failure.isBlank()) alert("Reset do Codex", failure);
                else alert("Reset do Codex", switch (result) {
                    case "reset", "alreadyRedeemed" -> "Reset aplicado. Seus limites serão atualizados.";
                    case "nothingToReset" -> "Não há uma janela de limite elegível para reset agora.";
                    case "noCredit" -> "Não há resets disponíveis nesta conta.";
                    default -> "O Codex respondeu: " + result;
                });
                refreshUsage(executable, true);
            });
        });
    }

    ListCell<String> modelOptionCell(Map<String, Model> catalog) {
        return new ListCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : modelDisplayName(item, catalog));
            }
        };
    }

    void editModelId(Agent agent) {
        String id = promptModelId("Modelo de " + agent.name, agent.model);
        if (id != null) {
            agent.model = id;
            save();
        }
        show("models");
    }

}
