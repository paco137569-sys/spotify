package dev.nowplaying.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class ModConfig {
	public enum Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

	public enum Source { AUTO, WEB, WINDOWS }

	public boolean enabled = true;
	public Source source = Source.AUTO;
	/** Client ID of your Spotify app. Public by design; not a secret. */
	public String clientId = "";
	public int redirectPort = 8888;
	public int pollSeconds = 5;
	public Corner corner = Corner.TOP_RIGHT;
	public int marginX = 6;
	public int marginY = 6;
	public float scale = 1.0f;
	/** Seconds the overlay stays after a change. 0 means always visible. */
	public int displaySeconds = 8;
	public boolean showAlbum = true;
	public float backgroundOpacity = 0.75f;
	public int fadeMillis = 350;

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public static ModConfig load(Path file) {
		ModConfig config = null;
		try {
			if (Files.isRegularFile(file)) config = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), ModConfig.class);
		} catch (IOException | RuntimeException e) {
			System.err.println("[nowplaying] Could not read config, using defaults: " + e.getClass().getSimpleName());
			return new ModConfig(); // Leave the broken file for the user to fix.
		}
		if (config == null) {
			config = new ModConfig();
			config.save(file);
		}
		config.sanitize();
		return config;
	}

	public void sanitize() {
		if (source == null) source = Source.AUTO;
		if (corner == null) corner = Corner.TOP_RIGHT;
		if (clientId == null) clientId = "";
		if (redirectPort < 1024 || redirectPort > 65535) redirectPort = 8888;
		pollSeconds = Math.clamp(pollSeconds, 3, 60);
		displaySeconds = Math.clamp(displaySeconds, 0, 3600);
		scale = Float.isFinite(scale) ? Math.clamp(scale, 0.5f, 3f) : 1f;
		backgroundOpacity = Float.isFinite(backgroundOpacity) ? Math.clamp(backgroundOpacity, 0f, 1f) : 0.75f;
		fadeMillis = Math.clamp(fadeMillis, 0, 3000);
	}

	public void save(Path file) {
		try {
			Files.createDirectories(file.toAbsolutePath().getParent());
			Files.writeString(file, GSON.toJson(this), StandardCharsets.UTF_8);
		} catch (IOException e) {
			System.err.println("[nowplaying] Could not save config: " + e.getClass().getSimpleName());
		}
	}
}
