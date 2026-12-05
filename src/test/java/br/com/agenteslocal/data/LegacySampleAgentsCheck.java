package br.com.agenteslocal.data;

import br.com.agenteslocal.model.WorkspaceData;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.ChatMessage;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.model.WorkspaceData.ScheduledMessage;

import java.util.List;

public final class LegacySampleAgentsCheck {
    public static void main(String[] args) throws Exception {
        WorkspaceRepository repository = new WorkspaceRepository();
        Project fresh = Project.create("Novo", "", ".");
        check(fresh.agents.isEmpty() && fresh.defaultAgent() == null && fresh.defaultAgentId.isEmpty(),
                "projeto novo veio com agentes ou agente padrão");

        WorkspaceData legacy = new WorkspaceData();
        Project samplesOnly = Project.create("Exemplos", "", ".");
        samplesOnly.agents.addAll(List.of(planner(), programmer()));
        samplesOnly.normalize();
        Project used = Project.create("Em uso", "", ".");
        Agent noWork = planner();
        Agent scheduled = programmer();
        Agent customized = planner();
        customized.name = "Meu planejador";
        Agent withHistory = reviewer();
        used.agents.addAll(List.of(noWork, scheduled, customized, withHistory));
        used.defaultAgentId = customized.id;
        used.activeChat().messages.add(ChatMessage.of("agent", withHistory.id, withHistory.name, "Revisão concluída"));
        ScheduledMessage later = new ScheduledMessage();
        later.chatId = used.activeChatId;
        later.agentId = scheduled.id;
        used.scheduledMessages.add(later);
        legacy.projects.addAll(List.of(samplesOnly, used));
        repository.save(legacy);

        WorkspaceData migrated = repository.load();
        Project empty = migrated.projects.getFirst();
        check(empty.agents.isEmpty() && empty.defaultAgentId.isEmpty(), "exemplos ficaram no projeto antigo");
        check(empty.activeChatId.equals(samplesOnly.activeChatId), "a migração mudou a conversa principal");
        Project retained = migrated.projects.getLast();
        check(retained.agents.stream().map(agent -> agent.id).toList()
                .equals(List.of(scheduled.id, customized.id, withHistory.id)), "a migração afetou agentes usados ou editados");
        check(retained.defaultAgentId.equals(customized.id) && retained.activeChat().messages.size() == 1
                && retained.scheduledMessages.size() == 1, "configurações, histórico ou agendamento foram perdidos");

        Agent deliberatelyAdded = planner();
        empty.agents.add(deliberatelyAdded);
        repository.save(migrated);
        Project restored = repository.load().projects.getFirst();
        check(restored.defaultAgent() != null && restored.defaultAgentId.equals(deliberatelyAdded.id),
                "a limpeza se repetiu e removeu um agente cadastrado após a migração");
    }

    private static Agent planner() {
        Agent agent = Agent.template("Planejador", "Organiza objetivos, tarefas e prioridades.",
                "Planeje o trabalho em passos claros. Não altere arquivos.", "#6c9ed6", false);
        agent.visualId = "orbe";
        return agent;
    }

    private static Agent programmer() {
        Agent agent = Agent.template("Programador", "Escreve e altera código no projeto.",
                "Implemente mudanças no código do projeto com cuidado e explique o que foi feito.", "#76bb8b", true);
        agent.visualId = "gota";
        return agent;
    }

    private static Agent reviewer() {
        Agent agent = Agent.template("Revisor", "Revisa planos e código antes da entrega.",
                "Revise o trabalho, aponte problemas concretos e proponha correções. Não altere arquivos.", "#d7a352", false);
        agent.visualId = "cubo";
        return agent;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
