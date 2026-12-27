package ir.taha.tpaescape.gui;

import ir.taha.tpaescape.EscapeManager;
import ir.taha.tpaescape.config.EscapeConfig;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

public final class EscapeSettingsScreen extends Screen {
    private static final int PANEL_WIDTH = 360;
    private static final double MIN_DISTANCE = 100.0;
    private static final double MAX_DISTANCE = 2000.0;
    private static final double MIN_RADIUS = 10.0;
    private static final double MAX_RADIUS = 250.0;

    private static final String[] DIRECTION_NAMES = {"Forward", "Backward", "Left", "Right", "Up", "Down"};
    // Grid positions (column, row) for the six direction buttons.
    private static final int[][] DIRECTION_GRID = {
            {0, 0}, // Forward
            {0, 1}, // Backward
            {1, 0}, // Left
            {2, 0}, // Right
            {1, 1}, // Up
            {2, 1}  // Down
    };

    private final Screen parent;
    private int left;
    private int top;
    private int hintTicks = 0;

    private Button autoTpaButton;
    private Button autoAcceptButton;
    private Button nearbyButton;
    private Button noclipButton;
    private Button[] directionButtons;
    private Button modeButton;

    public EscapeSettingsScreen(Screen parent) {
        // Display name: \u0637\u0627\u0647\u0627 + 003 ("\u0637\u0627\u0647\u0627003"); written with
        // unicode escapes so the source file stays plain ASCII.
        super(Component.literal("\u0637\u0627\u0647\u0627" + "003 - Settings"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        EscapeConfig cfg = EscapeConfig.get();
        this.left = (this.width - PANEL_WIDTH) / 2;
        this.top = Math.max(4, (this.height - 236) / 2);

        int half = (PANEL_WIDTH - 8) / 2;
        int xRight = left + half + 8;

        // Row 1
        autoTpaButton = Button.builder(Component.empty(), b -> {
            cfg.autoEscapeOnTpa = !cfg.autoEscapeOnTpa;
            if (!cfg.autoEscapeOnTpa) {
                cfg.autoAcceptTpa = false;
            }
            cfg.save();
            refreshLabels();
        }).bounds(left, top + 28, half, 20).build();

        autoAcceptButton = Button.builder(Component.empty(), b -> {
            if (!cfg.autoEscapeOnTpa) {
                return;
            }
            cfg.autoAcceptTpa = !cfg.autoAcceptTpa;
            cfg.save();
            refreshLabels();
        }).bounds(xRight, top + 28, half, 20).build();

        // Row 2
        nearbyButton = Button.builder(Component.empty(), b -> {
            cfg.escapeOnNearby = !cfg.escapeOnNearby;
            cfg.save();
            refreshLabels();
        }).bounds(left, top + 51, half, 20).build();

        noclipButton = Button.builder(Component.empty(), b -> {
            cfg.noclip = !cfg.noclip;
            cfg.save();
            refreshLabels();
        }).bounds(xRight, top + 51, half, 20).build();

        addRenderableWidget(autoTpaButton);
        addRenderableWidget(autoAcceptButton);
        addRenderableWidget(nearbyButton);
        addRenderableWidget(noclipButton);

        // Direction grid: 3 columns x 2 rows
        directionButtons = new Button[6];
        int dirW = 116;
        int dirGap = 6;
        for (int i = 0; i < 6; i++) {
            final int index = i;
            int col = DIRECTION_GRID[i][0];
            int row = DIRECTION_GRID[i][1];
            int x = left + col * (dirW + dirGap);
            int y = top + 86 + row * 22;
            directionButtons[i] = Button.builder(Component.empty(), b -> toggleDirection(index, cfg))
                    .bounds(x, y, dirW, 20).build();
            addRenderableWidget(directionButtons[i]);
        }

        // Sliders
        addRenderableWidget(new EscapeSlider(left, top + 132, PANEL_WIDTH, 20, SliderKind.DISTANCE,
                (cfg.distance - MIN_DISTANCE) / (MAX_DISTANCE - MIN_DISTANCE)));
        addRenderableWidget(new EscapeSlider(left, top + 154, PANEL_WIDTH, 20, SliderKind.RADIUS,
                (cfg.triggerRadius - MIN_RADIUS) / (MAX_RADIUS - MIN_RADIUS)));

        // Mode cycle button
        modeButton = Button.builder(Component.empty(), b -> {
            cfg.escapeMode = cfg.escapeMode.next();
            b.setMessage(Component.literal(modeLabel(cfg)));
            cfg.save();
        }).bounds(left, top + 176, PANEL_WIDTH, 20).build();
        addRenderableWidget(modeButton);

        // Bottom row: Escape Now | Reset Defaults | Save & Close
        int third = (PANEL_WIDTH - 12) / 3;
        int x1 = left;
        int x2 = left + third + 6;
        int x3 = left + (third + 6) * 2;
        int by = top + 200;

        Button escapeNow = Button.builder(Component.literal("Escape Now"), b -> {
            cfg.save();
            if (this.minecraft != null) {
                this.minecraft.setScreen(this.parent);
                EscapeManager.get().startEscape("Manual button");
            }
        }).bounds(x1, by, third, 20).build();

        Button reset = Button.builder(Component.literal("Reset Defaults"), b -> {
            cfg.resetToDefaults();
            cfg.save();
            if (this.minecraft != null) {
                this.minecraft.setScreen(new EscapeSettingsScreen(this.parent));
            }
        }).bounds(x2, by, third, 20).build();

        Button saveClose = Button.builder(Component.literal("Save & Close"), b -> this.onClose())
                .bounds(x3, by, third, 20).build();

        addRenderableWidget(escapeNow);
        addRenderableWidget(reset);
        addRenderableWidget(saveClose);

        refreshLabels();
    }

    private void toggleDirection(int index, EscapeConfig cfg) {
        if (!cfg.toggleDirection(index)) {
            hintTicks = 80;
            return;
        }
        hintTicks = 0;
        cfg.save();
        refreshLabels();
    }

    private void refreshLabels() {
        EscapeConfig cfg = EscapeConfig.get();
        autoTpaButton.setMessage(Component.literal("Auto escape on TPA: " + onOff(cfg.autoEscapeOnTpa)));
        autoAcceptButton.setMessage(Component.literal("Auto-accept TPA: " + (cfg.autoEscapeOnTpa ? onOff(cfg.autoAcceptTpa) : "OFF (TPA escape off)")));
        autoAcceptButton.active = cfg.autoEscapeOnTpa;
        nearbyButton.setMessage(Component.literal("Nearby enemy escape: " + onOff(cfg.escapeOnNearby)));
        noclipButton.setMessage(Component.literal("Noclip (through blocks): " + onOff(cfg.noclip)));

        boolean[] flags = cfg.directionFlags();
        for (int i = 0; i < directionButtons.length; i++) {
            directionButtons[i].setMessage(Component.literal(DIRECTION_NAMES[i] + ": " + onOff(flags[i])));
        }
        modeButton.setMessage(Component.literal(modeLabel(cfg)));
    }

    private static String modeLabel(EscapeConfig cfg) {
        return "Mode: " + cfg.escapeMode.displayName() + " (click to change)";
    }

    private static String onOff(boolean value) {
        return value ? "ON" : "OFF";
    }

    @Override
    public void tick() {
        super.tick();
        if (hintTicks > 0) {
            hintTicks--;
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        EscapeConfig cfg = EscapeConfig.get();

        graphics.drawCenteredString(this.font, this.title, this.width / 2, top + 6, 0xFFFFFF);
        graphics.drawCenteredString(this.font, Component.literal("Status: " + EscapeManager.get().statusLine()),
                this.width / 2, top + 17, EscapeManager.get().isBusy() ? 0xFFFF55 : 0xB0B0B0);

        String dirTitle = hintTicks > 0
                ? "At least one direction must stay ON"
                : "Escape direction (relative to where you are facing)";
        graphics.drawCenteredString(this.font, Component.literal(dirTitle), this.width / 2, top + 74,
                hintTicks > 0 ? 0xFF5555 : 0xE0E0E0);
    }

    // Note: 1.21.11 changed the mouse handlers to MouseButtonEvent objects, so the old
    // mouseReleased(double, double, int) override is intentionally not present here.
    // Slider values are written into EscapeConfig in applyValue() and persisted in
    // onClose() / removed().

    @Override
    public void onClose() {
        EscapeConfig.get().save();
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }

    @Override
    public void removed() {
        EscapeConfig.get().save();
        super.removed();
    }

    private enum SliderKind {
        DISTANCE,
        RADIUS
    }

    private static final class EscapeSlider extends AbstractSliderButton {
        private final SliderKind kind;

        EscapeSlider(int x, int y, int width, int height, SliderKind kind, double normalizedValue) {
            super(x, y, width, height, Component.empty(), Mth.clamp(normalizedValue, 0.0, 1.0));
            this.kind = kind;
            this.updateMessage();
        }

        @Override
        protected void updateMessage() {
            if (kind == SliderKind.DISTANCE) {
                setMessage(Component.literal("Escape distance: " + getDistance() + " blocks"));
            } else {
                setMessage(Component.literal("Trigger radius: " + getRadius() + " blocks (nearby enemy)"));
            }
        }

        @Override
        protected void applyValue() {
            EscapeConfig cfg = EscapeConfig.get();
            if (kind == SliderKind.DISTANCE) {
                cfg.distance = getDistance();
            } else {
                cfg.triggerRadius = getRadius();
            }
        }

        private int getDistance() {
            double raw = MIN_DISTANCE + this.value * (MAX_DISTANCE - MIN_DISTANCE);
            return (int) (Math.round(raw / 10.0) * 10L);
        }

        private int getRadius() {
            double raw = MIN_RADIUS + this.value * (MAX_RADIUS - MIN_RADIUS);
            return (int) (Math.round(raw / 5.0) * 5L);
        }
    }
}
