package br.com.agenteslocal.data;

import br.com.agenteslocal.codex.CodexSpeed;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.Project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class AgentTransferCheck {
    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("maestro-agent-transfer-");
        try {
            AgentTransferService service = new AgentTransferService();
            Agent original = new Agent();
            original.name = "Programador";
            original.role = "Escreve código";
            original.instructions = "Revise antes de editar.";
            original.color = "#76bb8b";
            original.eyeColor = "#111111";
            original.visualId = "gota";
            original.model = "gpt-6-sol";
            original.reasoningEffort = "Alto";
            original.codexSpeed = CodexSpeed.FAST;
            original.canEditFiles = true;
            original.canUseKnowledge = false;
            original.animations.wave = false;
            original.animations.computer = false;
            original.sessionId = "sessao-privada";
            original.chatSessions.put("chat", "sessao-de-chat");
            original.status = "trabalhando";

            Path exported = directory.resolve("agentes.json");
            service.export(exported, List.of(original));
            String json = Files.readString(exported);
            check(!json.contains("sessao-privada") && !json.contains("sessao-de-chat"),
                    "sessões apareceram no arquivo exportado");
            check(!json.contains("\"id\"") && !json.contains("\"status\""),
                    "estado do projeto apareceu no arquivo exportado");

            Project target = new Project();
            target.agents.add(Agent.template("programador", "Existente", "", "#6c9ed6", false));
            AgentTransferService.ImportResult result = service.importInto(target, exported);
            check(result.added() == 1 && result.renamed() == 1, "resultado da importação incorreto");
            Agent imported = target.agents.get(1);
            check(imported.name.equals("Programador (2)"), "nome repetido foi sobrescrito");
            check(imported.role.equals(original.role) && imported.instructions.equals(original.instructions),
                    "instruções ou função não foram preservadas");
            check(imported.color.equals("#76BB8B") && imported.eyeColor.equals("#111111")
                    && imported.visualId.equals("gota"), "visual não foi preservado");
            check(imported.model.equals(original.model) && imported.reasoningEffort.equals("Alto"),
                    "modelo não foi preservado");
            check(imported.codexSpeed == CodexSpeed.FAST, "velocidade não foi preservada");
            check(imported.canEditFiles && !imported.canUseKnowledge
                    && !imported.animations.wave && !imported.animations.computer,
                    "permissões ou animações não foram preservadas");
            check(!imported.id.equals(original.id) && imported.sessionId.isEmpty()
                    && imported.chatSessions.isEmpty() && imported.status.equals("disponível"),
                    "o agente importado carregou estado de outro projeto");

            Path invalid = directory.resolve("invalido.json");
            Files.writeString(invalid, """
                    {"format":"maestro-agents","version":1,"agents":[{"name":"Agente antigo"}]}
                    """);
            check(service.read(invalid).getFirst().codexSpeed == CodexSpeed.CODEX_DEFAULT,
                    "agente antigo deixou de usar o padrão do Codex");
            Files.writeString(invalid, """
                    {"format":"maestro-agents","version":1,"agents":[
                      {"name":"Valido"}, {"name":"Invalido","color":"red"}
                    ]}
                    """);
            int count = target.agents.size();
            expectFailure(() -> service.importInto(target, invalid));
            check(target.agents.size() == count, "importação inválida adicionou parte dos agentes");
            Files.writeString(invalid, "{\"format\":\"outro-app\",\"version\":1,\"agents\":[{\"name\":\"A\"}]}");
            expectFailure(() -> service.importInto(target, invalid));
            check(target.agents.size() == count, "outro formato alterou o projeto");
            System.out.println("AgentTransferCheck: OK");
        } finally {
            try (var files = Files.walk(directory)) {
                for (Path path : files.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList())
                    Files.deleteIfExists(path);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void expectFailure(Action action) throws Exception {
        try { action.run(); }
        catch (IOException expected) { return; }
        throw new AssertionError("Arquivo inválido foi aceito");
    }

    @FunctionalInterface private interface Action { void run() throws Exception; }
}
