package br.com.agenteslocal.codex;

import br.com.agenteslocal.chat.QueuedMessages;
import br.com.agenteslocal.codex.CodexUsageService.UsageSnapshot;
import br.com.agenteslocal.codex.CodexUsageService.Window;
import br.com.agenteslocal.model.WorkspaceData;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.ChatMessage;
import br.com.agenteslocal.model.WorkspaceData.ChatThread;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.model.WorkspaceData.Task;
import com.google.gson.Gson;

import java.util.List;

public final class CodexQueueQuotaCheck {
    private static final long NOW = 1_800_000_000_000L;
    private static final long SHORT_RESET = NOW + 60_000;
    private static final long WEEKLY_RESET = NOW + 600_000;

    public static void main(String[] args) {
        confirmsRenewalOfBothWindows();
        handlesRateFailureAndManualReset();
        prioritizesInterruptedTurns();
        System.out.println("CodexQueueQuotaCheck: OK");
    }

    private static void confirmsRenewalOfBothWindows() {
        WorkspaceData data = new WorkspaceData();
        require(data.codexQueueQuota.observe(usage(100, 100), NOW, NOW), "activate hold");
        data = new Gson().fromJson(new Gson().toJson(data), WorkspaceData.class);
        var quota = data.codexQueueQuota;
        require(quota.blocked() && quota.resetsAt() == WEEKLY_RESET, "persist the later exhausted window");
        quota.observe(usage(10, 100), SHORT_RESET, SHORT_RESET);
        require(quota.blocked(), "weekly window still exhausted");
        quota.observe(new UsageSnapshot(null, null, null, List.of()), WEEKLY_RESET, WEEKLY_RESET);
        require(quota.blocked(), "empty response is not confirmation");
        require(quota.observe(usage(10, 20), WEEKLY_RESET, WEEKLY_RESET) && !quota.blocked(), "release after fresh usage");
    }

    private static void handlesRateFailureAndManualReset() {
        var quota = new CodexQueueQuota();
        quota.holdAfterFailure(NOW, SHORT_RESET);
        quota.observe(usage(10, 20), NOW - 1, SHORT_RESET);
        require(quota.blocked(), "ignore usage read that began before the failure");
        quota.observe(usage(10, 20), NOW + 1, NOW + 1);
        require(quota.blocked(), "respect the deadline reported by Codex");
        quota.resetRedeemed();
        quota.observe(usage(10, 20), NOW + 2, NOW + 2);
        require(!quota.blocked(), "a verified manual reset releases the queue");
        quota.holdAfterFailure(NOW, 0);
        quota.observe(usage(10, 20), NOW + 30_000, NOW + 30_000);
        require(quota.blocked(), "apply backoff when Codex did not report a deadline");
        quota.observe(usage(10, 20), NOW + 120_000, NOW + 120_000);
        require(!quota.blocked(), "release after backoff and a fresh usage read");
        require(CodexFailure.planLimit("You've hit your usage limit."), "human-readable usage rejection");
        require(CodexFailure.planLimit("{\"type\":\"usage_limit_reached\"}"), "structured usage rejection");
        require(!CodexFailure.planLimit("429 rate_limit_exceeded; retry in 400 ms"), "ordinary transient throttling");
        require(CodexFailure.quotaResetMillis("{\"resets_at\":1800000060}") == SHORT_RESET, "parse reset epoch");
    }

    private static void prioritizesInterruptedTurns() {
        Project project = Project.create("Fila", "", "");
        ChatThread chat = project.activeChat();
        Agent exampleAgent = new Agent();
        project.agents.add(exampleAgent);
        String agent = exampleAgent.id;
        Task queued = task(project, chat.id, agent, false);
        Task continuation = task(project, chat.id, agent, true);
        Task next = task(project, chat.id, agent, false);
        require(QueuedMessages.next(project, agent, "") == continuation, "continuation takes precedence");
        require(!QueuedMessages.move(project, continuation, "down"), "continuation retains priority");
        require(QueuedMessages.move(project, next, "up"), "regular tasks remain reorderable");
        continuation.status = "Concluída";
        require(QueuedMessages.next(project, agent, "") == next && queued != next, "queue order after completion");

        Task otherChat = task(project, "chat-A", ChatThread.CODEX_ID, true);
        Task thisChat = task(project, "chat-B", ChatThread.CODEX_ID, false);
        require(QueuedMessages.next(project, ChatThread.CODEX_ID, "chat-B") == thisChat, "Codex chats have separate queues");
        require(QueuedMessages.next(project, ChatThread.CODEX_ID, "chat-A") == otherChat, "own Codex session resumes");

        ChatMessage note = ChatMessage.of("progress", agent, "Agente", "Primeira etapa validada.");
        note.taskId = continuation.id;
        note.progressType = "note";
        chat.messages.add(note);
        String checkpoint = CodexContinuation.checkpoint(chat, continuation);
        require(CodexContinuation.instruction(checkpoint, false).contains("Primeira etapa validada."), "fallback retains public progress");
        require(CodexContinuation.checkpoint(chat, queued).isEmpty(), "exclude unrelated task progress");
    }

    private static Task task(Project project, String chatId, String agentId, boolean continuation) {
        Task task = new Task();
        task.chatId = chatId;
        task.agentId = agentId;
        task.resumeAfterQuota = continuation;
        project.tasks.add(task);
        return task;
    }

    private static UsageSnapshot usage(double shortUsage, double weeklyUsage) {
        return new UsageSnapshot(new Window(shortUsage, 300, SHORT_RESET / 1_000),
                new Window(weeklyUsage, 10_080, WEEKLY_RESET / 1_000), null, List.of());
    }

    private static void require(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
