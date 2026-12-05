package br.com.agenteslocal.codex;

import br.com.agenteslocal.model.WorkspaceData.Agent;
import br.com.agenteslocal.model.WorkspaceData.ChatMessage;
import br.com.agenteslocal.model.WorkspaceData.ChatAnnotation;
import br.com.agenteslocal.model.WorkspaceData.ChatThread;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.model.WorkspaceData.Task;
import com.google.gson.Gson;

public final class ChatAnnotationCheck {
    public static void main(String[] args) {
        Project project = Project.create("Teste", "", ".");
        Agent agent = Agent.template("Planejador", "", "", "#6c9ed6", false);
        project.agents.add(agent);
        ChatThread chat = project.activeChat();
        ChatMessage original = ChatMessage.of("agent", agent.id,
                "Planejador", "Primeiro parágrafo. Segundo trecho para comentar. Última frase.");
        chat.messages.add(original);
        ChatMessage annotation = ChatMessage.of("user", agent.id,
                "Você", "Explique melhor este trecho.");
        annotation.replyToMessageId = original.id;
        annotation.replySender = original.sender;
        annotation.replySelectionStart = original.text.indexOf("Segundo");
        annotation.replySelectionEnd = annotation.replySelectionStart + "Segundo trecho para comentar.".length();
        annotation.replyText = original.text.substring(annotation.replySelectionStart, annotation.replySelectionEnd);
        Gson gson = new Gson();
        ChatMessage loaded = gson.fromJson(gson.toJson(annotation), ChatMessage.class);
        if (!annotation.replyText.equals(loaded.replyText)
                || annotation.replySelectionStart != loaded.replySelectionStart
                || annotation.replySelectionEnd != loaded.replySelectionEnd)
            throw new AssertionError("A citação selecionada não persistiu.");
        chat.messages.add(loaded);
        Task current = new Task();
        current.chatId = chat.id;
        current.agentId = agent.id;
        String context = new SharedProjectContext().build(project, chat, current);
        if (!context.contains("Comentário sobre trecho de Planejador: Segundo trecho para comentar."))
            throw new AssertionError("O trecho citado não chegou ao contexto do agente.");
        ChatMessage combined = ChatMessage.of("user", agent.id, "Você", "Compare os dois pontos.");
        combined.annotations.add(note(original, "Primeiro parágrafo.", "Explique o início."));
        combined.annotations.add(note(original, "Última frase.", "Explique o final."));
        ChatMessage restored = gson.fromJson(gson.toJson(combined), ChatMessage.class);
        if (restored.annotations.size() != 2
                || !"Explique o início.".equals(restored.annotations.getFirst().comment)
                || !"Explique o final.".equals(restored.annotations.getLast().comment))
            throw new AssertionError("As anotações acumuladas não persistiram.");
        chat.messages.add(restored);
        String combinedContext = new SharedProjectContext().build(project, chat, current);
        if (!combinedContext.contains("Explique o início.") || !combinedContext.contains("Explique o final."))
            throw new AssertionError("As duas anotações não chegaram ao contexto do agente.");
        ChatMessage legacy = gson.fromJson("{\"kind\":\"user\",\"text\":\"Antiga\"}", ChatMessage.class);
        if (legacy.replySelectionStart != -1)
            throw new AssertionError("Mensagens antigas não podem virar anotações.");
    }

    private static ChatAnnotation note(ChatMessage original, String quote, String comment) {
        ChatAnnotation note = new ChatAnnotation();
        note.messageId = original.id;
        note.sender = original.sender;
        note.quote = quote;
        note.comment = comment;
        note.start = original.text.indexOf(quote);
        note.end = note.start + quote.length();
        return note;
    }
}
