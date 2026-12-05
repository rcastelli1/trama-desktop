package br.com.agenteslocal.chat;

import br.com.agenteslocal.model.WorkspaceData.ChatMessage;
import br.com.agenteslocal.model.WorkspaceData.ChatThread;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.model.WorkspaceData.Task;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** The order in Project.tasks is the execution order for each agent's pending work. */
public final class QueuedMessages {
    private QueuedMessages() { }

    public static boolean pending(Task task) {
        return "Na fila".equals(task.status) || "Pausada".equals(task.status);
    }

    public static List<Task> list(Project project) {
        return project.tasks.stream().filter(QueuedMessages::pending)
                .sorted(Comparator.comparing(task -> !task.resumeAfterQuota)).toList();
    }

    public static List<Task> forChat(Project project, ChatThread chat) {
        return list(project).stream().filter(task -> chat.id.equals(task.chatId)).toList();
    }

    public static Task next(Project project, String agentId, String chatId) {
        Task first = null;
        for (Task task : project.tasks) {
            if (!"Na fila".equals(task.status) || !agentId.equals(task.agentId)) continue;
            if (ChatThread.CODEX_ID.equals(agentId) && !chatId.equals(task.chatId)) continue;
            if (task.resumeAfterQuota) return task;
            if (first == null) first = task;
        }
        return first;
    }

    public static ChatMessage userMessage(Project project, Task task) {
        ChatThread chat = project.chat(task.chatId);
        if (chat == null) return null;
        return chat.messages.stream().filter(message -> "user".equals(message.kind)
                && task.id.equals(message.taskId)).findFirst().orElse(null);
    }

    public static boolean move(Project project, Task task, String direction) {
        if (!pending(task) || task.resumeAfterQuota) return false;
        int current = project.tasks.indexOf(task);
        if (current < 0) return false;
        int position = current;
        if ("up".equals(direction) || "top".equals(direction)) {
            for (int index = current - 1; index >= 0; index--) {
                Task candidate = project.tasks.get(index);
                if (pending(candidate) && !candidate.resumeAfterQuota && sameQueue(task, candidate)) {
                    Collections.swap(project.tasks, position, index);
                    position = index;
                    if ("up".equals(direction)) break;
                }
            }
        } else if ("down".equals(direction)) {
            for (int index = current + 1; index < project.tasks.size(); index++) {
                Task candidate = project.tasks.get(index);
                if (pending(candidate) && !candidate.resumeAfterQuota && sameQueue(task, candidate)) {
                    Collections.swap(project.tasks, position, index);
                    position = index;
                    break;
                }
            }
        }
        return position != current;
    }

    public static boolean sameQueue(Task first, Task second) {
        return first.agentId.equals(second.agentId) && first.chatId.equals(second.chatId);
    }
}
