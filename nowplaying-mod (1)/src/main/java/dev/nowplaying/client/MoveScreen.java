package dev.nowplaying.client;

import dev.nowplaying.core.ModConfig;
import dev.nowplaying.core.Placement;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Drag to move, scroll to resize, right-click to reset, Esc to save. */
final class MoveScreen extends Screen {
	private final Overlay overlay;
	private final ModConfig config;
	private final Runnable save;
	private boolean dragging;
	private double grabX;
	private double grabY;

	MoveScreen(Overlay overlay, ModConfig config, Runnable save) {
		super(Component.literal("Move Now Playing"));
		this.overlay = overlay;
		this.config = config;
		this.save = save;
	}

	private float panelWidth() {
		return Overlay.WIDTH * config.scale;
	}

	private float panelHeight() {
		return Overlay.HEIGHT * config.scale;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		overlay.preview(graphics, config);
		graphics.centeredText(font, "Drag to move, scroll to resize, right-click to reset, Esc to save",
				width / 2, height / 2, 0xFFFFFFFF);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 1) {
			config.corner = ModConfig.Corner.TOP_RIGHT;
			config.marginX = 6;
			config.marginY = 6;
			config.scale = 1f;
			return true;
		}
		float x = Placement.x(config, panelWidth(), width);
		float y = Placement.y(config, panelHeight(), height);
		if (event.button() == 0 && event.x() >= x && event.x() < x + panelWidth()
				&& event.y() >= y && event.y() < y + panelHeight()) {
			dragging = true;
			grabX = event.x() - x;
			grabY = event.y() - y;
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (!dragging) return super.mouseDragged(event, dragX, dragY);
		Placement.moveTo(config, (float) (event.x() - grabX), (float) (event.y() - grabY),
				panelWidth(), panelHeight(), width, height);
		return true;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		dragging = false;
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		config.scale = Math.clamp(Math.round((config.scale + (float) Math.signum(scrollY) * 0.1f) * 10) / 10f, 0.5f, 3f);
		return true;
	}

	@Override
	public void removed() {
		// Runs however the screen is closed, so changes are never lost.
		save.run();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
