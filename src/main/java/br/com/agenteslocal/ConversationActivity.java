package br.com.agenteslocal;

import br.com.agenteslocal.model.WorkspaceData.ChatThread;
import br.com.agenteslocal.model.WorkspaceData.Project;
import br.com.agenteslocal.window.UiIcons;
import javafx.beans.property.ReadOnlyIntegerProperty;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;

/** The live work and unread completion indicators for a project or a conversation. */
final class ConversationActivity extends HBox {
    private final Label working = chip("activity", "working");
    private final Label unread = chip("badge-check", "unread");

    ConversationActivity(Project project, ChatThread chat, boolean compact, ReadOnlyIntegerProperty revision) {
        super(5);
        setAlignment(Pos.CENTER_LEFT);
        setMinWidth(Region.USE_PREF_SIZE);
        getStyleClass().add("conversation-activity");
        getChildren().addAll(working, unread);
        if (compact) getStyleClass().add("compact");
        Runnable refresh = () -> {
            long active = project.tasks.stream().filter(task -> (chat == null || chat.id.equals(task.chatId))
                    && ("Em andamento".equals(task.status) || "Interrompendo".equals(task.status))).count();
            int unseen = chat == null ? project.chats.stream().mapToInt(item -> item.unseenCompletionIds.size()).sum()
                    : chat.unseenCompletionIds.size();
            updateChip(working, active, active == 1 ? "Em andamento" : active + " em andamento", compact);
            updateChip(unread, unseen, unseen == 1 ? "Conclusão não vista" : unseen + " conclusões não vistas", compact);
        };
        ChangeListener<Number> onChange = (observable, before, after) -> refresh.run();
        sceneProperty().addListener((observable, before, after) -> {
            if (before != null) revision.removeListener(onChange);
            if (after != null) {
                revision.addListener(onChange);
                refresh.run();
            }
        });
        managedProperty().bind(visibleProperty());
        visibleProperty().bind(working.visibleProperty().or(unread.visibleProperty()));
        refresh.run();
    }

    private static Label chip(String icon, String style) {
        Label chip = new Label();
        chip.getStyleClass().addAll("conversation-activity-chip", style);
        chip.setGraphic(UiIcons.icon(icon, 14));
        chip.setTooltip(new Tooltip());
        chip.managedProperty().bind(chip.visibleProperty());
        return chip;
    }

    private static void updateChip(Label chip, long count, String description, boolean compact) {
        chip.setVisible(count > 0);
        chip.setText(compact ? "" : description);
        chip.setAccessibleText(description);
        chip.getTooltip().setText(description);
    }
}
