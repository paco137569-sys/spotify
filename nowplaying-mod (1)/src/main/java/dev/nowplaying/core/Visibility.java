package dev.nowplaying.core;

/** Decides when the overlay shows, and fades it in and out. */
public final class Visibility {
	private String lastTrack = "";
	private PlaybackState.Status lastStatus;
	private long showUntil;
	private long lastFrame;
	private float alpha;

	/** Keeps the overlay up for another full period, e.g. when the key is pressed. */
	public void bump(long nowMs, int displaySeconds) {
		showUntil = nowMs + displaySeconds * 1000L;
	}

	public float update(PlaybackState state, long nowMs, ModConfig config) {
		boolean target = false;
		if (state.hasTrack()) {
			// A new song, or pause/resume, brings the overlay back.
			if (!state.trackKey().equals(lastTrack) || state.status() != lastStatus) {
				lastTrack = state.trackKey();
				lastStatus = state.status();
				bump(nowMs, config.displaySeconds);
			}
			target = config.enabled && (config.displaySeconds == 0 || nowMs < showUntil);
		} else if (state.status() == PlaybackState.Status.NOTHING) {
			lastTrack = "";
		}
		long elapsed = lastFrame == 0 ? 0 : Math.min(100, nowMs - lastFrame);
		lastFrame = nowMs;
		float step = config.fadeMillis == 0 ? 1f : elapsed / (float) config.fadeMillis;
		alpha = Math.clamp(alpha + (target ? step : -step), 0f, 1f);
		return alpha;
	}
}
