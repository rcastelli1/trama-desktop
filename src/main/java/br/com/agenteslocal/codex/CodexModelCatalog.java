package br.com.agenteslocal.codex;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads model metadata from the local Codex catalog. */
public final class CodexModelCatalog {
    public record Model(String id, String displayName, boolean listed, int priority) {}

    public Map<String, Model> selectableModels() {
        Map<String, Model> models = new LinkedHashMap<>();
        readModels().stream().sorted(Comparator.comparingInt(Model::priority))
                .forEach(model -> models.putIfAbsent(model.id(), model));
        return Collections.unmodifiableMap(models);
    }

    public String defaultModel() {
        return readModels().stream().filter(Model::listed).map(Model::id).findFirst().orElse("");
    }

    private List<Model> readModels() {
        String override = System.getenv("CODEX_HOME");
        Path home = override == null || override.isBlank()
                ? Path.of(System.getProperty("user.home"), ".codex") : Path.of(override);
        Path cache = home.resolve("models_cache.json");
        if (!Files.isRegularFile(cache)) return List.of();
        try {
            JsonObject data = JsonParser.parseString(Files.readString(cache, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonArray models = data.getAsJsonArray("models");
            if (models == null) return List.of();
            List<Model> entries = new ArrayList<>();
            for (JsonElement element : models) {
                if (!element.isJsonObject()) continue;
                JsonObject model = element.getAsJsonObject();
                String slug = value(model, "slug");
                if (slug.isBlank() || slug.equals("codex-auto-review")) continue;
                String visibility = value(model, "visibility");
                if (!visibility.equals("list") && !visibility.equals("hide")) continue;
                String name = value(model, "display_name");
                entries.add(new Model(slug, name.isBlank() ? slug : name, visibility.equals("list"), priority(model)));
            }
            return entries;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private String value(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : "";
    }

    private int priority(JsonObject model) {
        JsonElement value = model.get("priority");
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? value.getAsInt() : Integer.MAX_VALUE;
    }
}
