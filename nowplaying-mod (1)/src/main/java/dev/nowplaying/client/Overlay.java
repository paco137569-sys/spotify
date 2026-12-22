package dev.nowplaying.client;

import dev.nowplaying.core.ModConfig;
import dev.nowplaying.core.Placement;
import dev.nowplaying.core.PlaybackState;
import dev.nowplaying.core.Visibility;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.resources.Identifier;

import java.util.Locale;

final class Overlay {
	static final int WIDTH = 176;
	private static final int PAD = 6;
	private static final int ART = 40;
	static final int HEIGHT = 68;
	private static final int GREEN = 0x1DB954;

	final Visibility visibility = new Visibility();
	private final ArtTexture art = new ArtTexture();
	/** Last track drawn, kept so the fade-out still has something to show. */
	private PlaybackState shown;

	void draw(GuiGraphicsExtractor graphics, PlaybackState state, ModConfig config) {
		long nowMs = System.nanoTime() / 1_000_000;
		float alpha = visibility.update(state, nowMs, config);
		if (state.hasTrack()) shown = state;
		if (shown == null || alpha <= 0.03f) return;

		Minecraft client = Minecraft.getInstance();
		if (client.gui.hud.isHidden() || client.debugEntries.isOverlayVisible()) return;
		// The move screen draws its own copy.
		if (client.gui.screen() instanceof MoveScreen) return;

		render(graphics, shown, config, alpha);
	}

	/** Draws the panel for the move screen: the last song, or a sample if there has been none. */
	void preview(GuiGraphicsExtractor graphics, ModConfig config) {
		PlaybackState state = shown != null ? shown : new PlaybackState(PlaybackState.Status.PAUSED,
				"Song title", "Artist name", "Album name", "", null, 72_000, 215_000, System.nanoTime(), "");
		render(graphics, state, config, 1f);
	}

	private void render(GuiGraphicsExtractor graphics, PlaybackState state, ModConfig config, float alpha) {
		float s = config.scale;
		graphics.pose().pushMatrix();
		graphics.pose().translate(Placement.x(config, WIDTH * s, graphics.guiWidth()),
				Placement.y(config, HEIGHT * s, graphics.guiHeight()));
		graphics.pose().scale(s);
		contents(graphics, Minecraft.getInstance().font, state, config, alpha);
		graphics.pose().popMatrix();
	}

	private void contents(GuiGraphicsExtractor g, Font font, PlaybackState state, ModConfig config, float alpha) {
		// Background with one-pixel rounded corners.
		int bg = color(0x121212, alpha * config.backgroundOpacity);
		g.fill(1, 0, WIDTH - 1, 1, bg);
		g.fill(0, 1, WIDTH, HEIGHT - 1, bg);
		g.fill(1, HEIGHT - 1, WIDTH - 1, HEIGHT, bg);

		Identifier cover = art.update(state);
		if (cover != null) {
			g.blit(GuiPipeline.TEXTURED, cover, PAD, PAD, 0f, 0f, ART, ART, ART, ART, color(0xFFFFFF, alpha));
		} else {
			g.fill(PAD, PAD, PAD + ART, PAD + ART, color(0x282828, alpha));
			g.centeredText(font, "\u266A", PAD + ART / 2, PAD + ART / 2 - 4, color(0xB3B3B3, alpha));
		}

		int textX = PAD + ART + PAD;
		int textWidth = WIDTH - textX - PAD;
		boolean album = config.showAlbum && !state.album().isEmpty();
		int textY = album ? PAD + 3 : PAD + 9;
		text(g, font, state.title(), textX, textY, textWidth, color(0xFFFFFF, alpha));
		text(g, font, state.artist(), textX, textY + 12, textWidth, color(0xB3B3B3, alpha));
		if (album) text(g, font, state.album(), textX, textY + 24, textWidth, color(0x7A7A7A, alpha));

		// Status icon: pause bars while paused, play triangle while playing.
		int iconY = PAD + ART + 4;
		int icon = color(GREEN, alpha);
		if (state.status() == PlaybackState.Status.PLAYING) {
			for (int i = 0; i < 4; i++) g.fill(PAD + i, iconY + i, PAD + i + 1, iconY + 7 - i, icon);
		} else {
			g.fill(PAD, iconY, PAD + 2, iconY + 7, icon);
			g.fill(PAD + 4, iconY, PAD + 6, iconY + 7, icon);
		}
		g.text(font, state.status() == PlaybackState.Status.PLAYING ? "Playing" : "Paused", PAD + 10, iconY, color(0xB3B3B3, alpha), false);

		long position = state.positionAt(System.nanoTime());
		String times = time(position) + " / " + time(state.durationMs());
		g.text(font, times, WIDTH - PAD - font.width(times), iconY, color(0xB3B3B3, alpha), false);

		int barY = HEIGHT - 6;
		int barWidth = WIDTH - PAD * 2;
		g.fill(PAD, barY, PAD + barWidth, barY + 2, color(0x4D4D4D, alpha));
		if (state.durationMs() > 0) {
			int filled = (int) (barWidth * (position / (double) state.durationMs()));
			g.fill(PAD, barY, PAD + filled, barY + 2, icon);
		}
	}

	private static void text(GuiGraphicsExtractor g, Font font, String value, int x, int y, int width, int color) {
		if (font.width(value) > width) value = font.plainSubstrByWidth(value, width - font.width("...")) + "...";
		g.text(font, value, x, y, color, false);
	}

	private static int color(int rgb, float alpha) {
		// The font renderer treats very low alpha as opaque, so clamp it up.
		int a = Math.clamp(Math.round(alpha * 255), 4, 255);
		return a << 24 | rgb;
	}

	private static String time(long ms) {
		long seconds = ms / 1000;
		return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
	}
}
