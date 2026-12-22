package dev.nowplaying.core;

/** Immutable snapshot of what a source last saw. Safe to hand between threads. */
public record PlaybackState(Status status, String title, String artist, String album,
		String artKey, byte[] art, long positionMs, long durationMs, long sampledAtNanos, String message) {
	public enum Status { PLAYING, PAUSED, NOTHING, UNAVAILABLE }

	public static PlaybackState nothing() {
		return new PlaybackState(Status.NOTHING, "", "", "", "", null, 0, 0, System.nanoTime(), "Nothing is playing");
	}

	public static PlaybackState unavailable(String why) {
		return new PlaybackState(Status.UNAVAILABLE, "", "", "", "", null, 0, 0, System.nanoTime(), why);
	}

	public boolean hasTrack() {
		return status == Status.PLAYING || status == Status.PAUSED;
	}

	public String trackKey() {
		return title + '\u0000' + artist + '\u0000' + album;
	}

	/** Position estimated locally, so the bar moves smoothly between polls. */
	public long positionAt(long nowNanos) {
		long p = positionMs;
		if (status == Status.PLAYING) p += Math.max(0, (nowNanos - sampledAtNanos) / 1_000_000);
		return Math.max(0, durationMs > 0 ? Math.min(p, durationMs) : p);
	}
}
