package br.com.agenteslocal;

import br.com.agenteslocal.board.BoardAgentActions;
import br.com.agenteslocal.chat.ChatMentions;
import br.com.agenteslocal.chat.ChatRecipientSelector;
import br.com.agenteslocal.chat.QueuedMessages;
import br.com.agenteslocal.codex.CodexContinuation;
import br.com.agenteslocal.codex.CodexService;
import br.com.agenteslocal.codex.CodexUsageService;
import br.com.agenteslocal.codex.AgentHandoff;
import br.com.agenteslocal.model.WorkspaceData;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.Approval;
import br.com.agenteslocal.model.WorkspaceData.ChatAnnotation;
import br.com.agenteslocal.model.WorkspaceData.ChatMessage;
import br.com.agenteslocal.model.WorkspaceData.ChatThread;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.model.WorkspaceData.ScheduledMessage;
import br.com.agenteslocal.model.WorkspaceData.QuestionChoice;
import br.com.agenteslocal.model.WorkspaceData.Task;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Message dispatch, queue processing, approvals, and scheduled chat actions. */
abstract class ChatExecution extends ChatMessages {
    void sendChat(Project project, Agent selected, String rawText) {
        ChatThread chat = project.activeChat();
        sendChat(project, chat, selected, rawText, replyDrafts.get(project.id + ":" + chat.id));
    }

    String queuedPrompt(ChatThread chat, ChatMessage user) {
        ChatMessage reply = user.replyToMessageId == null || user.replyToMessageId.isBlank() ? null
                : chat.messages.stream().filter(item -> item.id.equals(user.replyToMessageId))
                .findFirst().orElse(null);
        String replyContext = "";
        if (user.replySelectionStart >= 0)
            replyContext = "O usuário selecionou este trecho da mensagem de "
                    + (reply == null ? user.replySender : replySender(reply))
                    + " e está comentando especificamente sobre ele:\n“"
                    + shorten(user.replyText, 4000) + "”\n\n";
        else if (reply != null)
            replyContext = "Esta mensagem responde a " + replySender(reply) + ": "
                    + shorten(replyExcerpt(reply), 4000) + "\n\n";
        String text = user.text == null ? "" : user.text.trim();
        StringBuilder comments = new StringBuilder();
        if (user.annotations != null) {
            int index = 1;
            for (ChatAnnotation annotation : user.annotations) {
                comments.append("Anotação ").append(index++).append(" sobre mensagem de ")
                        .append(annotation.sender).append(":\nTrecho: “")
                        .append(annotation.quote).append("”\nComentário: ")
                        .append(annotation.comment).append("\n\n");
            }
        }
        String request = text.isBlank() && comments.isEmpty() ? "Analise os anexos desta mensagem." : text;
        return replyContext + comments + request
                + knowledgeService.attachmentText(user.attachments);
    }

    boolean editQueuedMessage(Project project, Task task, String text) {
        ChatMessage message = QueuedMessages.userMessage(project, task);
        if (!QueuedMessages.pending(task) || task.resumeAfterQuota || message == null || text == null || text.length() > 20_000
                || (text.isBlank() && message.attachments.isEmpty())) return false;
        ChatThread chat = project.chat(task.chatId);
        if (chat == null) return false;
        message.text = text.trim();
        task.title = message.text.isBlank() ? "Analisar anexos" : shorten(message.text, 72);
        task.prompt = queuedPrompt(chat, message);
        task.updatedAt = WorkspaceData.now();
        save();
        if (data.activeProjectId.equals(project.id) && chatViewVisible()) refreshVisibleChat();
        return true;
    }

    boolean deleteQueuedMessage(Project project, Task task) {
        ChatMessage message = QueuedMessages.userMessage(project, task);
        ChatThread chat = project.chat(task.chatId);
        if (!QueuedMessages.pending(task) || chat == null) return false;
        if (task.resumeAfterQuota) {
            task.status = "Cancelada";
            task.updatedAt = WorkspaceData.now();
            chat.messages.add(ChatMessage.of("system", "", "Sistema", "Retomada automática cancelada para: " + task.title));
            save();
            if (data.activeProjectId.equals(project.id) && chatViewVisible()) refreshVisibleChat();
            return true;
        }
        if (message == null) return false;
        project.tasks.remove(task);
        chat.messages.removeIf(item -> item == message || ("system".equals(item.kind)
                && task.id.equals(item.taskId)));
        for (String attachment : message.attachments) {
            boolean referencedElsewhere = project.allMessages().stream()
                    .anyMatch(item -> item.attachments != null && item.attachments.contains(attachment));
            if (!referencedElsewhere) try { repository.discardAttachment(project.id, Path.of(attachment)); }
            catch (IOException ignored) { }
        }
        save();
        if (data.activeProjectId.equals(project.id) && chatViewVisible()) refreshVisibleChat();
        return true;
    }

    boolean moveQueuedMessage(Project project, Task task, String direction) {
        if (!QueuedMessages.move(project, task, direction)) return false;
        save();
        if (data.activeProjectId.equals(project.id) && chatViewVisible()) refreshVisibleChat();
        return true;
    }

    void editQueuedDialog(Project project, Task task) {
        ChatMessage message = QueuedMessages.userMessage(project, task);
        if (message == null || !QueuedMessages.pending(task) || task.resumeAfterQuota) return;
        Dialog<ButtonType> modal = dialog("Editar mensagem na fila");
        TextArea text = area(message.text, "Mensagem para o agente", 5);
        VBox content = new VBox(10, label("O destinatário e os anexos permanecem os mesmos.", "muted"), text);
        modal.getDialogPane().setContent(content);
        ButtonType saveType = modal.getDialogPane().getButtonTypes().stream()
                .filter(type -> type.getButtonData() == ButtonBar.ButtonData.OK_DONE).findFirst().orElseThrow();
        ((Button) modal.getDialogPane().lookupButton(saveType)).addEventFilter(ActionEvent.ACTION, event -> {
            if (!editQueuedMessage(project, task, text.getText())) {
                alert("Fila", "A mensagem já começou ou o texto está vazio. Informe até 20 mil caracteres.");
                event.consume();
            }
        });
        modal.showAndWait();
    }

    void showScheduledDialog(Project project, ChatThread chat, String draft) {
        String chatKey = project.id + ":" + chat.id;
        List<String> selectedFiles = new ArrayList<>(pendingAttachments.getOrDefault(chatKey, List.of()));
        List<String> stagedFiles = new ArrayList<>();
        boolean[] committed = { false };
        Dialog<ButtonType> modal = dialog("Mensagens agendadas");
        ButtonType scheduleAction = modal.getDialogPane().getButtonTypes().stream()
                .filter(type -> type.getButtonData() == ButtonBar.ButtonData.OK_DONE).findFirst().orElseThrow();
        Button scheduleButton = (Button) modal.getDialogPane().lookupButton(scheduleAction);
        scheduleButton.setText("Agendar");
        TextArea message = area(draft, "Mensagem que será enviada", 3);
        VBox attachmentRows = new VBox(5);
        Runnable updateAttachments = () -> {
            attachmentRows.getChildren().clear();
            for (String path : List.copyOf(selectedFiles)) {
                Label name = label(attachmentName(path), "chat-attachment-name");
                Button remove = button("✕", "chat-queue-action", () -> {
                    selectedFiles.remove(path);
                    if (stagedFiles.remove(path)) try {
                        repository.discardAttachment(project.id, Path.of(path));
                    } catch (IOException ignored) { }
                    attachmentRows.getChildren().removeIf(node -> path.equals(node.getUserData()));
                });
                HBox line = row(8, name, grow(), remove);
                line.setUserData(path);
                attachmentRows.getChildren().add(line);
            }
        };
        updateAttachments.run();
        Button addFiles = button("+ Adicionar arquivos", "outline-button", () -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Arquivos para a mensagem agendada");
            List<java.io.File> chosen = chooser.showOpenMultipleDialog(stage);
            if (chosen == null || chosen.isEmpty()) return;
            if (selectedFiles.size() + chosen.size() > 4) {
                alert("Anexos", "Escolha no máximo quatro arquivos por mensagem.");
                return;
            }
            try {
                long total = 0;
                for (String path : selectedFiles) total += Files.size(Path.of(path));
                for (java.io.File file : chosen) total += Files.size(file.toPath());
                if (total > 8_000_000) {
                    alert("Anexos", "Os arquivos da mensagem devem somar até 8 MB.");
                    return;
                }
                for (java.io.File file : chosen) {
                    String stored = repository.storeAttachment(project.id, file.toPath()).toString();
                    selectedFiles.add(stored);
                    stagedFiles.add(stored);
                }
                updateAttachments.run();
            } catch (IOException error) {
                alert("Anexos", "Não foi possível preparar os arquivos: " + error.getMessage());
            }
        });
        ComboBox<String> mode = new ComboBox<>();
        mode.getItems().addAll("Dia e horário", "Reset de 5 horas", "Reset semanal");
        mode.getSelectionModel().selectFirst();
        mode.setMaxWidth(Double.MAX_VALUE);
        DatePicker date = new DatePicker(LocalDate.now());
        date.getStyleClass().add("input-field");
        TextField time = field(LocalTime.now().plusHours(1).format(DateTimeFormatter.ofPattern("HH:mm")), "HH:mm");
        HBox dateTime = row(8, date, time);
        mode.valueProperty().addListener((obs, before, after) -> {
            boolean visible = mode.getSelectionModel().getSelectedIndex() == 0;
            dateTime.setVisible(visible);
            dateTime.setManaged(visible);
        });
        ComboBox<String> recipients = new ComboBox<>();
        project.agents.forEach(agent -> recipients.getItems().add(agent.name));
        Agent selected = chat.isPrivate() ? project.agent(chat.privateAgentId) : selectedChatAgent(project);
        if (selected != null) recipients.getSelectionModel().select(project.agents.indexOf(selected));
        recipients.setMaxWidth(Double.MAX_VALUE);
        recipients.setDisable(chat.isPrivate());
        VBox pending = new VBox(8);
        List<ScheduledMessage> entries = project.scheduledMessages.stream()
                .filter(item -> chat.id.equals(item.chatId)).sorted(Comparator.comparingLong(item -> item.createdAt)).toList();
        if (entries.isEmpty()) pending.getChildren().add(label("Nenhuma mensagem agendada nesta conversa.", "muted"));
        for (ScheduledMessage entry : entries) {
            Agent recipient = project.agent(entry.agentId);
            String destination = recipient == null ? "Agente removido" : recipient.name;
            String preview = entry.text.isBlank() ? entry.attachments.stream().map(this::attachmentName)
                    .reduce((first, next) -> first + ", " + next).orElse("Mensagem") : entry.text;
            Label detail = label(destination + " · " + scheduledWhen(entry) + "\n" + shorten(preview, 90)
                    + (entry.attachments.isEmpty() ? "" : "\n" + entry.attachments.size() + " anexo(s)")
                    + (entry.lastError.isBlank() ? "" : "\n" + entry.lastError), "muted");
            detail.setWrapText(true);
            Button cancel = button("Cancelar", "link-button", () -> {
                try {
                    scheduledMessages.cancel(project, entry,
                            path -> pendingAttachments.values().stream().anyMatch(files -> files.contains(path)));
                } catch (IOException error) {
                    alert("Agendamento", "Não foi possível cancelar: " + error.getMessage());
                    return;
                }
                pending.getChildren().removeIf(node -> node.getUserData() == entry);
                if (screen.equals("chat") && data.activeProjectId.equals(project.id)) show("chat");
            });
            HBox line = row(8, detail, grow(), cancel);
            line.setUserData(entry);
            pending.getChildren().add(line);
        }
        ScrollPane pendingScroll = scroll(pending);
        pendingScroll.setPrefHeight(Math.min(190, 42 + entries.size() * 62));
        VBox content = new VBox(10, label("MENSAGEM", "eyebrow"), message,
                label("ARQUIVOS", "eyebrow"), addFiles, attachmentRows,
                label("DESTINATÁRIO", "eyebrow"), recipients,
                label("ENVIAR", "eyebrow"), mode, dateTime,
                label("AGENDADAS NESTA CONVERSA", "eyebrow"), pendingScroll,
                label("O computador precisa estar ligado com o Maestro aberto. Se estiver fechado no horário, a mensagem será enviada ao reabrir.", "muted"));
        modal.getDialogPane().setContent(content);
        scheduleButton.addEventFilter(ActionEvent.ACTION, event -> {
            String text = message.getText().trim();
            int recipientIndex = recipients.getSelectionModel().getSelectedIndex();
            if ((text.isBlank() && selectedFiles.isEmpty()) || recipientIndex < 0) {
                alert("Agendamento", "Escreva uma mensagem ou anexe um arquivo e selecione um agente.");
                event.consume(); return;
            }
            try {
                long total = 0;
                for (String path : selectedFiles) total += Files.size(Path.of(path));
                if (selectedFiles.size() > 4 || total > 8_000_000)
                    throw new IOException("Use até quatro arquivos, somando no máximo 8 MB.");
            } catch (IOException error) {
                alert("Anexos", error.getMessage());
                event.consume(); return;
            }
            ScheduledMessage entry = new ScheduledMessage();
            entry.chatId = chat.id;
            entry.text = text;
            entry.attachments.addAll(selectedFiles);
            ChatMessage reply = replyDrafts.get(chatKey);
            entry.replyToMessageId = reply == null ? "" : reply.id;
            QuoteSelection quote = quoteDrafts.get(chatKey);
            if (reply != null && quote != null && reply.id.equals(quote.messageId())) {
                entry.replyText = quote.text();
                entry.replySelectionStart = quote.start();
                entry.replySelectionEnd = quote.end();
            }
            Agent recipient = project.agents.get(recipientIndex);
            if (!chat.isPrivate()) {
                Agent replyOwner = reply == null ? null : messageOwner(project, reply);
                if (replyOwner != null) recipient = replyOwner;
                Agent mentioned = ChatMentions.firstRecipient(project.agents, text);
                if (mentioned != null) recipient = mentioned;
            }
            entry.agentId = recipient.id;
            entry.kind = switch (mode.getSelectionModel().getSelectedIndex()) {
                case 1 -> "shortReset";
                case 2 -> "weeklyReset";
                default -> "time";
            };
            if ("time".equals(entry.kind)) {
                try {
                    LocalDateTime target = LocalDateTime.of(date.getValue(),
                            LocalTime.parse(time.getText().trim(), DateTimeFormatter.ofPattern("HH:mm")));
                    entry.dueAt = target.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
                } catch (RuntimeException error) {
                    alert("Agendamento", "Informe uma data e um horário válidos no formato HH:mm.");
                    event.consume(); return;
                }
                if (entry.dueAt <= System.currentTimeMillis()) {
                    alert("Agendamento", "Escolha uma data e um horário futuros.");
                    event.consume(); return;
                }
            }
            try { scheduledMessages.schedule(project, entry); }
            catch (IOException error) {
                alert("Agendamento", "Não foi possível salvar: " + error.getMessage());
                event.consume(); return;
            }
            committed[0] = true;
            List<String> composerFiles = pendingAttachments.get(chatKey);
            if (composerFiles != null) composerFiles.removeAll(selectedFiles);
            drafts.remove(chatKey);
            replyDrafts.remove(chatKey);
            quoteDrafts.remove(chatKey);
            if (screen.equals("chat") && data.activeProjectId.equals(project.id)) show("chat");
            processScheduledMessages();
        });
        modal.showAndWait();
        if (!committed[0]) for (String path : stagedFiles) try {
            repository.discardAttachment(project.id, Path.of(path));
        } catch (IOException ignored) { }
    }

    String scheduledWhen(ScheduledMessage entry) {
        if (entry.dueAt > 0) return Instant.ofEpochMilli(entry.dueAt)
                .atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
        return "shortReset".equals(entry.kind) ? "Aguardando horário do reset de 5 horas"
                : "Aguardando horário do reset semanal";
    }

    void processScheduledMessages() {
        long now = System.currentTimeMillis();
        if (screen.equals("chat") || data.codexQueueQuota.blocked()) refreshUsage(codexService.executable(), false);
        boolean needsUsage = false;
        for (Project project : data.projects) {
            for (ScheduledMessage entry : new ArrayList<>(project.scheduledMessages)) {
                if (entry.dueAt == 0) { needsUsage = true; continue; }
                if (entry.dueAt > now || now - entry.lastAttemptAt < 60_000) continue;
                ChatThread chat = project.chat(entry.chatId);
                Agent recipient = project.agent(entry.agentId);
                if (chat == null || recipient == null) {
                    entry.lastError = "Conversa ou agente não existe mais.";
                    entry.lastAttemptAt = now;
                    save(); continue;
                }
                if (entry.attachments.stream().anyMatch(path -> !Files.isRegularFile(Path.of(path)))) {
                    entry.lastError = "Um anexo não está mais disponível. Cancele e agende novamente.";
                    entry.lastAttemptAt = now;
                    save(); continue;
                }
                ChatMessage reply = chat.messages.stream().filter(item -> item.id.equals(entry.replyToMessageId))
                        .findFirst().orElse(null);
                project.scheduledMessages.remove(entry);
                try {
                    QuoteSelection quote = entry.replySelectionStart < 0 ? null
                            : new QuoteSelection(entry.replyToMessageId, entry.replySelectionStart,
                                    entry.replySelectionEnd, entry.replyText);
                    if (!sendChat(project, chat, recipient, entry.text, reply, true, entry.attachments, true, quote)) {
                        entry.lastError = "Aguardando pasta do projeto e conexão com o Codex.";
                        entry.lastAttemptAt = now;
                        project.scheduledMessages.add(entry);
                        save();
                    }
                } catch (RuntimeException error) {
                    entry.lastError = "Falha no envio: " + error.getMessage();
                    entry.lastAttemptAt = now;
                    project.scheduledMessages.add(entry);
                    save();
                }
            }
        }
        if (needsUsage) resolveScheduledResets(now);
    }

    void resolveScheduledResets(long now) {
        if (scheduledUsageLoading || now - scheduledUsageLastAttemptAt < 120_000) return;
        scheduledUsageLastAttemptAt = now;
        scheduledUsageLoading = true;
        String executable = codexService.executable();
        scheduleWorker.submit(() -> {
            CodexUsageService.UsageSnapshot snapshot = null;
            String error = "";
            try { snapshot = usageService.read(executable); }
            catch (IOException failure) { error = failure.getMessage(); }
            CodexUsageService.UsageSnapshot result = snapshot;
            String failure = error;
            Platform.runLater(() -> {
                scheduledUsageLoading = false;
                boolean changed = false;
                for (Project project : data.projects) for (ScheduledMessage entry : project.scheduledMessages) {
                    if (entry.dueAt > 0 || "time".equals(entry.kind)) continue;
                    CodexUsageService.Window window = result == null ? null
                            : "weeklyReset".equals(entry.kind) ? result.weeklyWindow() : result.shortWindow();
                    if (window != null && window.resetsAt() != null && window.resetsAt() * 1000 > System.currentTimeMillis()) {
                        entry.dueAt = window.resetsAt() * 1000;
                        entry.lastError = "";
                        changed = true;
                    } else {
                        entry.lastError = failure.isBlank() ? "Horário do reset indisponível no Codex." : failure;
                        changed = true;
                    }
                }
                if (changed) save();
            });
        });
    }

    void sendChat(Project project, ChatThread chat, Agent selected, String rawText) {
        sendChat(project, chat, selected, rawText, null);
    }

    void sendChat(Project project, ChatThread chat, Agent selected, String rawText,
                          ChatMessage replyTo) {
        sendChat(project, chat, selected, rawText, replyTo, false, List.of());
    }

    boolean sendChat(Project project, ChatThread chat, Agent selected, String rawText,
                             ChatMessage replyTo, boolean mobile, List<String> mobileAttachments) {
        return sendChat(project, chat, selected, rawText, replyTo, mobile, mobileAttachments, false);
    }

    boolean sendChat(Project project, ChatThread chat, Agent selected, String rawText,
                             ChatMessage replyTo, boolean mobile, List<String> mobileAttachments,
                             boolean fixedRecipient) {
        return sendChat(project, chat, selected, rawText, replyTo, mobile, mobileAttachments, fixedRecipient, null);
    }

    boolean sendChat(Project project, ChatThread chat, Agent selected, String rawText,
                             ChatMessage replyTo, boolean mobile, List<String> mobileAttachments,
                             boolean fixedRecipient, QuoteSelection quoteOverride) {
        return sendChat(project, chat, selected, rawText, replyTo, mobile, mobileAttachments,
                fixedRecipient, quoteOverride, false);
    }

    boolean sendChat(Project project, ChatThread chat, Agent selected, String rawText,
                             ChatMessage replyTo, boolean mobile, List<String> mobileAttachments,
                             boolean fixedRecipient, QuoteSelection quoteOverride, boolean preserveComposer) {
        return sendChat(project, chat, selected, rawText, replyTo, mobile, mobileAttachments,
                fixedRecipient, quoteOverride, preserveComposer, List.of());
    }

    boolean sendChat(Project project, ChatThread chat, Agent selected, String rawText,
                             ChatMessage replyTo, boolean mobile, List<String> mobileAttachments,
                             boolean fixedRecipient, QuoteSelection quoteOverride, boolean preserveComposer,
                             List<ChatAnnotation> annotations) {
        return sendChat(project, chat, selected, rawText, replyTo, mobile, mobileAttachments, fixedRecipient,
                quoteOverride, preserveComposer, annotations, false);
    }

    @Override boolean sendChat(Project project, ChatThread chat, Agent selected, String rawText,
                              ChatMessage replyTo, boolean mobile, List<String> mobileAttachments,
                              boolean fixedRecipient, QuoteSelection quoteOverride, boolean preserveComposer,
                              List<ChatAnnotation> annotations, boolean docked) {
        String text = rawText.trim();
        String chatKey = project.id + ":" + chat.id;
        List<String> files = new ArrayList<>(preserveComposer ? List.<String>of() : mobile ? mobileAttachments
                : pendingAttachments.getOrDefault(chatKey, List.of()));
        if (text.isBlank() && files.isEmpty() && annotations.isEmpty()) return false;
        if (project.folder.isBlank() || !Files.isDirectory(Path.of(project.folder))) {
            if (!mobile) alert("Pasta do projeto", "Vincule uma pasta válida em Configurações antes de enviar a tarefa.");
            return false;
        }
        if (!codexService.available()) {
            if (!mobile) alert("Codex", "Codex CLI não encontrado. Veja a tela Configurações.");
            return false;
        }
        if (chat.isCodex())
            return sendCodexChat(project, chat, text, replyTo, files, mobile, quoteOverride, preserveComposer,
                    annotations, docked);
        Agent recipient = ChatRecipientSelector.resolve(project, chat, selected, text,
                fixedRecipient, annotations);
        if (recipient == null) {
            if (!mobile) alert("Agente", chat.isPrivate() ? "Este agente não está mais no projeto."
                    : "Crie um agente para receber a mensagem.");
            return false;
        }
        if (!mobile && !docked) project.activeChatId = chat.id;
        ChatMessage user = ChatMessage.of("user", recipient.id, "Você → " + recipient.name, text);
        if (replyTo != null) {
            user.replyToMessageId = replyTo.id;
            user.replySender = replySender(replyTo);
            QuoteSelection selection = quoteOverride != null ? quoteOverride
                    : mobile ? null : quoteDrafts.get(chatKey);
            if (selection != null && replyTo.id.equals(selection.messageId())) {
                user.replyText = selection.text();
                user.replySelectionStart = selection.start();
                user.replySelectionEnd = selection.end();
            } else {
                user.replyText = shorten(replyExcerpt(replyTo), 240);
            }
        }
        user.attachments.addAll(files);
        annotations.stream().map(ChatAnnotation::copy).forEach(user.annotations::add);
        chat.messages.add(user);

        Task task = new Task();
        task.chatId = chat.id;
        task.title = text.isBlank() ? annotations.isEmpty() ? "Analisar anexos" : "Analisar anotações"
                : shorten(text, 72);
        task.agentId = recipient.id;
        task.prompt = queuedPrompt(chat, user);
        task.attachments.addAll(files);
        user.taskId = task.id;
        project.tasks.add(task);
        String recipientId = recipient.id;
        if (!mobile && !preserveComposer) {
            drafts.put(chatKey, "");
            if (replyTo != null) replyDrafts.remove(chatKey, replyTo);
            quoteDrafts.remove(chatKey);
            annotationDrafts.remove(chatKey);
            pendingAttachments.remove(chatKey);
        }

        if (hasPausedQueue(project, recipient)) {
            task.status = "Pausada";
            ChatMessage notice = ChatMessage.of("system", "", "Sistema",
                    "A nova tarefa de " + recipient.name + " ficou na fila pausada. Retome pela tela Tarefas.");
            notice.taskId = task.id;
            chat.messages.add(notice);
        } else if (data.codexQueueQuota.blocked() || !"disponível".equals(recipient.status)
                || project.tasks.stream().anyMatch(item -> item != task && recipientId.equals(item.agentId)
                && QueuedMessages.pending(item))) {
            task.status = "Na fila";
            ChatMessage notice = ChatMessage.of("system", "", "Sistema",
                    recipient.name + " receberá sua mensagem quando chegar a vez dela na fila.");
            notice.taskId = task.id;
            chat.messages.add(notice);
            if ("disponível".equals(recipient.status)) startNextQueuedTask(project, recipient);
        } else if (recipient.canEditFiles && "aprovar".equals(project.writePolicy)) {
            task.status = "Aguardando aprovação";
            Approval approval = new Approval();
            approval.taskId = task.id;
            approval.agentId = recipient.id;
            approval.title = "Permitir que " + recipient.name + " edite arquivos?";
            approval.detail = "Esta tarefa poderá alterar arquivos dentro da pasta do projeto: " + task.title;
            approval.actionPreview = project.folder;
            project.approvals.add(approval);
            addAgentMessage(project, chat, recipient,
                    ChatMessage.of("approval", approval.id, recipient.name, approval.title));
        } else {
            startTask(project, recipient, task, files);
        }
        save();
        refreshAfterSend(project, chat, mobile, docked);
        return true;
    }

    private boolean sendCodexChat(Project project, ChatThread chat, String text, ChatMessage replyTo,
                                  List<String> files, boolean mobile, QuoteSelection quoteOverride,
                                  boolean preserveComposer, List<ChatAnnotation> annotations, boolean docked) {
        String chatKey = project.id + ":" + chat.id;
        if (!mobile && !docked) project.activeChatId = chat.id;
        ChatMessage user = ChatMessage.of("user", ChatThread.CODEX_ID, "Você → Codex", text);
        if (replyTo != null) {
            user.replyToMessageId = replyTo.id;
            user.replySender = replySender(replyTo);
            QuoteSelection selection = quoteOverride != null ? quoteOverride
                    : mobile ? null : quoteDrafts.get(chatKey);
            if (selection != null && replyTo.id.equals(selection.messageId())) {
                user.replyText = selection.text();
                user.replySelectionStart = selection.start();
                user.replySelectionEnd = selection.end();
            } else user.replyText = shorten(replyExcerpt(replyTo), 240);
        }
        user.attachments.addAll(files);
        annotations.stream().map(ChatAnnotation::copy).forEach(user.annotations::add);
        chat.messages.add(user);
        Task task = new Task();
        task.chatId = chat.id;
        task.agentId = ChatThread.CODEX_ID;
        task.codexModel = chat.codexModel;
        task.codexSpeed = chat.codexSpeed;
        task.title = text.isBlank() ? annotations.isEmpty() ? "Analisar anexos" : "Analisar anotações"
                : shorten(text, 72);
        task.prompt = queuedPrompt(chat, user);
        task.attachments.addAll(files);
        user.taskId = task.id;
        project.tasks.add(task);
        if (!mobile && !preserveComposer) {
            drafts.put(chatKey, "");
            if (replyTo != null) replyDrafts.remove(chatKey, replyTo);
            quoteDrafts.remove(chatKey);
            annotationDrafts.remove(chatKey);
            pendingAttachments.remove(chatKey);
        }
        boolean busy = project.tasks.stream().anyMatch(item -> item != task && chat.id.equals(item.chatId)
                && ChatThread.CODEX_ID.equals(item.agentId)
                && List.of("Em andamento", "Na fila", "Pausada", "Interrompendo", "Aguardando aprovação")
                .contains(item.status));
        if (busy) {
            task.status = "Na fila";
            chat.messages.add(ChatMessage.of("system", "", "Sistema", "Mensagem na fila deste chat Codex."));
            startNextCodexTask(project, chat);
        } else dispatchCodexTask(project, chat, task);
        save();
        refreshAfterSend(project, chat, mobile, docked);
        return true;
    }

    private void refreshAfterSend(Project project, ChatThread chat, boolean mobile, boolean docked) {
        if (docked || (mobile && "files".equals(screen) && data.activeProjectId.equals(project.id))) {
            refreshVisibleChat();
        } else if (!mobile || ("chat".equals(screen) && data.activeProjectId.equals(project.id)
                && project.activeChatId.equals(chat.id))) {
            show("chat");
        }
    }

    void startNextCodexTask(Project project, ChatThread chat) {
        if (data.codexQueueQuota.blocked() || project.tasks.stream().anyMatch(item -> chat.id.equals(item.chatId)
                && ChatThread.CODEX_ID.equals(item.agentId)
                && List.of("Em andamento", "Interrompendo", "Pausada", "Aguardando aprovação")
                .contains(item.status))) return;
        Task task = QueuedMessages.next(project, ChatThread.CODEX_ID, chat.id);
        if (task != null && !taskRuns.containsKey(task.id)) dispatchCodexTask(project, chat, task);
    }

    private void dispatchCodexTask(Project project, ChatThread chat, Task task) {
        if (parkWhileQuotaBlocked(task)) return;
        if (chat.codexCanEditFiles && "aprovar".equals(project.writePolicy)
                && project.approvals.stream().noneMatch(item -> task.id.equals(item.taskId)
                && ChatThread.CODEX_ID.equals(item.agentId) && "Aprovado".equals(item.status))) {
            task.status = "Aguardando aprovação";
            Approval approval = new Approval();
            approval.taskId = task.id;
            approval.agentId = ChatThread.CODEX_ID;
            approval.title = "Permitir que o Codex edite arquivos nesta tarefa?";
            approval.detail = "O Codex poderá alterar arquivos dentro da pasta do projeto: " + task.title;
            approval.actionPreview = project.folder;
            project.approvals.add(approval);
            ChatMessage request = ChatMessage.of("approval", approval.id, "Codex", approval.title);
            request.taskId = task.id;
            chat.messages.add(request);
            return;
        }
        startCodexTask(project, chat, task);
    }

    private void startCodexTask(Project project, ChatThread chat, Task task) {
        if (parkWhileQuotaBlocked(task)) return;
        beginCodexAttempt(chat, task);
        Agent codex = Agent.template("Codex", "Assistente direto do projeto", "", "#a3a3a1",
                chat.codexCanEditFiles && !"bloquear".equals(project.writePolicy));
        if (task.codexModel == null) task.codexModel = chat.codexModel;
        if (task.codexSpeed == null) task.codexSpeed = chat.codexSpeed;
        codex.model = task.codexModel;
        String knowledge = knowledgeService.retrieve(project, task.prompt, ChatThread.CODEX_ID);
        String context = sharedProjectContext.build(project, chat, task)
                + (chat.codexMayReadOtherChats ? "\n"
                + codexConversationContext.build(project, chat, task.prompt) : "");
        String sessionId = task.resumeAfterQuota ? task.quotaSessionId : chat.codexSessionId;
        String checkpoint = task.resumeAfterQuota ? CodexContinuation.checkpoint(chat, task) : "";
        CompletableFuture<Void> run = CompletableFuture.runAsync(() -> codexService.run(project, codex, task,
                knowledge, context, new ArrayList<>(task.attachments), sessionId, checkpoint,
                update -> Platform.runLater(() -> {
                    if (!"Em andamento".equals(task.status)) return;
                    switch (update.kind()) {
                        case "session" -> {
                            if (!update.sessionId().isBlank()) chat.codexSessionId = update.sessionId();
                            recordContinuationSession(task, update);
                        }
                        case "activity", "note", "progress", "status" -> {
                            task.progress = Math.max(task.progress, 25);
                            ChatMessage note = ChatMessage.of("progress", ChatThread.CODEX_ID, "Codex", update.text());
                            note.taskId = task.id;
                            note.progressType = update.kind().equals("note") ? "note" : "activity";
                            chat.messages.add(note);
                            List<ChatMessage> notes = chat.messages.stream().filter(message ->
                                    "progress".equals(message.kind) && task.id.equals(message.taskId)).toList();
                            if (notes.size() > 40) chat.messages.remove(notes.getFirst());
                        }
                        case "complete" -> {
                            task.status = "Concluída";
                            task.resumeAfterQuota = false;
                            task.progress = 100;
                            ChatMessage answer = ChatMessage.of("agent", ChatThread.CODEX_ID, "Codex", update.text());
                            answer.taskId = task.id;
                            chat.messages.add(answer);
                            chat.unseenCompletionIds.add(answer.id);
                            agentMessageSound.playMessage();
                            startNextCodexTask(project, chat);
                        }
                        case "error" -> {
                            task.status = "Falhou";
                            chat.messages.add(ChatMessage.of("error", ChatThread.CODEX_ID, "Codex", update.text()));
                            startNextCodexTask(project, chat);
                        }
                        case "quota" -> waitForQuotaRenewal(chat, task, update);
                        default -> { }
                    }
                    task.updatedAt = WorkspaceData.now();
                    save();
                    Project current = project();
                    if (current != null && chatViewVisible()
                            && ("quota".equals(update.kind()) || current.id.equals(project.id))) refreshVisibleChat();
                })), workers);
        taskRuns.put(task.id, run);
        run.whenComplete((ignored, failure) -> Platform.runLater(() -> {
            taskRuns.remove(task.id, run);
            if (task.resumeAfterQuota && "Na fila".equals(task.status) && !data.codexQueueQuota.blocked()) {
                resumeQueuedTasks();
                return;
            }
            if (failure != null && "Em andamento".equals(task.status)) {
                task.status = "Falhou";
                chat.messages.add(ChatMessage.of("error", ChatThread.CODEX_ID, "Codex",
                        "Falha inesperada: " + failure.getMessage()));
                startNextCodexTask(project, chat);
                save();
                if (project() != null && project().id.equals(project.id) && chatViewVisible()) refreshVisibleChat();
            }
        }));
    }

    void addAgentMessage(Project project, ChatThread chat, Agent agent, ChatMessage message) {
        addAgentMessage(project, chat, agent, message, false);
    }

    void addAgentMessage(Project project, ChatThread chat, Agent agent, ChatMessage message,
                                 boolean completed) {
        chat.messages.add(message);
        if (completed) {
            chat.unseenCompletionIds.add(message.id);
            agentMessageSound.playCompletion();
        }
        else agentMessageSound.playMessage();
        if (pushNotifications != null) pushNotifications.message(project, chat, agent, message, completed);
    }

    void delegateAgentMessage(Project project, ChatThread chat, ChatMessage source, boolean automatic) {
        if (chat.isPrivate() || !"agent".equals(source.kind)
                || project.tasks.stream().anyMatch(task -> source.id.equals(task.delegatedFromMessageId))) return;
        Agent sender = project.agent(source.agentId);
        List<Agent> sequence = handoffSequence(project, source);
        Agent recipient = sequence.isEmpty() ? null : sequence.getFirst();
        if (sender == null || recipient == null) return;
        Task parent = project.task(source.taskId);
        int depth = parent == null ? 1 : parent.delegationDepth + 1;
        if (automatic && depth > MAX_AUTOMATIC_HANDOFFS) {
            chat.messages.add(ChatMessage.of("system", "", "Sistema",
                    "A sequência automática chegou a " + MAX_AUTOMATIC_HANDOFFS
                            + " encaminhamentos. Use o botão na resposta para continuar."));
            return;
        }
        if (project.folder.isBlank() || !Files.isDirectory(Path.of(project.folder)) || !codexService.available()) {
            chat.messages.add(ChatMessage.of("error", recipient.id, "Sistema",
                    "Não foi possível encaminhar para " + recipient.name
                            + ": confira a pasta do projeto e a conexão com o Codex."));
            if (!automatic) { save(); show(screen); }
            return;
        }

        Task task = new Task();
        task.chatId = chat.id;
        task.agentId = recipient.id;
        task.delegatedFromMessageId = source.id;
        task.delegationDepth = depth;
        sequence.stream().skip(1).map(agent -> agent.id).forEach(task.followupAgentIds::add);
        String sourceText = source.text == null ? "" : source.text;
        task.title = "De " + sender.name + " para " + recipient.name + ": " + shorten(sourceText, 52);
        String originalPlan = parent != null && parent.handoffPlan != null && !parent.handoffPlan.isBlank()
                ? parent.handoffPlan : sourceText;
        task.handoffPlan = originalPlan.length() > 18_000 ? originalPlan.substring(0, 18_000) : originalPlan;
        String recent = sourceText.length() > 12_000 ? sourceText.substring(0, 12_000) : sourceText;
        task.prompt = "O agente " + sender.name + " encaminhou esta tarefa para você na conversa '"
                + chat.name + "'. Execute agora a sua etapa como " + recipient.name
                + ". Use o contexto compartilhado para entender o pedido original e o trabalho anterior. "
                + "Ao concluir, relate o resultado no chat. As próximas etapas já estão programadas em sequência; "
                + "não é preciso mencionar esses agentes de novo para iniciá-las.\n\nPlano original:\n"
                + task.handoffPlan + (sourceText.equals(task.handoffPlan) ? ""
                : "\n\nResultado mais recente de " + sender.name + ":\n" + recent);
        project.tasks.add(task);
        ChatMessage notice = ChatMessage.of("system", "", "Sistema",
                sender.name + " encaminhou uma tarefa para @" + recipient.name + ".");
        notice.taskId = task.id;
        chat.messages.add(notice);
        dispatchDelegatedTask(project, recipient, task);
        if (!automatic) { save(); show(screen); }
    }

    Agent nextHandoffRecipient(Project project, ChatMessage source) {
        List<Agent> sequence = handoffSequence(project, source);
        return sequence.isEmpty() ? null : sequence.getFirst();
    }

    List<Agent> handoffSequence(Project project, ChatMessage source) {
        Agent sender = project.agent(source.agentId);
        if (sender == null) return List.of();
        List<Agent> sequence = new ArrayList<>(AgentHandoff.recipients(project, sender, source.text));
        Task parent = project.task(source.taskId);
        if (parent != null && parent.followupAgentIds != null) {
            for (String id : parent.followupAgentIds) {
                Agent planned = project.agent(id);
                if (planned != null && !planned.id.equals(sender.id)
                        && sequence.stream().noneMatch(existing -> existing.id.equals(planned.id)))
                    sequence.add(planned);
            }
        }
        return sequence;
    }

    void dispatchDelegatedTask(Project project, Agent agent, Task task) {
        ChatThread chat = project.chatFor(task);
        task.updatedAt = WorkspaceData.now();
        if (hasPausedQueue(project, agent)) {
            task.status = "Pausada";
            chat.messages.add(ChatMessage.of("system", "", "Sistema",
                    "A fila de " + agent.name + " está pausada. Retome pela tela Tarefas quando quiser."));
            return;
        }
        if (parkWhileQuotaBlocked(task)) return;
        if (!"disponível".equals(agent.status)) {
            task.status = "Na fila";
            chat.messages.add(ChatMessage.of("system", "", "Sistema",
                    agent.name + " está ocupado; a tarefa entrará em andamento quando ele terminar."));
            return;
        }
        boolean approved = project.approvals.stream().anyMatch(approval -> task.id.equals(approval.taskId)
                && "Aprovado".equals(approval.status));
        if (agent.canEditFiles && "aprovar".equals(project.writePolicy) && !approved) {
            task.status = "Aguardando aprovação";
            Approval approval = new Approval();
            approval.taskId = task.id;
            approval.agentId = agent.id;
            approval.title = "Permitir que " + agent.name + " edite arquivos?";
            approval.detail = task.delegatedFromMessageId == null || task.delegatedFromMessageId.isBlank()
                    ? "Tarefa enviada no chat: " + task.title
                    : "Tarefa encaminhada por outro agente: " + task.title;
            approval.actionPreview = project.folder;
            project.approvals.add(approval);
            addAgentMessage(project, chat, agent,
                    ChatMessage.of("approval", approval.id, agent.name, approval.title));
            return;
        }
        startTask(project, agent, task, task.attachments == null ? List.of() : task.attachments);
    }

    void startNextQueuedTask(Project project, Agent agent) {
        if (data.codexQueueQuota.blocked() || !"disponível".equals(agent.status) || hasPausedQueue(project, agent)
                || project.tasks.stream().anyMatch(task -> agent.id.equals(task.agentId) && task.resumeAfterQuota
                        && "Aguardando aprovação".equals(task.status))) return;
        Task task = QueuedMessages.next(project, agent.id, "");
        if (task != null && !taskRuns.containsKey(task.id)) dispatchDelegatedTask(project, agent, task);
    }

    boolean hasPausedQueue(Project project, Agent agent) {
        return project.tasks.stream().anyMatch(task -> agent.id.equals(task.agentId)
                && "Pausada".equals(task.status));
    }

    boolean observeQueueUsage(CodexUsageService.UsageSnapshot snapshot, long requestedAt, long now) {
        boolean wasBlocked = data.codexQueueQuota.blocked();
        if (!data.codexQueueQuota.observe(snapshot, requestedAt, now)) return false;
        save();
        if (wasBlocked && !data.codexQueueQuota.blocked()) resumeQueuedTasks();
        return true;
    }

    private boolean parkWhileQuotaBlocked(Task task) {
        if (!data.codexQueueQuota.blocked()) return false;
        task.status = "Na fila";
        task.updatedAt = WorkspaceData.now();
        return true;
    }

    private void waitForQuotaRenewal(ChatThread chat, Task task, CodexService.Event event) {
        boolean firstHold = data.codexQueueQuota.holdAfterFailure(System.currentTimeMillis(), event.quotaResetAt());
        task.status = "Na fila";
        task.resumeAfterQuota = true;
        // A failed new session must not point to an unrelated, older turn.
        task.quotaSessionId = event.sessionId();
        ChatMessage notice = ChatMessage.of("system", "", "Sistema",
                "A tarefa foi interrompida pelo limite do Codex e será retomada quando ele renovar.");
        notice.taskId = task.id;
        chat.messages.add(notice);
        if (firstHold) refreshUsage(codexService.executable(), true);
    }

    private void beginCodexAttempt(ChatThread chat, Task task) {
        task.status = "Em andamento";
        task.progress = task.resumeAfterQuota ? Math.max(10, task.progress) : 10;
        task.updatedAt = WorkspaceData.now();
        if (!task.resumeAfterQuota) return;
        ChatMessage notice = ChatMessage.of("system", "", "Sistema", "Retomando a tarefa: " + task.title);
        notice.taskId = task.id;
        chat.messages.add(notice);
    }

    private void recordContinuationSession(Task task, CodexService.Event event) {
        if (task.resumeAfterQuota && !event.sessionId().isBlank()) task.quotaSessionId = event.sessionId();
    }

    void resumeQueuedTasks() {
        if (data.codexQueueQuota.blocked()) return;
        boolean resumed = false;
        for (Project project : data.projects) {
            if (project.folder.isBlank() || !Files.isDirectory(Path.of(project.folder))) continue;
            for (Agent agent : project.agents) {
                Task queued = QueuedMessages.next(project, agent.id, "");
                if (queued == null) continue;
                startNextQueuedTask(project, agent);
                resumed |= !"Na fila".equals(queued.status);
            }
            for (ChatThread chat : project.chats) {
                if (!chat.isCodex()) continue;
                Task queued = QueuedMessages.next(project, ChatThread.CODEX_ID, chat.id);
                if (queued == null) continue;
                startNextCodexTask(project, chat);
                resumed |= !"Na fila".equals(queued.status);
            }
        }
        if (resumed) {
            save();
            refreshTaskScreen();
        }
    }

    void approve(Project project, Approval approval) {
        if (!approval.status.equals("Pendente")) return;
        approval.status = "Aprovado";
        Task task = project.task(approval.taskId);
        if (task != null && ChatThread.CODEX_ID.equals(approval.agentId)) {
            startCodexTask(project, project.chatFor(task), task);
            save();
            refreshTaskScreen();
            return;
        }
        Agent agent = project.agent(approval.agentId);
        if (task != null && agent != null) {
            if (hasPausedQueue(project, agent)) {
                task.status = "Pausada";
                task.updatedAt = WorkspaceData.now();
                project.chatFor(task).messages.add(ChatMessage.of("system", "", "Sistema",
                        "A tarefa foi aprovada e ficou na fila pausada de " + agent.name + "."));
            } else if (!"disponível".equals(agent.status)) {
                task.status = "Na fila";
                task.updatedAt = WorkspaceData.now();
                project.chatFor(task).messages.add(ChatMessage.of("system", "", "Sistema",
                        "A tarefa foi aprovada e aguarda " + agent.name + " terminar o trabalho atual."));
            } else {
                startTask(project, agent, task,
                        task.attachments == null ? List.of() : task.attachments);
            }
        }
        save();
        refreshTaskScreen();
    }

    void reject(Project project, Approval approval) {
        if (!approval.status.equals("Pendente")) return;
        approval.status = "Negado";
        Task task = project.task(approval.taskId);
        if (task != null) { task.status = "Cancelada"; task.updatedAt = WorkspaceData.now(); }
        project.chatFor(task).messages.add(ChatMessage.of("system", "", "Sistema",
                "Você negou a tarefa: " + approval.title));
        Agent agent = project.agent(approval.agentId);
        if (agent != null) startNextQueuedTask(project, agent);
        else if (task != null && ChatThread.CODEX_ID.equals(approval.agentId))
            startNextCodexTask(project, project.chatFor(task));
        save();
        refreshTaskScreen();
    }


    QuestionPayload parseQuestion(String answer) {
        if (answer == null) return null;
        String opening = "<maestro-question>";
        String closing = "</maestro-question>";
        int start = answer.lastIndexOf(opening);
        if (start < 0) return null;
        int end = answer.indexOf(closing, start + opening.length());
        if (end < 0 || !answer.substring(end + closing.length()).isBlank()) return null;
        String json = answer.substring(start + opening.length(), end).trim();
        if (json.length() > 8_000) return null;
        try {
            JsonObject object = JsonParser.parseString(json).getAsJsonObject();
            String question = object.get("question").getAsString().trim();
            JsonArray options = object.getAsJsonArray("options");
            if (question.isBlank() || options == null || options.size() < 2 || options.size() > 4) return null;
            List<QuestionChoice> choices = new ArrayList<>();
            for (JsonElement element : options) {
                JsonObject item = element.getAsJsonObject();
                String title = item.get("title").getAsString().trim();
                String description = item.has("description") ? item.get("description").getAsString().trim() : "";
                if (title.isBlank()) return null;
                choices.add(new QuestionChoice(title, description));
            }
            int recommended = object.has("recommended") ? object.get("recommended").getAsInt() : 0;
            recommended = Math.max(0, Math.min(choices.size() - 1, recommended));
            return new QuestionPayload(answer.substring(0, start).trim(), question, choices, recommended);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    void answerQuestion(Project project, Approval question, boolean skip) {
        answerQuestion(project, question, skip, false);
    }

    void answerQuestion(Project project, Approval question, boolean skip, boolean mobile) {
        if (!"Pendente".equals(question.status)) return;
        Agent agent = project.agent(question.agentId);
        if (agent == null) {
            if (!mobile) alert("Pergunta", "O agente desta pergunta não está mais no projeto.");
            return;
        }
        String response;
        if (skip) {
            response = "Pode prosseguir sem minha escolha. Explique qual caminho adotou.";
        } else if (question.selectedChoice >= question.choices.size()) {
            response = question.responseDraft.trim();
        } else {
            int index = Math.max(0, Math.min(question.choices.size() - 1, question.selectedChoice));
            response = question.choices.get(index).title;
        }
        if (response.isBlank()) {
            if (!mobile) alert("Pergunta", "Escreva uma resposta antes de enviar.");
            return;
        }
        String previousScreen = screen;
        Task waiting = project.task(question.taskId);
        ChatThread chat = project.chatFor(waiting);
        int before = chat.messages.size();
        String previousStatus = question.status;
        String previousResponse = question.response;
        question.status = skip ? "Ignorada" : "Respondida";
        question.response = response;
        String previousTaskStatus = waiting == null ? "" : waiting.status;
        int previousTaskProgress = waiting == null ? 0 : waiting.progress;
        String previousTaskUpdate = waiting == null ? "" : waiting.updatedAt;
        if (waiting != null && "Aguardando resposta".equals(waiting.status)) {
            waiting.status = "Concluída";
            waiting.progress = 100;
            waiting.updatedAt = WorkspaceData.now();
        }
        sendChat(project, chat, agent, "@" + agent.name + " Resposta à pergunta '" + question.title + "': " + response,
                null, mobile, List.of(), false, null, true, List.of(), previousScreen.equals("files"));
        if (chat.messages.size() == before) {
            question.status = previousStatus;
            question.response = previousResponse;
            if (waiting != null) {
                waiting.status = previousTaskStatus;
                waiting.progress = previousTaskProgress;
                waiting.updatedAt = previousTaskUpdate;
            }
            return;
        }
        chat.messages.stream().skip(before).filter(message -> "user".equals(message.kind))
                .findFirst().ifPresent(chat.messages::remove);
        save();
        if (!mobile && !previousScreen.equals("files")) show(previousScreen);
    }

    void startTask(Project project, Agent agent, Task task, List<String> attachments) {
        if (parkWhileQuotaBlocked(task)) return;
        ChatThread chat = project.chatFor(task);
        Task previousTask = project.tasks.stream()
                .filter(item -> agent.id.equals(item.agentId) && chat.id.equals(item.chatId)
                        && !task.id.equals(item.id))
                .reduce((first, second) -> second).orElse(null);
        if (previousTask != null && "Falhou".equals(previousTask.status)) agent.chatSessions.remove(chat.id);
        if (task.codexSpeed == null) task.codexSpeed = agent.codexSpeed;
        beginCodexAttempt(chat, task);
        agent.status = agent.canEditFiles && !"bloquear".equals(project.writePolicy) ? "trabalhando" : "lendo";
        String context = knowledgeService.retrieve(project, task.prompt, agent.id);
        String sharedContext = sharedProjectContext.build(project, chat, task);
        String chatSessionId = task.resumeAfterQuota ? task.quotaSessionId : agent.chatSessions.getOrDefault(chat.id, "");
        String checkpoint = task.resumeAfterQuota ? CodexContinuation.checkpoint(chat, task) : "";
        List<String> copiedAttachments = new ArrayList<>(attachments);
        CompletableFuture<Void> run = CompletableFuture.runAsync(() -> codexService.run(project, agent, task, context, sharedContext,
                copiedAttachments, chatSessionId, checkpoint,
                event -> Platform.runLater(() -> {
                    if (!"Em andamento".equals(task.status)) return;
                    switch (event.kind()) {
                        case "session" -> {
                            if (!event.sessionId().isBlank()) agent.chatSessions.put(chat.id, event.sessionId());
                            recordContinuationSession(task, event);
                        }
                        case "activity", "note", "progress", "status" -> {
                            task.progress = Math.max(task.progress, 25);
                            ChatMessage update = ChatMessage.of("progress", agent.id, agent.name, event.text());
                            update.taskId = task.id;
                            update.progressType = event.kind().equals("note") ? "note" : "activity";
                            addAgentMessage(project, chat, agent, update);
                            List<ChatMessage> previous = chat.messages.stream()
                                    .filter(message -> message.kind.equals("progress") && task.id.equals(message.taskId))
                                    .toList();
                            if (previous.size() > 40) chat.messages.remove(previous.getFirst());
                        }
                        case "complete" -> {
                            BoardAgentActions.Result boardResult = boardAgentActions.apply(project, event.text());
                            QuestionPayload question = parseQuestion(boardResult.visibleText());
                            task.status = question == null ? "Concluída" : "Aguardando resposta";
                            task.resumeAfterQuota = false;
                            task.progress = question == null ? 100 : 90;
                            agent.status = "disponível";
                            for (String change : boardResult.changes())
                                chat.messages.add(ChatMessage.of("system", agent.id, "Quadro", agent.name + " moveu " + change));
                            for (String error : boardResult.errors())
                                chat.messages.add(ChatMessage.of("system", agent.id, "Quadro", error));
                            if (question == null) {
                                ChatMessage answer = ChatMessage.of("agent", agent.id, agent.name, boardResult.visibleText());
                                answer.taskId = task.id;
                                addAgentMessage(project, chat, agent, answer, true);
                                delegateAgentMessage(project, chat, answer, true);
                                startNextQueuedTask(project, agent);
                            } else {
                                if (!question.preface().isBlank()) {
                                    ChatMessage preface = ChatMessage.of("agent", agent.id, agent.name,
                                            question.preface());
                                    preface.taskId = task.id;
                                    addAgentMessage(project, chat, agent, preface);
                                }
                                Approval request = new Approval();
                                request.kind = "question";
                                request.taskId = task.id;
                                request.agentId = agent.id;
                                request.title = question.question();
                                request.choices.addAll(question.choices());
                                request.recommendedChoice = question.recommended();
                                request.selectedChoice = question.recommended();
                                project.approvals.add(request);
                                addAgentMessage(project, chat, agent,
                                        ChatMessage.of("approval", request.id, agent.name, request.title));
                            }
                        }
                        case "error" -> {
                            task.status = "Falhou";
                            agent.status = "disponível";
                            chat.messages.add(ChatMessage.of("error", agent.id, "Codex", event.text()));
                            startNextQueuedTask(project, agent);
                        }
                        case "quota" -> {
                            agent.status = "disponível";
                            waitForQuotaRenewal(chat, task, event);
                        }
                        default -> { }
                    }
                    task.updatedAt = WorkspaceData.now();
                    save();
                    if (project() != null && (project().id.equals(project.id)
                            || "quota".equals(event.kind()) && chatViewVisible())) refreshTaskScreen();
                })), workers);
        taskRuns.put(task.id, run);
        run.whenComplete((ignored, failure) -> Platform.runLater(() -> {
            taskRuns.remove(task.id, run);
            if (task.resumeAfterQuota && "Na fila".equals(task.status) && !data.codexQueueQuota.blocked()) {
                resumeQueuedTasks();
                return;
            }
            if (failure != null && "Em andamento".equals(task.status)) {
                task.status = "Falhou";
                task.updatedAt = WorkspaceData.now();
                agent.status = "disponível";
                chat.messages.add(ChatMessage.of("error", agent.id, "Codex",
                        "Falha inesperada ao executar a tarefa: " + failure.getMessage()));
                startNextQueuedTask(project, agent);
                save();
                if (project() != null && project().id.equals(project.id)) refreshTaskScreen();
            }
        }));
    }

    void refreshTaskScreen() {
        if (chatViewVisible()) refreshVisibleChat();
        else show(screen);
    }

    private boolean chatViewVisible() { return "chat".equals(screen) || "files".equals(screen); }

}
