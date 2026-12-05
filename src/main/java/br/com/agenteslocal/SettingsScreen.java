package br.com.agenteslocal;

import br.com.agenteslocal.window.ModalStyle;
import br.com.agenteslocal.data.BackupCrypto;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.mobile.MobileBridgeServer;
import br.com.agenteslocal.mobile.FirebaseRemoteBridge;
import br.com.agenteslocal.mobile.FirebaseRemoteClient;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.Duration;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/** Application settings, security, storage, and remote access interface. */
abstract class SettingsScreen extends ModelsScreen {
    Node settings() {
        VBox page = page();
        page.getChildren().add(heading("Configurações", "Ajustes gerais do app e regras reais de acesso dos agentes."));
        Project project = project();
        HBox layout = row(20);
        VBox menu = new VBox(4);
        menu.setPrefWidth(205);
        menu.setMinWidth(185);
        for (String section : List.of("Projeto", "Geral", "Segurança e permissões", "Celular e acesso remoto",
                "Privacidade e dados", "Armazenamento", "Sobre")) {
            Button item = button(section, settingsSection.equals(section)
                    ? "settings-nav selected" : "settings-nav", () -> {
                settingsSection = section;
                show("settings");
            });
            item.setMaxWidth(Double.MAX_VALUE);
            menu.getChildren().add(item);
        }
        VBox left = new VBox(14);
        VBox right = new VBox(14);
        left.setPrefWidth(440);
        right.setPrefWidth(400);
        HBox.setHgrow(left, Priority.ALWAYS);
        HBox.setHgrow(right, Priority.ALWAYS);
        switch (settingsSection) {
            case "Projeto" -> {
                left.getChildren().add(projectSettingsCard(project));
                right.getChildren().add(folderSettingsCard(project));
            }
            case "Geral" -> {
                left.getChildren().add(generalSettingsCard());
                right.getChildren().add(storageSettingsCard());
            }
            case "Celular e acesso remoto" -> {
                left.getChildren().add(remoteSettingsCard());
                right.getChildren().addAll(
                        label("Como abrir no celular", "section-title"),
                        label("1. Execute start.cmd na pasta Pessoais/maestro-mobile e abra o QR code no Expo Go.", "muted"),
                        label("2. No celular, informe o endereço e a chave exibidos aqui.", "muted"),
                        label("3. Mantenha este computador ligado, com o Maestro aberto, enquanto os agentes trabalham.", "muted"),
                        remoteFirebaseCard());
            }
            case "Privacidade e dados" -> {
                left.getChildren().add(privacySettingsCard(project));
                right.getChildren().add(storageSettingsCard());
            }
            case "Armazenamento" -> {
                left.getChildren().add(storageSettingsCard());
                right.getChildren().add(folderSettingsCard(project));
            }
            case "Sobre" -> {
                VBox about = card();
                about.getChildren().addAll(label("maestro", "section-title"),
                        label("Versão 0.1.0 · aplicativo desktop em Java 21 e JavaFX.", "muted"),
                        label("O trabalho dos agentes é executado pelo Codex CLI instalado neste computador.", "tiny-muted"));
                left.getChildren().add(about);
                right.getChildren().add(remoteSettingsCard());
            }
            default -> {
                left.getChildren().addAll(approvalSettingsCard(project), folderSettingsCard(project), generalSettingsCard());
                right.getChildren().addAll(remoteSettingsCard(), privacySettingsCard(project));
            }
        }
        layout.getChildren().addAll(menu, left, right);
        page.getChildren().add(layout);
        return scroll(page);
    }

    VBox approvalSettingsCard(Project project) {
        VBox box = card();
        box.getChildren().addAll(row(8, label("Aprovações padrão", "section-title"), grow(),
                        label("para este projeto", "tiny-muted")),
                label("Escrever arquivos do projeto", "row-title"));
        HBox policies = row(5);
        for (String option : List.of("permitir", "aprovar", "bloquear")) {
            Button choice = button(option.substring(0, 1).toUpperCase(Locale.ROOT) + option.substring(1),
                    option.equals(project.writePolicy) ? "permission-option selected " + option : "permission-option",
                    () -> {
                        if (project.writePolicy.equals(option)) return;
                        if (project.agents.stream().anyMatch(agent -> !agent.status.equals("disponível"))
                                || project.approvals.stream().anyMatch(approval -> approval.status.equals("Pendente"))) {
                            alert("Permissões", "Conclua as tarefas e aprovações pendentes antes de mudar esta regra.");
                            return;
                        }
                        if (option.equals("permitir") && !confirm("Permitir edições sem aprovação",
                                "Agentes marcados para edição poderão alterar arquivos sem um pedido por tarefa. Continuar?")) return;
                        project.writePolicy = option;
                        project.agents.forEach(agent -> {
                            agent.sessionId = "";
                            agent.chatSessions.clear();
                        });
                        save();
                        show("settings");
                    });
            policies.getChildren().add(choice);
        }
        box.getChildren().addAll(policies,
                label("Permitir inicia tarefas de escrita sem confirmação; Aprovar pede confirmação por tarefa; Bloquear executa todos em leitura.", "tiny-muted"),
                label("Comandos, web e integrações seguem as permissões e o sandbox do Codex CLI. Aprovações por comando exigem uma integração futura com app-server.", "tiny-muted"));
        return box;
    }

    VBox folderSettingsCard(Project project) {
        VBox box = card();
        box.getChildren().addAll(label("Pasta acessada pelos agentes", "section-title"),
                label(project.folder.isBlank() ? "Nenhuma pasta vinculada" : project.folder, "muted"),
                label("Esta é a pasta de trabalho passada ao Codex. O sandbox do CLI define os limites efetivos de acesso.", "tiny-muted"),
                button("Editar projeto", "outline-button", () -> editProject(project)));
        return box;
    }

    VBox projectSettingsCard(Project project) {
        VBox box = card();
        box.getChildren().addAll(label("Projeto", "section-title"),
                label(project.name, "row-title"),
                label(project.description.isBlank() ? "Sem descrição" : project.description, "muted"),
                label(project.agents.size() + " agentes · " + project.chats.size() + " conversas · "
                        + project.tasks.size() + " tarefas", "tiny-muted"),
                row(8, button("Editar projeto", "outline-button", () -> editProject(project)),
                        button("Excluir projeto", "danger-button", () -> deleteProject(project))));
        return box;
    }

    VBox generalSettingsCard() {
        VBox box = card();
        CheckBox reduce = new CheckBox("Reduzir animações");
        reduce.setSelected(data.reduceAnimations);
        reduce.selectedProperty().addListener((o, before, after) -> { data.reduceAnimations = after; save(); });
        box.getChildren().addAll(label("Geral", "section-title"),
                row(8, label("Tema", "row-title"), grow(), badge("Escuro")),
                row(8, label("Idioma", "row-title"), grow(), badge("Português (Brasil)")),
                reduce, label("Desativa as transições entre telas.", "tiny-muted"),
                miniPlayerSetting());
        return box;
    }

    VBox remoteSettingsCard() {
        VBox box = card();
        boolean online = mobileBridge != null && mobileBridge.running();
        box.getChildren().addAll(label("Celular e acesso remoto", "section-title"),
                row(8, dot(online ? "#76bb8b" : "#d77979"),
                        label(online ? "Disponível na rede local" : "Servidor indisponível", online ? "green-text" : "amber-text")));
        if (online) {
            List<String> urls = mobileBridge.localUrls();
            box.getChildren().add(label("No celular, use o mesmo Wi-Fi do computador e informe:", "muted"));
            box.getChildren().add(label("Endereço: " + (urls.isEmpty()
                    ? "http://IP-DO-COMPUTADOR:" + MobileBridgeServer.PORT : urls.getFirst()), "message-text"));
            if (urls.size() > 1) box.getChildren().add(label("Outros endereços: "
                    + String.join(" · ", urls.subList(1, urls.size())), "tiny-muted"));
            box.getChildren().add(label("Chave local (16 caracteres): " + mobileBridge.token(), "message-text"));
            box.getChildren().add(row(8,
                    button("Copiar chave local", "outline-button", () -> {
                        ClipboardContent content = new ClipboardContent();
                        content.putString(mobileBridge.token());
                        Clipboard.getSystemClipboard().setContent(content);
                    }),
                    button("Nova chave", "outline-button", () -> {
                        if (!confirm("Nova chave", "Os celulares conectados precisarão informar a nova chave. Continuar?")) return;
                        try { mobileBridge.regenerateToken(); show("settings"); }
                        catch (IOException error) { alert("Celular", "Não foi possível trocar a chave: " + error.getMessage()); }
                    })));
        } else {
            box.getChildren().add(label("O servidor local não iniciou: " + mobileBridgeError, "muted"));
            if (mobileBridge != null) box.getChildren().add(button("Tentar novamente", "outline-button", () -> {
                mobileBridge.start(); mobileBridgeError = mobileBridge.error(); show("settings");
            }));
        }
        box.getChildren().add(label("Este endereço usa apenas a rede local. Para acessar de qualquer lugar, configure o cartão Firebase abaixo. O computador e o Codex precisam permanecer ligados.", "tiny-muted"));
        return box;
    }

    VBox remoteFirebaseCard() {
        VBox box = card();
        box.getChildren().add(label("Acesso de qualquer lugar · Firebase", "section-title"));
        if (remoteSettings == null) {
            box.getChildren().add(label("Configuração remota indisponível: " + remoteBridgeError, "amber-text"));
            return box;
        }
        box.getChildren().add(label(remoteSettings.configured()
                ? "Projeto Firebase: " + remoteSettings.projectId()
                : "Selecione a configuração do Firebase no computador.", "muted"));
        Label status = label("", "amber-text");
        refreshRemoteStatus(status);
        box.getChildren().add(status);
        if (remoteBridge != null) {
            Timeline statusUpdates = new Timeline(new KeyFrame(Duration.seconds(1.5),
                    event -> refreshRemoteStatus(status)));
            statusUpdates.setCycleCount(Animation.INDEFINITE);
            status.sceneProperty().addListener((obs, oldScene, newScene) -> {
                if (newScene == null) statusUpdates.stop();
                else statusUpdates.play();
            });
        }
        if (remoteBridge != null) box.getChildren().add(button("Verificar conexão", "outline-button", () -> {
            remoteBridge.checkNow().thenRun(() -> Platform.runLater(() -> {
                if ("settings".equals(screen)) show("settings");
            }));
        }));
        if (!remoteBridgeError.isBlank()) box.getChildren().add(label(remoteBridgeError, "amber-text"));
        if (!remoteSettings.configured()) box.getChildren().add(button("Selecionar firebase-config.local.ts",
                "outline-button", this::chooseRemoteConfig));
        if (remoteSettings.configured()) {
            box.getChildren().add(row(8,
                    button(remoteSettings.signedIn() ? "Entrar novamente" : "Entrar no Firebase",
                            "outline-button", this::showRemoteLogin),
                    button("Copiar chave remota", "outline-button", () -> {
                        ClipboardContent content = new ClipboardContent();
                        content.putString(remoteSettings.pairingKey());
                        Clipboard.getSystemClipboard().setContent(content);
                        alert("Chave remota", "Chave copiada. Cole somente no aplicativo Maestro do celular.");
                    }),
                    button("Mostrar chave remota", "outline-button", this::showRemotePairingKey)));
            box.getChildren().add(label("O login do computador usa o usuário criado em Authentication. "
                    + "A senha não é guardada. A chave remota tem 44 caracteres e termina em =; não use a chave local acima.", "tiny-muted"));
            if (remoteSettings.signedIn()) box.getChildren().add(button("Desconectar Firebase",
                    "outline-button", this::disconnectRemote));
        }
        return box;
    }

    void refreshRemoteStatus(Label status) {
        boolean connected = remoteBridge != null && remoteBridge.checked()
                && remoteBridge.lastError().isBlank();
        String message;
        if (remoteBridge != null && remoteBridge.lastError().contains("HTTP 403")) {
            message = "Firestore negou acesso (403). No Firebase Console, abra Firestore Database → Rules "
                    + "e publique as regras do arquivo firebase/firestore.rules deste projeto.";
        } else if (remoteBridge != null && !remoteBridge.lastError().isBlank()) {
            message = "Erro: " + remoteBridge.lastError();
        } else if (connected) {
            message = "Conectado; buscando pedidos do celular";
        } else if (remoteBridge != null) {
            message = "Verificando regras e conexão com Firestore…";
        } else if (remoteLoginBusy) {
            message = "Conectando ao Firebase…";
        } else if (remoteSettings != null && remoteSettings.signedIn()) {
            message = "Sessão salva; aguardando reconexão";
        } else {
            message = "Aguardando login";
        }
        status.setText(message);
        status.getStyleClass().removeAll("green-text", "amber-text");
        status.getStyleClass().add(connected ? "green-text" : "amber-text");
    }

    void showRemotePairingKey() {
        Dialog<ButtonType> viewer = new Dialog<>();
        viewer.setTitle("Chave remota do Maestro");
        viewer.initOwner(stage);
        viewer.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        ModalStyle.apply(viewer);
        viewer.getDialogPane().setPrefWidth(550);
        TextField key = field(remoteSettings.pairingKey(), "");
        key.setEditable(false);
        VBox content = new VBox(10, label("Use esta chave de 44 caracteres no modo De qualquer lugar do celular.", "muted"),
                key, label("Não compartilhe a chave. A chave local de 16 caracteres não funciona no Firebase.", "tiny-muted"));
        content.setPadding(new Insets(12));
        viewer.getDialogPane().setContent(content);
        viewer.showAndWait();
    }

    void chooseRemoteConfig() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Selecione firebase-config.local.ts");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Configuração TypeScript", "*.ts"));
        java.io.File selected = chooser.showOpenDialog(stage);
        if (selected == null) return;
        try {
            remoteSettings.importWebConfig(selected.toPath());
            remoteBridgeError = "";
            show("settings");
        } catch (Exception error) { alert("Firebase", "Não foi possível ler a configuração: " + error.getMessage()); }
    }

    void showRemoteLogin() {
        if (remoteSettings == null || !remoteSettings.configured() || remoteLoginBusy) return;
        Dialog<ButtonType> login = dialog("Entrar no Firebase");
        TextField email = field("", "E-mail do usuário criado em Authentication");
        PasswordField password = new PasswordField();
        password.setPromptText("Senha desse usuário");
        password.getStyleClass().add("input-field");
        VBox content = new VBox(10, label("E-mail", "row-title"), email,
                label("Senha", "row-title"), password,
                label("A senha será usada somente para obter a sessão e não será salva.", "tiny-muted"));
        content.setPadding(new Insets(12));
        login.getDialogPane().setContent(content);
        if (login.showAndWait().filter(button -> button.getButtonData() == ButtonBar.ButtonData.OK_DONE).isEmpty()) return;
        String enteredEmail = email.getText().trim();
        char[] secret = password.getText().toCharArray();
        password.clear();
        if (enteredEmail.isBlank() || secret.length == 0) {
            alert("Firebase", "Informe o e-mail e a senha do usuário Firebase.");
            return;
        }
        remoteLoginBusy = true;
        remoteBridgeError = "";
        show("settings");
        workers.execute(() -> {
            try {
                FirebaseRemoteClient client = new FirebaseRemoteClient(remoteSettings.clientConfig());
                client.signIn(enteredEmail, new String(secret));
                remoteSettings.setRefreshToken(client.refreshToken());
                Platform.runLater(() -> startRemoteBridge(client));
            } catch (Exception error) {
                Platform.runLater(() -> { remoteBridgeError = error.getMessage();
                    remoteLoginBusy = false; show("settings"); });
            } finally { java.util.Arrays.fill(secret, '\0'); }
        });
    }

    void restoreRemoteBridge() {
        workers.execute(() -> {
            try {
                FirebaseRemoteClient client = new FirebaseRemoteClient(remoteSettings.clientConfig());
                client.restore(remoteSettings.refreshToken());
                remoteSettings.setRefreshToken(client.refreshToken());
                Platform.runLater(() -> startRemoteBridge(client));
            } catch (Exception error) {
                Platform.runLater(() -> { remoteBridgeError = error.getMessage(); show("settings"); });
            }
        });
    }

    void startRemoteBridge(FirebaseRemoteClient client) {
        if (remoteBridge != null) remoteBridge.close();
        remoteBridge = null;
        try {
            remoteBridge = new FirebaseRemoteBridge(client, mobileApi,
                    remoteSettings.pairingKey(), repository.home());
            remoteBridge.start();
            remoteBridgeError = "";
        } catch (Exception error) { remoteBridgeError = error.getMessage(); }
        remoteLoginBusy = false;
        show("settings");
    }

    void disconnectRemote() {
        if (!confirm("Desconectar Firebase", "Parar a conexão remota neste computador?")) return;
        if (remoteBridge != null) remoteBridge.close();
        remoteBridge = null;
        try { remoteSettings.clearLogin(); remoteBridgeError = ""; }
        catch (IOException error) { remoteBridgeError = error.getMessage(); }
        show("settings");
    }

    VBox privacySettingsCard(Project project) {
        VBox box = card();
        box.getChildren().addAll(label("Privacidade e dados", "section-title"),
                label("Histórico de conversas e tarefas: " + project.allMessages().size() + " mensagens em "
                        + project.chats.size() + " conversas, "
                        + project.tasks.size() + " tarefas.", "muted"),
                label("Os dados do aplicativo ficam locais. O texto enviado aos agentes é processado pelo Codex conforme a conta conectada.", "tiny-muted"),
                row(8, button("Exportar dados", "outline-button", this::exportData),
                        button("Apagar histórico do projeto", "danger-button", () -> clearHistory(project))),
                label("O backup é protegido por senha e inclui projetos, conversas e arquivos. Chaves de pareamento, login do Firebase e tokens do celular ficam fora dele.", "tiny-muted"));
        return box;
    }

    VBox storageSettingsCard() {
        VBox box = card();
        box.getChildren().addAll(label("Armazenamento", "section-title"),
                label(repository.home().toString(), "muted"),
                label("Projetos, conversas, anexos e índice de conhecimento são guardados nesta pasta.", "tiny-muted"),
                row(8, button("Exportar backup protegido", "outline-button", this::exportData),
                        button("Proteger ZIP antigo", "outline-button", this::protectExistingBackup)),
                button("Abrir backup protegido", "outline-button", this::openProtectedBackup),
                label("Guarde a senha: sem ela não é possível abrir o backup. Proteger um ZIP antigo não apaga o original.", "tiny-muted"));
        return box;
    }

    void exportData() {
        save();
        char[] password = backupPassword("Senha para o novo backup", true);
        if (password == null) return;
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Exportar backup protegido do maestro");
        chooser.setInitialFileName("maestro-backup.maestrobackup");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Backup protegido do Maestro", "*.maestrobackup"));
        java.io.File destination = chooser.showSaveDialog(stage);
        if (destination == null) { java.util.Arrays.fill(password, '\0'); return; }
        workers.submit(() -> {
            try {
                repository.exportBackup(destination.toPath(), password);
                Platform.runLater(() -> alert("Backup", "Backup protegido salvo em " + destination.getAbsolutePath()));
            } catch (IOException e) {
                Platform.runLater(() -> alert("Backup", "Não foi possível exportar: " + e.getMessage()));
            } finally { java.util.Arrays.fill(password, '\0'); }
        });
    }

    void protectExistingBackup() {
        FileChooser sourceChooser = new FileChooser();
        sourceChooser.setTitle("Selecione o ZIP antigo");
        sourceChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Backup ZIP antigo", "*.zip"));
        java.io.File source = sourceChooser.showOpenDialog(stage);
        if (source == null) return;
        char[] password = backupPassword("Senha para proteger o ZIP antigo", true);
        if (password == null) return;
        FileChooser destinationChooser = new FileChooser();
        destinationChooser.setTitle("Salvar cópia protegida");
        destinationChooser.setInitialFileName(source.getName().replaceFirst("(?i)\\.zip$", "") + ".maestrobackup");
        destinationChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Backup protegido do Maestro", "*.maestrobackup"));
        java.io.File destination = destinationChooser.showSaveDialog(stage);
        if (destination == null) { java.util.Arrays.fill(password, '\0'); return; }
        workers.submit(() -> {
            try {
                BackupCrypto.protectZip(source.toPath(), destination.toPath(), password);
                Platform.runLater(() -> alert("Backup protegido", "Cópia protegida salva em " + destination.getAbsolutePath()
                        + "\n\nO ZIP antigo continua no lugar. Depois de confirmar a cópia, remova o ZIP antigo e outras cópias sem senha."));
            } catch (IOException error) {
                Platform.runLater(() -> alert("Backup", "Não foi possível proteger o ZIP: " + error.getMessage()));
            } finally { java.util.Arrays.fill(password, '\0'); }
        });
    }

    void openProtectedBackup() {
        FileChooser sourceChooser = new FileChooser();
        sourceChooser.setTitle("Selecione o backup protegido");
        sourceChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Backup protegido do Maestro", "*.maestrobackup"));
        java.io.File source = sourceChooser.showOpenDialog(stage);
        if (source == null) return;
        char[] password = backupPassword("Senha para abrir o backup", false);
        if (password == null) return;
        FileChooser destinationChooser = new FileChooser();
        destinationChooser.setTitle("Salvar ZIP aberto");
        destinationChooser.setInitialFileName(source.getName().replaceFirst("(?i)\\.maestrobackup$", "") + ".zip");
        destinationChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Arquivo ZIP", "*.zip"));
        java.io.File destination = destinationChooser.showSaveDialog(stage);
        if (destination == null) { java.util.Arrays.fill(password, '\0'); return; }
        workers.submit(() -> {
            try {
                BackupCrypto.openZip(source.toPath(), destination.toPath(), password);
                Platform.runLater(() -> alert("Backup aberto", "ZIP salvo em " + destination.getAbsolutePath()
                        + "\n\nEsse ZIP contém dados privados sem criptografia. Remova-o depois de usar."));
            } catch (IOException error) {
                Platform.runLater(() -> alert("Backup", "Não foi possível abrir: " + error.getMessage()));
            } finally { java.util.Arrays.fill(password, '\0'); }
        });
    }

    char[] backupPassword(String title, boolean repeat) {
        Dialog<ButtonType> prompt = dialog(title);
        PasswordField password = new PasswordField();
        password.setPromptText("Pelo menos 12 caracteres");
        password.getStyleClass().add("input-field");
        PasswordField confirmation = new PasswordField();
        confirmation.setPromptText("Repita a senha");
        confirmation.getStyleClass().add("input-field");
        Label validation = label("", "tiny-muted");
        VBox content = new VBox(10, label("Senha do backup", "row-title"), password);
        if (repeat) content.getChildren().addAll(label("Confirmar senha", "row-title"), confirmation);
        content.getChildren().addAll(label("Guarde esta senha em um lugar seguro. Ela não é salva pelo Maestro.", "tiny-muted"), validation);
        content.setPadding(new Insets(12));
        prompt.getDialogPane().setContent(content);
        Button proceed = (Button) prompt.getDialogPane().lookupButton(prompt.getDialogPane().getButtonTypes().get(1));
        proceed.setText("Continuar");
        proceed.addEventFilter(ActionEvent.ACTION, event -> {
            if (password.getText().length() < 12) {
                validation.setText("Use pelo menos 12 caracteres.");
                event.consume();
            } else if (repeat && !password.getText().equals(confirmation.getText())) {
                validation.setText("As senhas digitadas são diferentes.");
                event.consume();
            }
        });
        if (prompt.showAndWait().filter(button -> button.getButtonData() == ButtonBar.ButtonData.OK_DONE).isEmpty()) return null;
        char[] secret = password.getText().toCharArray();
        password.clear();
        confirmation.clear();
        return secret;
    }

    void clearHistory(Project project) {
        if (project.agents.stream().anyMatch(agent -> !agent.status.equals("disponível"))) {
            alert("Histórico", "Aguarde as tarefas em andamento terminarem.");
            return;
        }
        if (!confirm("Apagar histórico", "Apagar as conversas, tarefas e aprovações deste projeto? Esta ação não remove arquivos nem fontes de conhecimento.")) return;
        project.chats.forEach(chat -> {
            chat.messages.clear();
            chat.unseenCompletionIds.clear();
        });
        project.messages.clear();
        project.tasks.clear();
        project.approvals.clear();
        project.agents.forEach(agent -> {
            agent.sessionId = "";
            agent.chatSessions.clear();
        });
        save();
        show("settings");
    }
}
