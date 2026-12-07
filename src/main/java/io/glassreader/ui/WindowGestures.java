package io.glassreader.ui;

import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;

final class WindowGestures {
    private final Stage stage;
    private final Scene scene;
    private double pressX, pressY, startX, startY, startWidth, startHeight;
    private int edgeX, edgeY;
    private boolean moving;

    WindowGestures(Stage stage, Scene scene, Node dragHandle) {
        this.stage = stage;
        this.scene = scene;
        dragHandle.setOnMousePressed(event -> {
            if (event.getButton() == MouseButton.PRIMARY && !isControl(event.getPickResult().getIntersectedNode())) {
                record(event);
                moving = true;
            }
        });
        dragHandle.setOnMouseDragged(event -> {
            if (moving && event.isPrimaryButtonDown()) {
                stage.setX(startX + event.getScreenX() - pressX);
                stage.setY(startY + event.getScreenY() - pressY);
            }
        });
        scene.addEventFilter(MouseEvent.MOUSE_MOVED, event -> {
            edges(event);
            scene.setCursor(edgeX == 0 && edgeY == 0 ? Cursor.DEFAULT
                    : edgeX == 0 ? Cursor.V_RESIZE : edgeY == 0 ? Cursor.H_RESIZE
                    : edgeX == edgeY ? Cursor.NW_RESIZE : Cursor.NE_RESIZE);
        });
        scene.addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
            if (event.getButton() != MouseButton.PRIMARY) return;
            edges(event);
            if (edgeX == 0 && edgeY == 0) return;
            record(event);
            event.consume();
        });
        scene.addEventFilter(MouseEvent.MOUSE_DRAGGED, event -> {
            if (!event.isPrimaryButtonDown() || (edgeX == 0 && edgeY == 0)) return;
            double width = Math.max(stage.getMinWidth(), startWidth + edgeX * (event.getScreenX() - pressX));
            double height = Math.max(stage.getMinHeight(), startHeight + edgeY * (event.getScreenY() - pressY));
            if (edgeX < 0) stage.setX(startX + startWidth - width);
            if (edgeY < 0) stage.setY(startY + startHeight - height);
            stage.setWidth(width);
            stage.setHeight(height);
            event.consume();
        });
        scene.addEventFilter(MouseEvent.MOUSE_RELEASED, event -> {
            moving = false;
            edgeX = 0;
            edgeY = 0;
        });
    }

    static boolean isControl(Node node) {
        for (Node ancestor = node; ancestor != null; ancestor = ancestor.getParent()) {
            if (ancestor instanceof Control && !(ancestor instanceof Label)) return true;
        }
        return false;
    }

    private void edges(MouseEvent event) {
        double x = event.getSceneX();
        double y = event.getSceneY();
        edgeX = x < 6 ? -1 : x > scene.getWidth() - 6 ? 1 : 0;
        edgeY = y < 6 ? -1 : y > scene.getHeight() - 6 ? 1 : 0;
    }

    private void record(MouseEvent event) {
        pressX = event.getScreenX();
        pressY = event.getScreenY();
        startX = stage.getX();
        startY = stage.getY();
        startWidth = stage.getWidth();
        startHeight = stage.getHeight();
    }
}
