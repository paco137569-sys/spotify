package dev.nowplaying.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class WebApiSource implements PlaybackSource {
	private final HttpClient http;
	private final SpotifyAuth auth;
	private final String clientId;
	private final String apiBase;
	private final long playingPollMs;
	private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "nowplaying-spotify");
		t.setDaemon(true);
		return t;
	});
	private volatile PlaybackState state = PlaybackState.unavailable("Connecting to Spotify");
	private String artUrl = "";
	private byte[] artBytes;
	private int failures;

	public WebApiSource(HttpClient http, SpotifyAuth auth, String clientId, int pollSeconds) {
		this(http, auth, clientId, pollSeconds, "https://api.spotify.com");
	}

	public WebApiSource(HttpClient http, SpotifyAuth auth, String clientId, int pollSeconds, String apiBase) {
		this.http = http;
		this.auth = auth;
		this.clientId = clientId;
		this.apiBase = apiBase;
		this.playingPollMs = Math.max(3, pollSeconds) * 1000L;
	}

	@Override
	public void start() {
		schedule(0);
	}

	private void schedule(long delayMs) {
		try {
			executor.schedule(() -> {
				long next = poll();
				if (next >= 0) schedule(next);
			}, delayMs, TimeUnit.MILLISECONDS);
		} catch (RejectedExecutionException ignored) {
			// Closed.
		}
	}

	/** Polls once and returns the delay before the next poll, or -1 to stop. */
	public long poll() {
		try {
			HttpResponse<String> response = request(auth.accessToken(clientId));
			if (response.statusCode() == 401) {
				auth.invalidateAccessToken();
				response = request(auth.accessToken(clientId));
			}
			int code = response.statusCode();
			if (code == 429) {
				long wait = response.headers().firstValue("Retry-After").map(WebApiSource::seconds).orElse(30L);
				state = PlaybackState.unavailable("Spotify rate limit, waiting " + wait + "s");
				return Math.max(1, wait) * 1000;
			}
			if (code == 204) {
				failures = 0;
				state = PlaybackState.nothing();
				return 10_000;
			}
			if (code == 403) {
				state = PlaybackState.unavailable("Spotify refused access. The app owner needs Premium and your account must be added under User Management.");
				return 60_000;
			}
			if (code != 200) throw new IOException("HTTP " + code);
			failures = 0;
			state = parse(JsonParser.parseString(response.body()).getAsJsonObject());
			if (state.status() != PlaybackState.Status.PLAYING) return 10_000;
			// Check again just after the track should end, so changes show quickly.
			long remaining = state.durationMs() - state.positionMs();
			return Math.max(1000, Math.min(playingPollMs, remaining + 700));
		} catch (SpotifyAuth.SignInRequired e) {
			state = PlaybackState.unavailable(e.getMessage() + ". Run /nowplaying login");
			return -1;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return -1;
		} catch (Exception e) {
			failures = Math.min(failures + 1, 4);
			state = PlaybackState.unavailable("Cannot reach Spotify (" + e.getClass().getSimpleName() + ")");
			return 5_000L << (failures - 1);
		}
	}

	private static long seconds(String value) {
		try {
			return Long.parseLong(value.trim());
		} catch (NumberFormatException e) {
			return 30;
		}
	}

	private HttpResponse<String> request(String token) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(apiBase + "/v1/me/player/currently-playing?additional_types=episode"))
				.timeout(Duration.ofSeconds(15))
				.header("Authorization", "Bearer " + token)
				.build();
		return http.send(request, HttpResponse.BodyHandlers.ofString());
	}

	private PlaybackState parse(JsonObject json) {
		JsonObject item = object(json, "item");
		if (item == null) return PlaybackState.nothing(); // Ads and private sessions have no item.
		boolean playing = json.has("is_playing") && json.get("is_playing").getAsBoolean();
		JsonObject album = object(item, "album");
		JsonObject show = object(item, "show");
		List<String> artists = new ArrayList<>();
		if (item.has("artists")) {
			for (JsonElement a : item.getAsJsonArray("artists")) artists.add(string(a.getAsJsonObject(), "name"));
		}
		if (artists.isEmpty() && show != null) artists.add(string(show, "name"));

		JsonObject imageOwner = album != null ? album : item;
		String url = pickImage(imageOwner.has("images") ? imageOwner.getAsJsonArray("images") : null);
		if (!url.equals(artUrl)) {
			byte[] downloaded = download(url);
			artUrl = downloaded != null ? url : ""; // A failed download is retried next poll.
			artBytes = downloaded;
		}
		return new PlaybackState(playing ? PlaybackState.Status.PLAYING : PlaybackState.Status.PAUSED,
				string(item, "name"), String.join(", ", artists), album != null ? string(album, "name") : "",
				artBytes != null ? url : "", artBytes,
				json.has("progress_ms") && !json.get("progress_ms").isJsonNull() ? json.get("progress_ms").getAsLong() : 0,
				item.has("duration_ms") ? item.get("duration_ms").getAsLong() : 0,
				System.nanoTime(), "");
	}

	/** Smallest image that is still at least 128px wide. */
	private static String pickImage(JsonArray images) {
		if (images == null) return "";
		String best = "";
		int bestWidth = Integer.MAX_VALUE;
		for (JsonElement e : images) {
			JsonObject image = e.getAsJsonObject();
			int width = image.has("width") && !image.get("width").isJsonNull() ? image.get("width").getAsInt() : 640;
			if (width >= 128 && width < bestWidth) {
				best = string(image, "url");
				bestWidth = width;
			}
		}
		if (best.isEmpty() && !images.isEmpty()) best = string(images.get(0).getAsJsonObject(), "url");
		return best;
	}

	private byte[] download(String url) {
		if (!url.startsWith("https://") && !url.startsWith(apiBase)) return null;
		try {
			HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).build();
			HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
			return response.statusCode() == 200 ? response.body() : null;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		} catch (IOException | IllegalArgumentException e) {
			return null;
		}
	}

	private static JsonObject object(JsonObject parent, String key) {
		JsonElement e = parent.get(key);
		return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
	}

	private static String string(JsonObject parent, String key) {
		JsonElement e = parent.get(key);
		return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
	}

	@Override
	public PlaybackState state() {
		return state;
	}

	@Override
	public String name() {
		return "Spotify Web API";
	}

	@Override
	public void close() {
		executor.shutdownNow();
	}
}
