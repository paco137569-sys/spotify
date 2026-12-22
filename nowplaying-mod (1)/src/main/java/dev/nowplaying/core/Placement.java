package dev.nowplaying.core;

/** Converts between the saved corner + margins and a top-left position on screen. */
public final class Placement {
	private Placement() {
	}

	private static boolean right(ModConfig.Corner c) {
		return c == ModConfig.Corner.TOP_RIGHT || c == ModConfig.Corner.BOTTOM_RIGHT;
	}

	private static boolean bottom(ModConfig.Corner c) {
		return c == ModConfig.Corner.BOTTOM_LEFT || c == ModConfig.Corner.BOTTOM_RIGHT;
	}

	public static float x(ModConfig config, float width, int screenWidth) {
		float x = right(config.corner) ? screenWidth - config.marginX - width : config.marginX;
		return Math.clamp(x, 0f, Math.max(0f, screenWidth - width));
	}

	public static float y(ModConfig config, float height, int screenHeight) {
		float y = bottom(config.corner) ? screenHeight - config.marginY - height : config.marginY;
		return Math.clamp(y, 0f, Math.max(0f, screenHeight - height));
	}

	/** Saves a dropped position relative to the nearest corner, so it survives window resizing. */
	public static void moveTo(ModConfig config, float x, float y, float width, float height, int screenWidth, int screenHeight) {
		x = Math.clamp(x, 0f, Math.max(0f, screenWidth - width));
		y = Math.clamp(y, 0f, Math.max(0f, screenHeight - height));
		boolean isRight = x + width / 2 > screenWidth / 2f;
		boolean isBottom = y + height / 2 > screenHeight / 2f;
		config.corner = isBottom
				? (isRight ? ModConfig.Corner.BOTTOM_RIGHT : ModConfig.Corner.BOTTOM_LEFT)
				: (isRight ? ModConfig.Corner.TOP_RIGHT : ModConfig.Corner.TOP_LEFT);
		config.marginX = Math.max(0, Math.round(isRight ? screenWidth - x - width : x));
		config.marginY = Math.max(0, Math.round(isBottom ? screenHeight - y - height : y));
	}
}
