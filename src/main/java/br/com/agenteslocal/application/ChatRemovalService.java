package br.com.agenteslocal.application;

import br.com.agenteslocal.data.WorkspaceRepository;
import br.com.agenteslocal.model.WorkspaceData;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.ChatThread;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.model.WorkspaceData.Task;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

public final class ChatRemovalService {
    private ChatRemovalService() {}

    public static boolean inUse(Project project, ChatThread chat, Predicate<String> running) {
        return project.tasks.stream().anyMatch(task -> chat.id.equals(task.chatId)
                && (running.test(task.id) || "Em andamento".equals(task.status) || "Interrompendo".equals(task.status)));
    }

    public static void remove(WorkspaceRepository repository, WorkspaceData workspace, Project project,
                              ChatThread chat, boolean delete, List<String> draftAttachments,
                              Predicate<String> usedByOtherDrafts) throws IOException {
        var previousChats = project.chats;
        var previousMessages = chat.messages;
        var previousCompletions = chat.unseenCompletionIds;
        var previousTasks = project.tasks;
        var previousApprovals = project.approvals;
        var previousScheduled = project.scheduledMessages;
        String previousActive = project.activeChatId;
        String previousFileChat = project.fileChatId;
        String previousCodexSession = chat.codexSessionId;
        Map<Agent, String> previousAgentSessions = new HashMap<>();

        Set<String> removedAttachments = new HashSet<>(draftAttachments);
        previousMessages.forEach(message -> addAttachments(removedAttachments, message.attachments));
        Set<String> removedTaskIds = new HashSet<>();
        for (Task task : previousTasks) {
            if (!chat.id.equals(task.chatId)) continue;
            removedTaskIds.add(task.id);
            addAttachments(removedAttachments, task.attachments);
        }
        previousScheduled.stream().filter(message -> chat.id.equals(message.chatId))
                .forEach(message -> addAttachments(removedAttachments, message.attachments));

        chat.messages = new ArrayList<>();
        chat.unseenCompletionIds = new HashSet<>();
        chat.codexSessionId = "";
        for (Agent agent : project.agents) {
            if (agent.chatSessions.containsKey(chat.id))
                previousAgentSessions.put(agent, agent.chatSessions.remove(chat.id));
        }
        project.tasks = new ArrayList<>(previousTasks);
        project.tasks.removeIf(task -> removedTaskIds.contains(task.id));
        project.approvals = new ArrayList<>(previousApprovals);
        project.approvals.removeIf(approval -> removedTaskIds.contains(approval.taskId));
        project.scheduledMessages = new ArrayList<>(previousScheduled);
        project.scheduledMessages.removeIf(message -> chat.id.equals(message.chatId));
        if (delete) {
            project.chats = new ArrayList<>(previousChats);
            project.chats.remove(chat);
            if (project.chats.isEmpty()) {
                ChatThread replacement = new ChatThread();
                replacement.name = "Chat principal";
                project.chats.add(replacement);
            }
            if (chat.id.equals(previousActive)) project.activeChatId = project.activeChat().id;
            if (chat.id.equals(previousFileChat)) project.fileChatId = project.activeChat().id;
        }
        try {
            repository.save(workspace);
        } catch (IOException | RuntimeException error) {
            project.chats = previousChats;
            project.tasks = previousTasks;
            project.approvals = previousApprovals;
            project.scheduledMessages = previousScheduled;
            project.activeChatId = previousActive;
            project.fileChatId = previousFileChat;
            chat.messages = previousMessages;
            chat.unseenCompletionIds = previousCompletions;
            chat.codexSessionId = previousCodexSession;
            previousAgentSessions.forEach((agent, session) -> agent.chatSessions.put(chat.id, session));
            throw error;
        }

        if (removedAttachments.isEmpty()) return;
        project.allMessages().forEach(message -> keepAttachments(removedAttachments, message.attachments));
        project.tasks.forEach(task -> keepAttachments(removedAttachments, task.attachments));
        project.scheduledMessages.forEach(message -> keepAttachments(removedAttachments, message.attachments));
        for (String path : removedAttachments) {
            if (path == null || path.isBlank() || usedByOtherDrafts.test(path)) continue;
            try {
                repository.discardAttachment(project.id, Path.of(path));
            } catch (IOException | InvalidPathException | SecurityException ignored) {
                // The conversation change has already been saved.
            }
        }
    }

    private static void addAttachments(Set<String> paths, List<String> attachments) {
        if (attachments != null) paths.addAll(attachments);
    }

    private static void keepAttachments(Set<String> paths, List<String> attachments) {
        if (attachments != null) paths.removeAll(attachments);
    }
}
