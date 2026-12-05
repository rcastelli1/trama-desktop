package br.com.agenteslocal;

import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.ScrollBar;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A clipped chat timeline whose position is measured in pixels from a visible message. */
final class ChatHistory extends Region {
    private record Anchor(String id, double offset) { }

    private final VBox timeline;
    private final Pane viewport = new Pane();
    private final Rectangle clip = new Rectangle();
    private final ScrollBar scrollbar = new ScrollBar();
    private List<Anchor> anchors = List.of();
    private double offset;
    private boolean pinToEnd;
    private boolean layingOut;
    private Runnable onVisibleMessagesChanged = () -> {};

    ChatHistory(VBox timeline) {
        this.timeline = timeline;
        getStyleClass().add("chat-history");
        setMinSize(0, 0);
        setFocusTraversable(true);
        viewport.getStyleClass().add("viewport");
        viewport.setManaged(false);
        viewport.setClip(clip);
        timeline.setManaged(false);
        viewport.getChildren().add(timeline);
        scrollbar.setManaged(false);
        scrollbar.setOrientation(Orientation.VERTICAL);
        scrollbar.setUnitIncrement(40);
        scrollbar.setAccessibleText("Rolagem da conversa");
        getChildren().addAll(viewport, scrollbar);

        timeline.needsLayoutProperty().addListener((observable, before, dirty) -> {
            if (dirty && !layingOut) requestLayout();
        });
        scrollbar.valueProperty().addListener((observable, before, after) -> {
            if (!layingOut) scrollTo(after.doubleValue());
        });
        setOnScroll(event -> {
            if (event.getDeltaY() == 0 || scrollbar.getMax() <= 0) return;
            scrollTo(offset - event.getDeltaY());
            event.consume();
        });
        setOnKeyPressed(event -> {
            if (event.getTarget() != this) return;
            KeyCode key = event.getCode();
            switch (key) {
                case UP -> scrollTo(offset - scrollbar.getUnitIncrement());
                case DOWN -> scrollTo(offset + scrollbar.getUnitIncrement());
                case PAGE_UP -> scrollTo(offset - scrollbar.getBlockIncrement());
                case PAGE_DOWN -> scrollTo(offset + scrollbar.getBlockIncrement());
                case HOME -> scrollTo(0);
                case END -> goToEnd();
                default -> { return; }
            }
            event.consume();
        });
    }

    void preservePosition() {
        pinToEnd = false;
        requestLayout();
    }

    boolean isAtEnd() { return scrollbar.getMax() - offset <= 12; }

    List<String> visibleMessageIds() { return anchors.stream().map(Anchor::id).toList(); }

    void setOnVisibleMessagesChanged(Runnable listener) { onVisibleMessagesChanged = listener; }

    void goToEnd() {
        scrollTo(scrollbar.getMax());
        pinToEnd = true;
        requestLayout();
    }

    void scrollTo(double pixels) {
        pinToEnd = false;
        offset = Math.clamp(pixels, 0, scrollbar.getMax());
        timeline.setLayoutY(-offset);
        rememberVisibleRows();
        if (scrollbar.getValue() != offset) scrollbar.setValue(offset);
    }

    void reveal(Node row) { scrollTo(rowTop(row) - viewport.getHeight() * .3); }

    @Override protected void layoutChildren() {
        layingOut = true;
        try {
            double height = Math.max(0, getHeight());
            double scrollbarWidth = Math.ceil(scrollbar.prefWidth(-1));
            double width = Math.max(0, getWidth() - scrollbarWidth);
            viewport.resizeRelocate(0, 0, width, height);
            clip.setWidth(width);
            clip.setHeight(height);
            scrollbar.resizeRelocate(width, 0, scrollbarWidth, height);
            if (width == 0 || height == 0) return;

            resizeTimeline(width, height);
            // A wrapped message can update its preferred height after its width is assigned.
            resizeTimeline(width, height);
            double maximum = Math.max(0, timeline.getHeight() - height);
            offset = Math.clamp(pinToEnd ? maximum : anchoredOffset(), 0, maximum);
            timeline.relocate(0, -offset);
            scrollbar.setMax(maximum);
            scrollbar.setVisible(maximum > 0);
            scrollbar.setVisibleAmount(maximum * height / timeline.getHeight());
            scrollbar.setBlockIncrement(height * .9);
            scrollbar.setValue(offset);
            rememberVisibleRows();
        } finally {
            layingOut = false;
        }
    }

    private void resizeTimeline(double width, double height) {
        timeline.resize(width, Math.max(height, Math.ceil(timeline.prefHeight(width))));
        timeline.layout();
    }

    private double anchoredOffset() {
        if (anchors.isEmpty()) return offset;
        Map<String, Node> rows = new HashMap<>();
        for (Node row : timeline.getChildren()) {
            if (row.getUserData() instanceof String id) rows.put(id, row);
        }
        for (Anchor anchor : anchors) {
            Node row = rows.get(anchor.id());
            if (row != null) return rowTop(row) - anchor.offset();
        }
        return offset;
    }

    private void rememberVisibleRows() {
        List<Anchor> visible = new ArrayList<>();
        for (Node row : timeline.getChildren()) {
            double top = rowTop(row);
            if (top >= offset + viewport.getHeight()) break;
            if (row.getUserData() instanceof String id && top + row.getLayoutBounds().getHeight() > offset)
                visible.add(new Anchor(id, top - offset));
        }
        anchors = visible;
        onVisibleMessagesChanged.run();
    }

    private static double rowTop(Node row) { return row.getLayoutY() + row.getLayoutBounds().getMinY(); }
}
