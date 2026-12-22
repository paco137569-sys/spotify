package dev.nowplaying.core;

public interface PlaybackSource extends AutoCloseable {
	void start();

	PlaybackState state();

	String name();

	@Override
	void close();
}
