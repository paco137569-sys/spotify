package dev.nowplaying.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/** Authorization Code with PKCE: no client secret exists anywhere. */
public final class SpotifyAuth {
	private static final String SCOPE = "user-read-currently-playing";

	/** The user has to sign in again. */
	public static final class SignInRequired extends IOException {
		SignInRequired(String message) {
			super(message);
		}
	}

	public record Pending(URI authorizeUrl, CompletableFuture<Void> done, ServerSocket server) {
		public void cancel() {
			try {
				server.close();
			} catch (IOException ignored) {
				// Already closed.
			}
		}
	}

	private final HttpClient http;
	private final TokenStore store;
	private final String accountsBase;
	private String accessToken;
	private long expiresAtMillis;
	private int generation;

	public SpotifyAuth(HttpClient http, TokenStore store) {
		this(http, store, "https://accounts.spotify.com");
	}

	public SpotifyAuth(HttpClient http, TokenStore store, String accountsBase) {
		this.http = http;
		this.store = store;
		this.accountsBase = accountsBase;
	}

	public boolean signedIn() {
		return store.exists();
	}

	public synchronized void signOut() {
		generation++;
		accessToken = null;
		store.clear();
	}

	/** Opens a one-shot listener on 127.0.0.1 and returns the URL the user must visit. */
	public Pending beginLogin(String clientId, int port) throws IOException {
		ServerSocket server = new ServerSocket(port, 4, InetAddress.getByName("127.0.0.1"));
		server.setSoTimeout(1000);
		String verifier = random(64);
		String state = random(24);
		String redirect = "http://127.0.0.1:" + server.getLocalPort() + "/callback";
		URI url = URI.create(accountsBase + "/authorize?" + form(Map.of(
				"client_id", clientId,
				"response_type", "code",
				"redirect_uri", redirect,
				"scope", SCOPE,
				"state", state,
				"code_challenge_method", "S256",
				"code_challenge", challenge(verifier))));

		CompletableFuture<Void> done = new CompletableFuture<>();
		Thread thread = new Thread(() -> {
			try (server) {
				String code = awaitCode(server, state);
				exchange(clientId, code, redirect, verifier);
				done.complete(null);
			} catch (Exception e) {
				done.completeExceptionally(e);
			}
		}, "nowplaying-login");
		thread.setDaemon(true);
		thread.start();
		return new Pending(url, done, server);
	}

	private String awaitCode(ServerSocket server, String state) throws IOException {
		long deadline = System.currentTimeMillis() + Duration.ofMinutes(5).toMillis();
		while (System.currentTimeMillis() < deadline) {
			try (Socket socket = server.accept()) {
				socket.setSoTimeout(5000);
				BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
				String line = in.readLine();
				if (line == null) continue;
				String[] parts = line.split(" ");
				if (parts.length < 2 || !parts[1].startsWith("/callback?")) {
					reply(socket, "404 Not Found", "Not found");
					continue;
				}
				Map<String, String> query = parse(parts[1].substring("/callback?".length()));
				// Ignore anything that does not carry our state value.
				if (!state.equals(query.get("state"))) {
					reply(socket, "400 Bad Request", "State mismatch");
					continue;
				}
				String code = query.get("code");
				if (code == null) {
					reply(socket, "200 OK", "Sign-in was cancelled. You can close this tab.");
					throw new IOException("Sign-in was declined");
				}
				reply(socket, "200 OK", "Almost done. Return to Minecraft; you can close this tab.");
				return code;
			} catch (SocketTimeoutException ignored) {
				// Keep waiting until the deadline.
			}
		}
		throw new IOException("Sign-in timed out");
	}

	private static void reply(Socket socket, String status, String body) throws IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		OutputStream out = socket.getOutputStream();
		out.write(("HTTP/1.1 " + status + "\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: "
				+ bytes.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
		out.write(bytes);
		out.flush();
	}

	private void exchange(String clientId, String code, String redirect, String verifier) throws Exception {
		JsonObject json = token(Map.of(
				"grant_type", "authorization_code",
				"code", code,
				"redirect_uri", redirect,
				"client_id", clientId,
				"code_verifier", verifier));
		synchronized (this) {
			generation++;
			accept(json);
		}
	}

	/** Returns a valid access token, refreshing if needed. */
	public synchronized String accessToken(String clientId) throws IOException, InterruptedException {
		if (accessToken != null && System.currentTimeMillis() < expiresAtMillis) return accessToken;
		String refresh = store.load();
		if (refresh == null) throw new SignInRequired("Not signed in");
		int before = generation;
		JsonObject json = token(Map.of(
				"grant_type", "refresh_token",
				"refresh_token", refresh,
				"client_id", clientId));
		if (before != generation) throw new SignInRequired("Signed out");
		accept(json);
		return accessToken;
	}

	public synchronized void invalidateAccessToken() {
		accessToken = null;
	}

	private void accept(JsonObject json) throws IOException {
		accessToken = json.get("access_token").getAsString();
		expiresAtMillis = System.currentTimeMillis() + (json.get("expires_in").getAsLong() - 60) * 1000;
		if (json.has("refresh_token")) store.save(json.get("refresh_token").getAsString());
	}

	private JsonObject token(Map<String, String> body) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(accountsBase + "/api/token"))
				.timeout(Duration.ofSeconds(15))
				.header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString(form(body)))
				.build();
		HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
		if (response.statusCode() == 200) return JsonParser.parseString(response.body()).getAsJsonObject();
		// Never put the response or request body into an exception: they can hold tokens.
		if (response.body().contains("invalid_grant")) {
			store.clear();
			throw new SignInRequired("Spotify sign-in expired");
		}
		throw new IOException("Spotify token request failed (HTTP " + response.statusCode() + ")");
	}

	private static String random(int bytes) {
		byte[] data = new byte[bytes];
		new SecureRandom().nextBytes(data);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
	}

	static String challenge(String verifier) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
			return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private static String form(Map<String, String> values) {
		return values.entrySet().stream()
				.map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
				.collect(Collectors.joining("&"));
	}

	private static Map<String, String> parse(String query) {
		Map<String, String> result = new HashMap<>();
		for (String pair : query.split("&")) {
			int i = pair.indexOf('=');
			if (i > 0) {
				try {
					result.put(pair.substring(0, i), URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
				} catch (IllegalArgumentException ignored) {
					// Malformed escape: drop the pair.
				}
			}
		}
		return result;
	}
}
