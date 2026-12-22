package dev.nowplaying.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.nowplaying.core.ModConfig;
import dev.nowplaying.core.PlaybackSource;
import dev.nowplaying.core.PlaybackState;
import dev.nowplaying.core.Platform;
import dev.nowplaying.core.SpotifyAuth;
import dev.nowplaying.core.TokenStore;
import dev.nowplaying.core.WebApiSource;
import dev.nowplaying.core.WindowsMediaSource;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;

public final class NowPlayingClient implements ClientModInitializer {
	private final Path dir = FabricLoader.getInstance().getConfigDir().resolve("nowplaying");
	private final Path configFile = dir.resolve("config.json");
	private final Overlay overlay = new Overlay();
	private ModConfig config;
	private HttpClient http;
	private SpotifyAuth auth;
	private PlaybackSource source;
	private SpotifyAuth.Pending pendingLogin;
	private boolean openMoveScreen;

	@Override
	public void onInitializeClient() {
		config = ModConfig.load(configFile);
		http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
		auth = new SpotifyAuth(http, new TokenStore(dir.resolve("token.dat")));
		restartSource();

		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("nowplaying", "main"));
		KeyMapping show = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.nowplaying.show",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_N, category));
		KeyMapping toggle = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.nowplaying.toggle",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_J, category));

		KeyMapping move = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.nowplaying.move",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_K, category));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (move.consumeClick()) openMoveScreen = true;
			// Opened from the tick so that closing chat after a command does not close it again.
			if (openMoveScreen && client.gui.screen() == null) {
				openMoveScreen = false;
				client.gui.setScreen(new MoveScreen(overlay, config, () -> config.save(configFile)));
			}
			if (client.player != null && source instanceof WebApiSource && !auth.signedIn()) {
				restartSource(); // In auto mode on Windows this falls back to the media session.
				client.gui.hud.getChat().addClientSystemMessage(Component.literal(
						"Spotify sign-in expired. Run /nowplaying login to sign in again."));
			}
			while (show.consumeClick()) overlay.visibility.bump(System.nanoTime() / 1_000_000, Math.max(5, config.displaySeconds));
			while (toggle.consumeClick()) {
				config.enabled = !config.enabled;
				config.save(configFile);
			}
		});

		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("nowplaying", "overlay"),
				graphics -> overlay.draw(graphics, state(), config));

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> dispatcher.register(commands()));

		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			if (pendingLogin != null) pendingLogin.cancel();
			if (source != null) source.close();
		});
	}

	private PlaybackState state() {
		return source != null ? source.state() : PlaybackState.unavailable(
				"Not set up. Run /nowplaying login <clientId> (Windows users can use /nowplaying source windows)");
	}

	private void restartSource() {
		if (source != null) source.close();
		source = null;
		boolean webReady = !config.clientId.isEmpty() && auth.signedIn();
		boolean web = config.source == ModConfig.Source.WEB || config.source == ModConfig.Source.AUTO && webReady;
		if (web && webReady) {
			source = new WebApiSource(http, auth, config.clientId, config.pollSeconds);
		} else if (!web && Platform.isWindows()) {
			source = new WindowsMediaSource(dir.resolve("media-session.ps1"));
		}
		if (source != null) source.start();
	}

	private LiteralArgumentBuilder<FabricClientCommandSource> commands() {
		var root = ClientCommands.literal("nowplaying").executes(context -> {
			PlaybackState state = state();
			String using = source != null ? source.name() : "none";
			String what = state.hasTrack() ? state.title() + " - " + state.artist() : state.message();
			context.getSource().sendFeedback(Component.literal("[" + using + "] " + what));
			return 1;
		});

		root.then(ClientCommands.literal("login")
				.executes(context -> login(context.getSource(), config.clientId))
				.then(ClientCommands.argument("clientId", StringArgumentType.word())
						.executes(context -> login(context.getSource(), StringArgumentType.getString(context, "clientId")))));

		root.then(ClientCommands.literal("logout").executes(context -> {
			if (pendingLogin != null) pendingLogin.cancel();
			auth.signOut();
			restartSource();
			context.getSource().sendFeedback(Component.literal("Signed out. The saved token was deleted."));
			return 1;
		}));

		root.then(ClientCommands.literal("move").executes(context -> {
			openMoveScreen = true;
			return 1;
		}));

		var sources = ClientCommands.literal("source");
		for (ModConfig.Source value : ModConfig.Source.values()) {
			sources.then(ClientCommands.literal(value.name().toLowerCase(Locale.ROOT)).executes(context -> {
				config.source = value;
				config.save(configFile);
				restartSource();
				context.getSource().sendFeedback(Component.literal("Using: " + (source != null ? source.name() : "nothing yet (sign in first)")));
				return 1;
			}));
		}
		root.then(sources);

		var corners = ClientCommands.literal("corner");
		for (ModConfig.Corner value : ModConfig.Corner.values()) {
			corners.then(ClientCommands.literal(value.name().toLowerCase(Locale.ROOT)).executes(context -> {
				config.corner = value;
				return changed(context.getSource());
			}));
		}
		root.then(corners);

		root.then(ClientCommands.literal("duration").then(ClientCommands.argument("seconds", IntegerArgumentType.integer(0, 3600))
				.executes(context -> {
					config.displaySeconds = IntegerArgumentType.getInteger(context, "seconds");
					return changed(context.getSource());
				})));
		root.then(ClientCommands.literal("scale").then(ClientCommands.argument("value", FloatArgumentType.floatArg(0.5f, 3f))
				.executes(context -> {
					config.scale = FloatArgumentType.getFloat(context, "value");
					return changed(context.getSource());
				})));
		root.then(ClientCommands.literal("opacity").then(ClientCommands.argument("value", FloatArgumentType.floatArg(0f, 1f))
				.executes(context -> {
					config.backgroundOpacity = FloatArgumentType.getFloat(context, "value");
					return changed(context.getSource());
				})));
		root.then(ClientCommands.literal("album").executes(context -> {
			config.showAlbum = !config.showAlbum;
			return changed(context.getSource());
		}));
		return root;
	}

	private int changed(FabricClientCommandSource commandSource) {
		config.save(configFile);
		overlay.visibility.bump(System.nanoTime() / 1_000_000, Math.max(5, config.displaySeconds));
		commandSource.sendFeedback(Component.literal("Overlay updated."));
		return 1;
	}

	private int login(FabricClientCommandSource commandSource, String clientId) {
		if (!clientId.matches("[0-9a-fA-F]{32}")) {
			commandSource.sendError(Component.literal("Use /nowplaying login <clientId> with the 32-character Client ID from developer.spotify.com/dashboard"));
			return 0;
		}
		if (pendingLogin != null) pendingLogin.cancel();
		config.clientId = clientId;
		config.save(configFile);
		try {
			pendingLogin = auth.beginLogin(clientId, config.redirectPort);
		} catch (IOException e) {
			commandSource.sendError(Component.literal("Port " + config.redirectPort + " is busy. Change redirectPort in config/nowplaying/config.json and in the Spotify dashboard."));
			return 0;
		}
		SpotifyAuth.Pending attempt = pendingLogin;
		commandSource.sendFeedback(Component.literal("[Click here to sign in to Spotify]")
				.withStyle(style -> style.withUnderlined(true).withClickEvent(new ClickEvent.OpenUrl(attempt.authorizeUrl()))));
		attempt.done().whenComplete((ok, error) -> Minecraft.getInstance().execute(() -> {
			if (pendingLogin != attempt) return; // Replaced by a newer attempt.
			pendingLogin = null;
			String message;
			if (error == null) {
				config.source = ModConfig.Source.AUTO;
				config.save(configFile);
				restartSource();
				message = "Spotify connected.";
			} else {
				message = "Spotify sign-in failed: " + (error.getCause() != null ? error.getCause() : error).getMessage();
			}
			Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(Component.literal(message));
		}));
		return 1;
	}
}
