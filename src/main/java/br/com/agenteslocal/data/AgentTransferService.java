package br.com.agenteslocal.data;

import br.com.agenteslocal.codex.CodexSpeed;
import br.com.agenteslocal.model.AgentAnimations;
import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.Project;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class AgentTransferService {
    private static final String FORMAT = "maestro-agents";
    private static final int VERSION = 1;
    private static final int MAX_AGENTS = 100;
    private static final long MAX_FILE_BYTES = 5_000_000;

    public record ImportResult(int added, int renamed) { }

    public void export(Path destination, List<Agent> agents) throws IOException {
        if (agents == null || agents.isEmpty()) throw new IOException("Não há agentes para exportar.");
        if (agents.size() > MAX_AGENTS) throw new IOException("O arquivo permite até 100 agentes.");
        JsonObject document = new JsonObject();
        document.addProperty("format", FORMAT);
        document.addProperty("version", VERSION);
        JsonArray entries = new JsonArray();
        for (Agent agent : agents) entries.add(exportAgent(agent));
        document.add("agents", entries);
        String content = new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(document);
        if (content.getBytes(StandardCharsets.UTF_8).length > MAX_FILE_BYTES)
            throw new IOException("Os agentes excedem o limite de 5 MB do arquivo.");

        Path output = destination.toAbsolutePath().normalize();
        Path temporary = Files.createTempFile(output.getParent(), ".maestro-agents-", ".tmp");
        try {
            Files.writeString(temporary, content, StandardCharsets.UTF_8);
            try {
                Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public ImportResult importInto(Project project, Path source) throws IOException {
        return importInto(project, read(source));
    }

    public ImportResult importInto(Project project, List<Agent> agents) throws IOException {
        if (project == null) throw new IOException("Selecione um projeto para importar agentes.");
        if (agents == null || agents.isEmpty() || agents.size() > MAX_AGENTS)
            throw new IOException("O arquivo deve conter de 1 a 100 agentes.");
        Set<String> names = new HashSet<>();
        for (Agent existing : project.agents) {
            if (existing.name != null) names.add(existing.name.toLowerCase(Locale.ROOT));
        }
        int renamed = 0;
        for (Agent agent : agents) {
            String name = agent.name;
            int number = 2;
            while (names.contains(name.toLowerCase(Locale.ROOT))) {
                String suffix = " (" + number++ + ")";
                name = agent.name.substring(0, Math.min(agent.name.length(), 100 - suffix.length())) + suffix;
            }
            if (!name.equals(agent.name)) renamed++;
            agent.name = name;
            names.add(name.toLowerCase(Locale.ROOT));
        }
        project.agents.addAll(agents);
        project.ensureDefaultAgent();
        return new ImportResult(agents.size(), renamed);
    }

    public List<Agent> read(Path source) throws IOException {
        if (!Files.isRegularFile(source) || Files.size(source) > MAX_FILE_BYTES)
            throw new IOException("Selecione um arquivo JSON de agentes com até 5 MB.");
        try (Reader reader = Files.newBufferedReader(source, StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (!parsed.isJsonObject()) throw new IOException("O arquivo não é uma exportação de agentes do Maestro.");
            JsonObject document = parsed.getAsJsonObject();
            if (!FORMAT.equals(string(document, "format", "", 30)))
                throw new IOException("O arquivo não é uma exportação de agentes do Maestro.");
            JsonElement version = document.get("version");
            if (version == null || !version.isJsonPrimitive() || !version.getAsJsonPrimitive().isNumber()
                    || !Integer.toString(VERSION).equals(version.getAsString()))
                throw new IOException("Versão do arquivo de agentes não suportada.");
            JsonElement entries = document.get("agents");
            if (entries == null || !entries.isJsonArray() || entries.getAsJsonArray().isEmpty()
                    || entries.getAsJsonArray().size() > MAX_AGENTS)
                throw new IOException("O arquivo deve conter de 1 a 100 agentes.");
            List<Agent> agents = new ArrayList<>();
            for (JsonElement entry : entries.getAsJsonArray()) {
                if (!entry.isJsonObject()) throw new IOException("Um agente do arquivo é inválido.");
                agents.add(readAgent(entry.getAsJsonObject()));
            }
            return agents;
        } catch (JsonParseException | IllegalStateException | NumberFormatException error) {
            throw new IOException("JSON de agentes inválido: " + error.getMessage(), error);
        }
    }

    private JsonObject exportAgent(Agent agent) throws IOException {
        if (agent == null || agent.name == null || agent.name.isBlank())
            throw new IOException("Um dos agentes não tem nome e não pode ser exportado.");
        JsonObject item = new JsonObject();
        item.addProperty("name", agent.name);
        item.addProperty("role", agent.role);
        item.addProperty("instructions", agent.instructions);
        item.addProperty("color", agent.color);
        item.addProperty("eyeColor", agent.eyeColor);
        item.addProperty("visualId", agent.visualId);
        item.addProperty("model", agent.model);
        item.addProperty("reasoningEffort", agent.reasoningEffort);
        if (agent.codexSpeed != null && agent.codexSpeed != CodexSpeed.CODEX_DEFAULT)
            item.addProperty("serviceTier", agent.codexSpeed.serviceTier());
        item.addProperty("canEditFiles", agent.canEditFiles);
        item.addProperty("canUseKnowledge", agent.canUseKnowledge);
        AgentAnimations animations = agent.animations == null ? new AgentAnimations() : agent.animations;
        JsonObject motion = new JsonObject();
        motion.addProperty("floatMotion", animations.floatMotion);
        motion.addProperty("blink", animations.blink);
        motion.addProperty("pulse", animations.pulse);
        motion.addProperty("wave", animations.wave);
        motion.addProperty("sneeze", animations.sneeze);
        motion.addProperty("sleep", animations.sleep);
        motion.addProperty("read", animations.read);
        motion.addProperty("computer", animations.computer);
        item.add("animations", motion);
        readAgent(item);
        return item;
    }

    private Agent readAgent(JsonObject item) throws IOException {
        Agent agent = new Agent();
        agent.name = string(item, "name", "", 100).trim();
        if (agent.name.isBlank()) throw new IOException("Um agente do arquivo está sem nome.");
        agent.role = string(item, "role", "", 500).trim();
        agent.instructions = string(item, "instructions", "", 50_000).trim();
        agent.model = string(item, "model", "Padrão do Codex", 120).trim();
        if (agent.model.isBlank()) agent.model = "Padrão do Codex";
        agent.reasoningEffort = string(item, "reasoningEffort", "Padrão", 80).trim();
        if (agent.reasoningEffort.isBlank()) agent.reasoningEffort = "Padrão";
        agent.codexSpeed = CodexSpeed.fromServiceTier(string(item, "serviceTier", "", 30).trim());
        agent.color = hex(item, "color", "#6c9ed6");
        agent.eyeColor = hex(item, "eyeColor", "#14171b");
        agent.visualId = string(item, "visualId", "orbe", 30);
        if (!Agent.VISUAL_IDS.contains(agent.visualId))
            throw new IOException("Visual de agente não reconhecido: " + agent.visualId);
        agent.canEditFiles = bool(item, "canEditFiles", false);
        agent.canUseKnowledge = bool(item, "canUseKnowledge", true);
        JsonElement motion = item.get("animations");
        if (motion != null && !motion.isJsonNull()) {
            if (!motion.isJsonObject()) throw new IOException("Animações de agente inválidas.");
            JsonObject choices = motion.getAsJsonObject();
            agent.animations.floatMotion = bool(choices, "floatMotion", true);
            agent.animations.blink = bool(choices, "blink", true);
            agent.animations.pulse = bool(choices, "pulse", true);
            agent.animations.wave = bool(choices, "wave", true);
            agent.animations.sneeze = bool(choices, "sneeze", true);
            agent.animations.sleep = bool(choices, "sleep", true);
            agent.animations.read = bool(choices, "read", true);
            agent.animations.computer = bool(choices, "computer", true);
        }
        return agent;
    }

    private String hex(JsonObject item, String key, String fallback) throws IOException {
        String value = string(item, key, fallback, 7);
        if (!value.matches("(?i)#[0-9a-f]{6}")) throw new IOException("Cor inválida no campo " + key + ".");
        return value.toUpperCase(Locale.ROOT);
    }

    private String string(JsonObject item, String key, String fallback, int limit) throws IOException {
        JsonElement value = item.get(key);
        if (value == null || value.isJsonNull()) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IOException("Campo inválido no agente: " + key);
        String text = value.getAsString();
        if (text.length() > limit) throw new IOException("Campo muito longo no agente: " + key);
        return text;
    }

    private boolean bool(JsonObject item, String key, boolean fallback) throws IOException {
        JsonElement value = item.get(key);
        if (value == null || value.isJsonNull()) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
            throw new IOException("Campo inválido no agente: " + key);
        return value.getAsBoolean();
    }
}
