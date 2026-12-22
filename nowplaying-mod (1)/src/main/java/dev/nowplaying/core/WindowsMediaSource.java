package dev.nowplaying.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Base64;

/** Reads the Spotify desktop app through Windows. No account, keys or internet needed. */
public final class WindowsMediaSource implements PlaybackSource {
	private final Path script;
	private volatile PlaybackState state = PlaybackState.unavailable("Starting Windows media reader");
	private volatile boolean closed;
	private volatile Process process;
	private byte[] art;
	private String artKey = "";

	public WindowsMediaSource(Path script) {
		this.script = script;
	}

	@Override
	public void start() {
		Thread thread = new Thread(this::run, "nowplaying-windows");
		thread.setDaemon(true);
		thread.start();
	}

	private void run() {
		try {
			Files.createDirectories(script.toAbsolutePath().getParent());
			try (InputStream in = WindowsMediaSource.class.getResourceAsStream("/assets/nowplaying/media-session.ps1")) {
				if (in == null) throw new IOException("script missing from jar");
				Files.copy(in, script, StandardCopyOption.REPLACE_EXISTING);
			}
			// Full path, so a powershell.exe dropped in the game folder is never picked up.
			String root = System.getenv().getOrDefault("SystemRoot", "C:\\Windows");
			String powershell = root + "\\System32\\WindowsPowerShell\\v1.0\\powershell.exe";
			for (int attempt = 0; attempt < 3 && !closed; attempt++) {
				process = new ProcessBuilder(powershell, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
						"-File", script.toAbsolutePath().toString(), "-ParentPid", Long.toString(ProcessHandle.current().pid()))
						.redirectError(ProcessBuilder.Redirect.DISCARD)
						.start();
				if (closed) process.destroy();
				try (BufferedReader out = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
					String line;
					while (!closed && (line = out.readLine()) != null) accept(line);
				}
				if (!closed) Thread.sleep(3000);
			}
			if (!closed) state = PlaybackState.unavailable("Windows media reader stopped. PowerShell may be blocked on this PC.");
		} catch (IOException e) {
			state = PlaybackState.unavailable("Cannot start Windows media reader: " + e.getMessage());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} finally {
			Process p = process;
			if (p != null) p.destroy();
		}
	}

	/** Handles one JSON line from the script. */
	public void accept(String line) {
		try {
			JsonObject json = JsonParser.parseString(line.replace("\uFEFF", "")).getAsJsonObject();
			String status = json.get("status").getAsString();
			if (status.equals("nothing")) {
				state = PlaybackState.nothing();
				return;
			}
			if (status.equals("error")) {
				state = PlaybackState.unavailable("Windows media session: " + json.get("message").getAsString());
				return;
			}
			if (json.has("newTrack")) {
				art = null;
				artKey = "";
			}
			if (json.has("art")) {
				art = Base64.getDecoder().decode(json.get("art").getAsString());
				artKey = "win:" + Arrays.hashCode(art);
			}
			state = new PlaybackState(status.equals("playing") ? PlaybackState.Status.PLAYING : PlaybackState.Status.PAUSED,
					json.get("title").getAsString(), json.get("artist").getAsString(), json.get("album").getAsString(),
					artKey, art, json.get("position").getAsLong(), json.get("duration").getAsLong(), System.nanoTime(), "");
		} catch (RuntimeException ignored) {
			// Not one of our lines.
		}
	}

	@Override
	public PlaybackState state() {
		return state;
	}

	@Override
	public String name() {
		return "Windows media session";
	}

	@Override
	public void close() {
		closed = true;
		Process p = process;
		if (p != null) p.destroy();
	}
}
