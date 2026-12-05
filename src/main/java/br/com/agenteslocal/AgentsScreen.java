package br.com.agenteslocal;

import br.com.agenteslocal.character.AgentCharacterView;
import br.com.agenteslocal.codex.CodexSpeed;
import br.com.agenteslocal.data.AgentTransferService;
import br.com.agenteslocal.model.AgentAnimations;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.Project;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/** Agent roster, creation, editing, import, and export UI. */
abstract class AgentsScreen extends ChatExecution {
    Node agents() {
        Project project = project();
        VBox page = page();
        int count = project.agents.size();
        String summary = switch (count) {
            case 0 -> "Nenhum agente neste projeto.";
            case 1 -> "1 agente neste projeto.";
            default -> count + " agentes neste projeto.";
        };
        Button importButton = button("Importar", "outline-button", this::importAgents);
        HBox header = row(16, heading("Agentes", summary), grow());
        if (count == 0) header.getChildren().add(importButton);
        header.getChildren().add(button("+ Novo agente", "primary-button", () -> editAgent(null)));
        page.getChildren().add(header);
        if (count == 0) return scroll(page);
        page.getChildren().add(row(8, grow(), importButton,
                button("Exportar todos", "outline-button", () -> exportAgents(project.agents, null))));

        HBox filters = row(8);
        for (String option : List.of("Todos", "Ativos", "Disponíveis")) {
            Button filter = button(option, agentFilter.equals(option) ? "segment selected" : "segment", () -> {
                agentFilter = option;
                show("agents");
            });
            filters.getChildren().add(filter);
        }
        filters.getChildren().add(grow());
        TextField search = field("", "Buscar agente");
        search.setPrefWidth(300);
        filters.getChildren().add(search);
        page.getChildren().add(filters);

        FlowPane grid = new FlowPane(16, 16);
        grid.setPrefWrapLength(1_150);
        for (Agent agent : project.agents) {
            if (agentFilter.equals("Ativos") && agent.status.equals("disponível")) continue;
            if (agentFilter.equals("Disponíveis") && !agent.status.equals("disponível")) continue;
            grid.getChildren().add(agentCard(project, agent));
        }
        page.getChildren().add(grid);
        search.textProperty().addListener((o, before, after) -> {
            grid.getChildren().clear();
            for (Agent agent : project.agents) {
                if (!agent.name.toLowerCase(Locale.ROOT).contains(after.toLowerCase(Locale.ROOT))
                        && !agent.role.toLowerCase(Locale.ROOT).contains(after.toLowerCase(Locale.ROOT))) continue;
                if (agentFilter.equals("Ativos") && agent.status.equals("disponível")) continue;
                if (agentFilter.equals("Disponíveis") && !agent.status.equals("disponível")) continue;
                grid.getChildren().add(agentCard(project, agent));
            }
        });
        return scroll(page);
    }

    VBox agentCard(Project project, Agent agent) {
        VBox card = card();
        card.getStyleClass().add("agent-card");
        card.setPrefWidth(330);
        card.setMinHeight(290);
        long count = project.tasks.stream().filter(t -> t.agentId.equals(agent.id)).count();
        card.getChildren().add(row(12, avatar(agent),
                new VBox(2, label(agent.name, "card-title"),
                        row(6, dot(agent.status.equals("disponível") ? "#999999" : "#76bb8b"),
                                label(agent.status, agent.status.equals("disponível") ? "muted" : "green-text"))),
                grow(), button("Conversar", "outline-button", () -> openPrivateChat(project, agent))));
        card.getChildren().add(label(agent.role, "message-text"));
        FlowPane capabilities = new FlowPane(7, 7);
        capabilities.getChildren().addAll(badge("Terminal"),
                badge(agent.canEditFiles ? "Arquivos (escrita)" : "Arquivos (leitura)"),
                badge("Git"));
        if (agent.id.equals(project.defaultAgentId)) capabilities.getChildren().add(badge("Padrão"));
        card.getChildren().add(capabilities);
        card.getChildren().add(label(agent.canEditFiles
                ? "Pede aprovação antes de editar arquivos"
                : "Executa tarefas em modo de leitura", "tiny-muted"));
        card.getChildren().add(growV());
        card.getChildren().add(new Separator());
        card.getChildren().add(row(9, label(agent.model, "tiny-muted"), grow(),
                label(count + " tarefas", "tiny-muted")));
        card.getChildren().add(row(9, grow(),
                button("Exportar", "outline-button", () -> exportAgents(List.of(agent), agent.name)),
                button("Editar", "outline-button", () -> editAgent(agent))));
        return card;
    }

    void exportAgents(List<Agent> agents, String name) {
        if (agents.isEmpty()) {
            alert("Exportar agentes", "Este projeto ainda não tem agentes.");
            return;
        }
        if (!confirm("Exportar agentes", "O arquivo JSON incluirá nomes, instruções, modelos, aparência e permissões dos agentes. "
                + "Ele não é criptografado. Guarde-o em um lugar de confiança. Continuar?")) return;
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Exportar agentes");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Agentes do Maestro", "*.json"));
        String filename = name == null ? "agentes-maestro" : name.replaceAll("[^\\p{L}\\p{N}._-]+", "_");
        chooser.setInitialFileName(filename + ".json");
        java.io.File destination = chooser.showSaveDialog(stage);
        if (destination == null) return;
        if (destination.exists() && !confirm("Substituir arquivo", "Substituir " + destination.getName() + "?"))
            return;
        try {
            agentTransfer.export(destination.toPath(), agents);
            alert("Exportar agentes", agents.size() + " agente(s) exportado(s) para " + destination.getName() + ".");
        } catch (IOException error) {
            alert("Exportar agentes", "Não foi possível exportar: " + error.getMessage());
        }
    }

    void importAgents() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Importar agentes");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Agentes do Maestro", "*.json"));
        java.io.File source = chooser.showOpenDialog(stage);
        if (source == null) return;
        try {
            List<Agent> candidates = agentTransfer.read(source.toPath());
            long editors = candidates.stream().filter(agent -> agent.canEditFiles).count();
            String permissions = editors == 0 ? "" : " " + editors
                    + " agente(s) têm permissão para solicitar edição de arquivos.";
            if (!confirm("Importar agentes", "Adicionar " + candidates.size() + " agente(s) ao projeto?"
                    + permissions + " Revise as instruções antes de usar agentes de fontes desconhecidas.")) return;
            AgentTransferService.ImportResult result = agentTransfer.importInto(project(), candidates);
            save();
            show("agents");
            String names = result.renamed() == 0 ? ""
                    : " " + result.renamed() + " nome(s) repetido(s) receberam um número.";
            alert("Importar agentes", result.added() + " agente(s) adicionado(s) ao projeto." + names);
        } catch (IOException error) {
            alert("Importar agentes", "Não foi possível importar: " + error.getMessage());
        }
    }

    void editAgent(Agent existing) {
        if (existing != null && !existing.status.equals("disponível")) {
            alert("Agente ocupado", "Aguarde a tarefa em andamento terminar antes de editar este agente.");
            return;
        }
        Dialog<ButtonType> dialog = dialog(existing == null ? "Novo agente" : "Editar agente");
        TextField name = field(existing == null ? "" : existing.name, "Nome do agente");
        TextField role = field(existing == null ? "" : existing.role, "O que este agente faz?");
        TextArea instructions = area(existing == null ? "" : existing.instructions,
                "Instruções que serão enviadas ao Codex", 5);
        TextField model = field(existing == null ? "" : existing.model, "Padrão do Codex");
        ComboBox<CodexSpeed> speed = codexSpeedPicker(existing == null ? CodexSpeed.CODEX_DEFAULT : existing.codexSpeed);
        Label speedLabel = label("Velocidade", "field-label");
        speedLabel.setLabelFor(speed);
        CheckBox writes = new CheckBox("Pode editar arquivos após minha aprovação");
        writes.setSelected(existing != null && existing.canEditFiles);
        CheckBox defaultAgent = new CheckBox("Agente padrão para mensagens sem @ no chat em grupo");
        boolean isCurrentDefault = existing != null && existing.id.equals(project().defaultAgentId);
        defaultAgent.setSelected(isCurrentDefault || existing == null && project().agents.isEmpty());
        defaultAgent.setDisable(isCurrentDefault || existing == null && project().agents.isEmpty());
        AgentAnimations currentAnimations = existing == null || existing.animations == null
                ? new AgentAnimations() : existing.animations;
        CheckBox floatMotion = animationChoice("Flutuar sempre", currentAnimations.floatMotion);
        CheckBox blink = animationChoice("Piscar", currentAnimations.blink);
        CheckBox pulse = animationChoice("Pulsar antena (Orbe)", currentAnimations.pulse);
        CheckBox wave = animationChoice("Acenar", currentAnimations.wave);
        CheckBox sneeze = animationChoice("Espirrar", currentAnimations.sneeze);
        CheckBox sleep = animationChoice("Dormir e acordar (somente em descanso)", currentAnimations.sleep);
        CheckBox read = animationChoice("Ler com livro e óculos (somente em atividade)", currentAnimations.read);
        CheckBox computer = animationChoice("Digitar no computador e tomar café (somente em atividade)",
                currentAnimations.computer);
        FlowPane animationChoices = new FlowPane(12, 10,
                floatMotion, blink, pulse, wave, sneeze, sleep, read, computer);
        animationChoices.setPrefWrapLength(450);
        ComboBox<String> colorPreset = new ComboBox<>();
        colorPreset.getItems().addAll("Azul", "Verde", "Âmbar", "Roxo", "Rosa", "Turquesa",
                "Vermelho", "Laranja", "Amarelo", "Cinza", "Personalizada");
        String[] colors = {"#6c9ed6", "#76bb8b", "#d7a352", "#a88ad2", "#d486aa", "#72c3c5",
                "#df776f", "#e99b61", "#e4cf71", "#a7afb9"};
        String initialColor = existing == null ? colors[0] : existing.color;
        String initialEyeColor = existing == null ? "#14171b" : existing.eyeColor;
        int currentColor = -1;
        for (int index = 0; index < colors.length; index++) {
            if (colors[index].equalsIgnoreCase(initialColor)) currentColor = index;
        }
        colorPreset.getSelectionModel().select(currentColor < 0 ? colors.length : currentColor);
        colorPreset.setPrefWidth(145);
        TextField colorHex = field(initialColor, "#RRGGBB");
        TextField eyeHex = field(initialEyeColor, "#RRGGBB");
        colorHex.setPrefColumnCount(9);
        eyeHex.setPrefColumnCount(9);
        Region colorSwatch = hexSwatch(initialColor);
        Region eyeSwatch = hexSwatch(initialEyeColor);
        Label colorError = hexError();
        Label eyeError = hexError();
        HBox colorRow = row(9, colorPreset, colorSwatch, colorHex);
        HBox eyeRow = row(9, eyeSwatch, eyeHex);
        HBox.setHgrow(colorHex, Priority.ALWAYS);
        HBox.setHgrow(eyeHex, Priority.ALWAYS);
        ToggleGroup visualGroup = new ToggleGroup();
        FlowPane visuals = new FlowPane(8, 8);
        visuals.setPrefWrapLength(440);
        String selectedVisual = existing == null ? "orbe" : AgentCharacterView.normalized(existing.visualId);
        for (AgentCharacterView.Design design : AgentCharacterView.DESIGNS) {
            ToggleButton option = new ToggleButton();
            option.setUserData(design.id());
            option.setToggleGroup(visualGroup);
            option.setGraphic(visualOptionGraphic(design, initialColor, initialEyeColor, currentAnimations));
            option.getStyleClass().add("visual-option");
            option.setSelected(design.id().equals(selectedVisual));
            visuals.getChildren().add(option);
        }
        Runnable refreshPreviews = () -> {
            String bodyValue = hexColor(colorHex.getText());
            String eyeValue = hexColor(eyeHex.getText());
            if (bodyValue == null || eyeValue == null) return;
            AgentAnimations previewChoices = animationChoices(floatMotion, blink, pulse,
                    wave, sneeze, sleep, read, computer);
            for (Node node : visuals.getChildren()) {
                if (!(node instanceof ToggleButton option)) continue;
                AgentCharacterView.DESIGNS.stream()
                        .filter(design -> design.id().equals(option.getUserData()))
                        .findFirst().ifPresent(design -> option.setGraphic(
                                visualOptionGraphic(design, bodyValue, eyeValue, previewChoices)));
            }
        };
        for (CheckBox choice : List.of(floatMotion, blink, pulse, wave, sneeze, sleep, read, computer))
            choice.selectedProperty().addListener((observable, previous, selected) -> refreshPreviews.run());
        colorPreset.setOnAction(event -> {
            int index = colorPreset.getSelectionModel().getSelectedIndex();
            if (index >= 0 && index < colors.length && !colors[index].equalsIgnoreCase(colorHex.getText()))
                colorHex.setText(colors[index]);
        });
        colorHex.textProperty().addListener((observable, previous, value) -> {
            String valid = hexColor(value);
            updateHexField(colorHex, colorSwatch, colorError, valid);
            int match = colors.length;
            if (valid != null) {
                for (int index = 0; index < colors.length; index++) {
                    if (colors[index].equalsIgnoreCase(valid)) match = index;
                }
            }
            if (colorPreset.getSelectionModel().getSelectedIndex() != match)
                colorPreset.getSelectionModel().select(match);
            refreshPreviews.run();
        });
        eyeHex.textProperty().addListener((observable, previous, value) -> {
            updateHexField(eyeHex, eyeSwatch, eyeError, hexColor(value));
            refreshPreviews.run();
        });
        VBox form = new VBox(11,
                label("Nome", "field-label"), name,
                label("Função", "field-label"), role,
                label("Instruções", "field-label"), instructions,
                label("Modelo (opcional)", "field-label"), model,
                speedLabel, speed,
                label("Cor do agente", "field-label"), colorRow, colorError,
                label("Cor dos olhos", "field-label"), eyeRow, eyeError,
                label("Visual do agente", "field-label"), visuals,
                label("Animações", "field-label"), animationChoices, writes,
                defaultAgent,
                label("Para trocar o padrão, marque esta opção em outro agente. Só um pode ficar ativo.",
                        "tiny-muted"));
        form.setPadding(new Insets(8));
        ScrollPane formScroll = new ScrollPane(form);
        formScroll.setFitToWidth(true);
        formScroll.setPrefViewportHeight(620);
        dialog.getDialogPane().setContent(formScroll);
        Button saveButton = (Button) dialog.getDialogPane().lookupButton(dialog.getDialogPane()
                .getButtonTypes().stream().filter(type -> type.getButtonData() == ButtonBar.ButtonData.OK_DONE)
                .findFirst().orElseThrow());
        saveButton.addEventFilter(ActionEvent.ACTION, event -> {
            if (hexColor(colorHex.getText()) == null) {
                updateHexField(colorHex, colorSwatch, colorError, null);
                colorHex.requestFocus();
                event.consume();
            } else if (hexColor(eyeHex.getText()) == null) {
                updateHexField(eyeHex, eyeSwatch, eyeError, null);
                eyeHex.requestFocus();
                event.consume();
            }
        });
        if (existing != null) {
            ButtonType delete = new ButtonType("Excluir", ButtonBar.ButtonData.LEFT);
            dialog.getDialogPane().getButtonTypes().add(0, delete);
            dialog.showAndWait().ifPresent(result -> {
                if (result == delete) {
                    if (!existing.status.equals("disponível")) {
                        alert("Agente ocupado", "Aguarde a tarefa em andamento terminar.");
                    } else if (confirm("Excluir agente", "Excluir " + existing.name + " deste projeto?")) {
                        project().agents.remove(existing);
                        project().ensureDefaultAgent();
                        save();
                        show("agents");
                    }
                } else if (result.getButtonData() == ButtonBar.ButtonData.OK_DONE) {
                    saveAgent(existing, name, role, instructions, model, speed.getValue(), colorHex, eyeHex, writes,
                            defaultAgent, visualGroup,
                            floatMotion, blink, pulse, wave, sneeze, sleep, read, computer);
                }
            });
        } else {
            dialog.showAndWait().ifPresent(result -> {
                if (result.getButtonData() == ButtonBar.ButtonData.OK_DONE) {
                    saveAgent(new Agent(), name, role, instructions, model, speed.getValue(), colorHex, eyeHex, writes,
                            defaultAgent, visualGroup,
                            floatMotion, blink, pulse, wave, sneeze, sleep, read, computer);
                }
            });
        }
    }

    ComboBox<CodexSpeed> codexSpeedPicker(CodexSpeed selected) {
        ComboBox<CodexSpeed> speed = new ComboBox<>();
        speed.getStyleClass().add("model-select");
        speed.getItems().setAll(CodexSpeed.values());
        speed.setValue(selected);
        speed.setTooltip(new Tooltip(CodexSpeed.FAST_HINT));
        return speed;
    }

    CheckBox animationChoice(String text, boolean selected) {
        CheckBox choice = new CheckBox(text);
        choice.setSelected(selected);
        return choice;
    }

    static String hexColor(String value) {
        if (value == null || !value.trim().matches("(?i)#[0-9a-f]{6}")) return null;
        return value.trim().toUpperCase(Locale.ROOT);
    }

    Region hexSwatch(String value) {
        Region swatch = new Region();
        swatch.getStyleClass().add("hex-swatch");
        swatch.setStyle("-fx-background-color: " + value + ";");
        return swatch;
    }

    Label hexError() {
        Label error = label("Use um hexadecimal no formato #RRGGBB.", "hex-error");
        error.setVisible(false);
        error.managedProperty().bind(error.visibleProperty());
        return error;
    }

    void updateHexField(TextField input, Region swatch, Label error, String value) {
        boolean valid = value != null;
        error.setVisible(!valid);
        if (valid) {
            input.setStyle("");
            swatch.setStyle("-fx-background-color: " + value + ";");
        } else input.setStyle("-fx-border-color: #df776f;");
    }

    VBox visualOptionGraphic(AgentCharacterView.Design design, String color,
                                    String eyeColor, AgentAnimations choices) {
        VBox preview = new VBox(4, new AgentCharacterView(design.id(), 68, !data.reduceAnimations,
                false, color, eyeColor, false, choices),
                label(design.name(), "visual-name"));
        preview.setAlignment(Pos.CENTER);
        return preview;
    }

    AgentAnimations animationChoices(CheckBox floatMotion, CheckBox blink, CheckBox pulse,
                                             CheckBox wave, CheckBox sneeze, CheckBox sleep,
                                             CheckBox read, CheckBox computer) {
        AgentAnimations choices = new AgentAnimations();
        choices.floatMotion = floatMotion.isSelected();
        choices.blink = blink.isSelected();
        choices.pulse = pulse.isSelected();
        choices.wave = wave.isSelected();
        choices.sneeze = sneeze.isSelected();
        choices.sleep = sleep.isSelected();
        choices.read = read.isSelected();
        choices.computer = computer.isSelected();
        return choices;
    }

    void saveAgent(Agent agent, TextField name, TextField role, TextArea instructions,
                           TextField model, CodexSpeed speed, TextField colorHex, TextField eyeHex, CheckBox writes,
                           CheckBox defaultAgent,
                           ToggleGroup visualGroup, CheckBox floatMotion, CheckBox blink, CheckBox pulse,
                           CheckBox wave, CheckBox sneeze, CheckBox sleep, CheckBox read,
                           CheckBox computer) {
        if (name.getText().isBlank()) { alert("Agente", "Informe um nome para o agente."); return; }
        boolean alreadyExists = project().agents.stream().anyMatch(a -> a != agent
                && a.name.equalsIgnoreCase(name.getText().trim()));
        if (alreadyExists) { alert("Agente", "Já existe um agente com esse nome."); return; }
        if (agent.canEditFiles != writes.isSelected()) {
            agent.sessionId = "";
            agent.chatSessions.clear();
        }
        agent.name = name.getText().trim();
        agent.role = role.getText().trim();
        agent.instructions = instructions.getText().trim();
        agent.model = model.getText().isBlank() ? "Padrão do Codex" : model.getText().trim();
        agent.codexSpeed = speed;
        agent.color = hexColor(colorHex.getText());
        agent.eyeColor = hexColor(eyeHex.getText());
        agent.visualId = visualGroup.getSelectedToggle() == null ? "orbe"
                : (String) visualGroup.getSelectedToggle().getUserData();
        agent.animations = animationChoices(floatMotion, blink, pulse, wave, sneeze, sleep, read,
                computer);
        agent.canEditFiles = writes.isSelected();
        if (!project().agents.contains(agent)) project().agents.add(agent);
        if (defaultAgent.isSelected()) project().defaultAgentId = agent.id;
        project().ensureDefaultAgent();
        save();
        show("agents");
    }

}
