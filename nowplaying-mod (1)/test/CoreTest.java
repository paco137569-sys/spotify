import com.sun.net.httpserver.HttpServer;
import dev.nowplaying.core.*;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.concurrent.TimeUnit;

public class CoreTest {
	static int checks;
	static void check(boolean ok, String what) {
		if (!ok) throw new AssertionError(what);
		checks++;
		System.out.println("ok  " + what);
	}

	public static void main(String[] args) throws Exception {
		ByteArrayOutputStream jpg = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB), "jpg", jpg);
		check(Artwork.decode(jpg.toByteArray()).length == 128 * 128, "JPEG cover decodes to 128x128");

		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		String base = "http://127.0.0.1:" + server.getAddress().getPort();
		int[] api = {200};
		String[] grant = {"ok"};
		List<String> tokenBodies = new ArrayList<>();
		server.createContext("/api/token", x -> {
			tokenBodies.add(new String(x.getRequestBody().readAllBytes()));
			byte[] b = (grant[0].equals("ok") ? "{\"access_token\":\"AAA\",\"expires_in\":3600,\"refresh_token\":\"RRR\"}"
					: "{\"error\":\"invalid_grant\"}").getBytes();
			x.sendResponseHeaders(grant[0].equals("ok") ? 200 : 400, b.length);
			x.getResponseBody().write(b);
			x.close();
		});
		server.createContext("/v1/me/player/currently-playing", x -> {
			int code = api[0];
			if (code == 401) api[0] = 200; // succeeds after one refresh
			byte[] b = ("{\"is_playing\":true,\"progress_ms\":1000,\"item\":{\"name\":\"Song\",\"duration_ms\":200000,"
					+ "\"artists\":[{\"name\":\"A\"},{\"name\":\"B\"}],\"album\":{\"name\":\"Alb\",\"images\":["
					+ "{\"url\":\"" + base + "/big\",\"width\":640},{\"url\":\"" + base + "/mid\",\"width\":300},{\"url\":\"" + base + "/tiny\",\"width\":64}]}}}").getBytes();
			if (code == 429) x.getResponseHeaders().add("Retry-After", "17");
			x.sendResponseHeaders(code, code == 200 ? b.length : -1);
			if (code == 200) x.getResponseBody().write(b);
			x.close();
		});
		List<String> images = new ArrayList<>();
		server.createContext("/mid", x -> {
			images.add("mid");
			x.sendResponseHeaders(200, jpg.size());
			x.getResponseBody().write(jpg.toByteArray());
			x.close();
		});
		server.start();

		Path dir = Files.createTempDirectory("np");
		TokenStore store = new TokenStore(dir.resolve("token.dat"));
		HttpClient http = HttpClient.newHttpClient();
		SpotifyAuth auth = new SpotifyAuth(http, store, base);

		SpotifyAuth.Pending pending = auth.beginLogin("cid", 0);
		Map<String, String> q = new HashMap<>();
		for (String p : pending.authorizeUrl().getRawQuery().split("&")) {
			String[] kv = p.split("=", 2);
			q.put(kv[0], URLDecoder.decode(kv[1], "UTF-8"));
		}
		check(q.get("redirect_uri").startsWith("http://127.0.0.1:") && q.get("code_challenge_method").equals("S256"), "login uses loopback redirect and PKCE");
		check(!q.containsKey("client_secret"), "no client secret");
		var forged = http.send(HttpRequest.newBuilder(URI.create(q.get("redirect_uri") + "?code=evil&state=wrong")).build(), HttpResponse.BodyHandlers.ofString());
		check(forged.statusCode() == 400 && !pending.done().isDone(), "callback with wrong state is rejected");
		http.send(HttpRequest.newBuilder(URI.create(q.get("redirect_uri") + "?code=good&state=" + q.get("state"))).build(), HttpResponse.BodyHandlers.ofString());
		pending.done().get(10, TimeUnit.SECONDS);
		check(tokenBodies.get(0).contains("code=good") && tokenBodies.get(0).contains("code_verifier="), "code exchanged with verifier");
		check(store.load().equals("RRR"), "refresh token saved");
		check(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("token.dat"))).equals("rw-------"), "token file is owner-only (non-Windows)");
		check(!Files.readString(dir.resolve("token.dat")).contains("AAA"), "access token never written");

		WebApiSource web = new WebApiSource(http, auth, "cid", 5, base);
		long next = web.poll();
		PlaybackState s = web.state();
		check(s.status() == PlaybackState.Status.PLAYING && s.title().equals("Song") && s.artist().equals("A, B") && s.album().equals("Alb"), "track parsed");
		check(next == 5000 && s.art() != null, "5s poll while playing, cover fetched at 300px");
		web.poll();
		check(images.size() == 1, "cover downloaded once per album");
		check(s.positionAt(s.sampledAtNanos() + 2_000_000_000L) == 3000, "progress advances between polls");
		check(s.positionAt(s.sampledAtNanos() + 999_000_000_000L) == 200000, "progress clamps at duration");
		api[0] = 204;
		check(web.poll() == 10000 && web.state().status() == PlaybackState.Status.NOTHING, "204 means nothing playing, slower poll");
		api[0] = 429;
		check(web.poll() == 17000, "429 honours Retry-After");
		api[0] = 403;
		check(web.poll() == 60000 && web.state().message().contains("Premium"), "403 explains the cause");
		api[0] = 500;
		check(web.poll() == 5000 && web.poll() == 10000, "server errors back off");
		int before = tokenBodies.size();
		api[0] = 401;
		web.poll();
		check(tokenBodies.size() == before + 1 && web.state().hasTrack(), "401 refreshes once and recovers");
		grant[0] = "bad";
		auth.invalidateAccessToken();
		check(web.poll() == -1 && !store.exists() && web.state().message().contains("login"), "expired sign-in stops polling and asks to log in");
		web.close();
		server.stop(0);

		WindowsMediaSource win = new WindowsMediaSource(dir.resolve("x.ps1"));
		win.accept("\uFEFF{\"status\":\"paused\",\"title\":\"T\",\"artist\":\"Ar\",\"album\":\"\",\"position\":5,\"duration\":9,\"newTrack\":true,\"art\":\"AQID\"}");
		check(win.state().status() == PlaybackState.Status.PAUSED && win.state().art().length == 3, "Windows line parsed");
		win.accept("{\"status\":\"playing\",\"title\":\"T2\",\"artist\":\"Ar\",\"album\":\"\",\"position\":5,\"duration\":9,\"newTrack\":true}");
		check(win.state().art() == null, "old cover dropped on new track");
		win.accept("garbage");
		check(win.state().title().equals("T2"), "junk output ignored");

		ModConfig c = new ModConfig();
		Visibility v = new Visibility();
		PlaybackState song = win.state();
		float a = 0;
		for (long t = 1000; t <= 2000; t += 50) a = v.update(song, t, c);
		check(a == 1f, "fades in on a new song");
		for (long t = 2050; t <= 8900; t += 50) a = v.update(song, t, c);
		check(a == 1f, "stays for the configured time");
		for (long t = 8950; t <= 10000; t += 50) a = v.update(song, t, c);
		check(a == 0f, "fades out afterwards");
		win.accept("{\"status\":\"paused\",\"title\":\"T2\",\"artist\":\"Ar\",\"album\":\"\",\"position\":5,\"duration\":9}");
		for (long t = 10050; t <= 11000; t += 50) a = v.update(win.state(), t, c);
		check(a == 1f, "reappears on pause");
		for (long t = 11050; t <= 12000; t += 50) a = v.update(PlaybackState.nothing(), t, c);
		check(a == 0f, "hides when Spotify closes");

		ModConfig p = new ModConfig();
		Placement.moveTo(p, 10, 200, 176, 68, 640, 360);
		check(p.corner == ModConfig.Corner.BOTTOM_LEFT && p.marginX == 10 && p.marginY == 92, "drag saves nearest corner and margins");
		check(Placement.x(p, 176, 640) == 10 && Placement.y(p, 68, 360) == 200, "saved position restores exactly");
		Placement.moveTo(p, 9999, -50, 176, 68, 640, 360);
		check(p.corner == ModConfig.Corner.TOP_RIGHT && p.marginX == 0 && p.marginY == 0, "drag stays on screen");

		Files.writeString(dir.resolve("c.json"), "{\"scale\":99,\"corner\":\"nonsense\",\"pollSeconds\":0}");
		ModConfig loaded = ModConfig.load(dir.resolve("c.json"));
		check(loaded.scale == 3f && loaded.corner == ModConfig.Corner.TOP_RIGHT && loaded.pollSeconds == 3, "bad config values are corrected");
		System.out.println(checks + " checks passed");
	}
}
