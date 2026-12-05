package br.com.agenteslocal.codex;

public enum CodexSpeed {
    CODEX_DEFAULT("Padrão do Codex", ""),
    NORMAL("Normal", "default"),
    FAST("Rápida", "fast");

    public static final String FAST_HINT = "A velocidade rápida depende do modelo e da conta e pode consumir mais da sua cota.";

    private final String label;
    private final String serviceTier;

    CodexSpeed(String label, String serviceTier) {
        this.label = label;
        this.serviceTier = serviceTier;
    }

    public String serviceTier() {
        return serviceTier;
    }

    public static CodexSpeed fromServiceTier(String value) {
        for (CodexSpeed speed : values()) {
            if (speed.serviceTier.equals(value)) return speed;
        }
        return CODEX_DEFAULT;
    }

    @Override
    public String toString() {
        return label;
    }
}
