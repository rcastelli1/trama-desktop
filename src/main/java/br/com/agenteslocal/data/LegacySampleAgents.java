package br.com.agenteslocal.data;

import br.com.agenteslocal.model.WorkspaceData;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.Project;
import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Older workspaces stored starter agents without recording their origin. */
final class LegacySampleAgents {
    private static final Gson GSON = new Gson();
    private static final Map<String, JsonObject> ORIGINALS = Map.of(
            "Planejador", configuration("Planejador", "Organiza objetivos, tarefas e prioridades.",
                    "Planeje o trabalho em passos claros. Não altere arquivos.", "#6c9ed6", "orbe", false),
            "Programador", configuration("Programador", "Escreve e altera código no projeto.",
                    "Implemente mudanças no código do projeto com cuidado e explique o que foi feito.",
                    "#76bb8b", "gota", true),
            "Revisor", configuration("Revisor", "Revisa planos e código antes da entrega.",
                    "Revise o trabalho, aponte problemas concretos e proponha correções. Não altere arquivos.",
                    "#d7a352", "cubo", false),
            "Pesquisador", configuration("Pesquisador", "Investiga o projeto e resume fontes.",
                    "Pesquise nos arquivos disponíveis e identifique evidências. Não altere arquivos.",
                    "#a88ad2", "astro", false),
            "Redator", configuration("Redator", "Escreve textos e documentação.",
                    "Escreva textos claros e documentação útil para o projeto.", "#d486aa", "nuvem", true),
            "Testador", configuration("Testador", "Analisa qualidade e falhas.",
                    "Investigue falhas e relate como reproduzi-las. Não altere arquivos.", "#72c3c5", "prisma", false));

    private LegacySampleAgents() { }

    static void removeUnused(WorkspaceData data) {
        if (data.legacySampleAgentsRemoved) return;
        for (Project project : data.projects) {
            if (project.agents.isEmpty()) continue;
            Set<String> retained = referencedAgentIds(project);
            // A default other than the first agent required an explicit selection.
            if (!project.agents.getFirst().id.equals(project.defaultAgentId)) retained.add(project.defaultAgentId);
            project.agents.removeIf(agent -> !retained.contains(agent.id) && isUnchangedSample(agent));
            project.ensureDefaultAgent();
        }
        data.legacySampleAgentsRemoved = true;
    }

    private static Set<String> referencedAgentIds(Project project) {
        Set<String> ids = new HashSet<>();
        for (var chat : project.chats) {
            ids.add(chat.privateAgentId);
            chat.messages.forEach(message -> ids.add(message.agentId));
        }
        for (var task : project.tasks) {
            ids.add(task.agentId);
            ids.addAll(task.followupAgentIds);
        }
        project.approvals.forEach(approval -> ids.add(approval.agentId));
        project.scheduledMessages.forEach(message -> ids.add(message.agentId));
        return ids;
    }

    private static boolean isUnchangedSample(Agent agent) {
        if (agent.name == null) return false;
        JsonObject original = ORIGINALS.get(agent.name);
        return original != null && original.equals(configuration(agent));
    }

    private static JsonObject configuration(String name, String role, String instructions,
                                            String color, String visualId, boolean canEditFiles) {
        Agent agent = Agent.template(name, role, instructions, color, canEditFiles);
        agent.visualId = visualId;
        return configuration(agent);
    }

    private static JsonObject configuration(Agent agent) {
        JsonObject configuration = GSON.toJsonTree(agent).getAsJsonObject();
        configuration.remove("id");
        configuration.remove("status");
        return configuration;
    }
}
