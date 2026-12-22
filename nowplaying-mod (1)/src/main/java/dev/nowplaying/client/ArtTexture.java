package dev.nowplaying.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.nowplaying.core.Artwork;
import dev.nowplaying.core.PlaybackState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.concurrent.CompletableFuture;

/** Owns the one GPU texture holding the current cover. Call from the render thread. */
final class ArtTexture {
	private static final Identifier ID = Identifier.fromNamespaceAndPath("nowplaying", "cover");
	private String wantedKey = "";
	private String loadedKey = "";
	private CompletableFuture<int[]> decoding;

	/** Returns the texture for this track's cover, or null while there is none. */
	Identifier update(PlaybackState state) {
		if (!state.artKey().equals(wantedKey)) {
			wantedKey = state.artKey();
			byte[] data = state.art();
			decoding = data == null ? null : CompletableFuture.supplyAsync(() -> {
				try {
					return Artwork.decode(data);
				} catch (Exception e) {
					return null;
				}
			});
		}
		if (decoding != null && decoding.isDone()) {
			int[] pixels = decoding.join();
			decoding = null;
			if (pixels != null) upload(pixels);
		}
		return !wantedKey.isEmpty() && wantedKey.equals(loadedKey) ? ID : null;
	}

	private void upload(int[] pixels) {
		NativeImage image = new NativeImage(Artwork.SIZE, Artwork.SIZE, false);
		for (int y = 0; y < Artwork.SIZE; y++) {
			for (int x = 0; x < Artwork.SIZE; x++) image.setPixel(x, y, pixels[y * Artwork.SIZE + x]);
		}
		// Registering under the same id closes the previous texture.
		Minecraft.getInstance().getTextureManager().register(ID, new DynamicTexture(() -> "nowplaying cover", image));
		loadedKey = wantedKey;
	}
}
