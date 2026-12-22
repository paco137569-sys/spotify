package dev.nowplaying.core;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;

/** Turns cover art (JPEG or PNG) into square ARGB pixels. */
public final class Artwork {
	public static final int SIZE = 128;

	private Artwork() {
	}

	public static int[] decode(byte[] data) throws IOException {
		BufferedImage source = ImageIO.read(new ByteArrayInputStream(data));
		if (source == null) throw new IOException("Unsupported image");
		int side = Math.min(source.getWidth(), source.getHeight());
		int x = (source.getWidth() - side) / 2;
		int y = (source.getHeight() - side) / 2;
		BufferedImage current = source.getSubimage(x, y, side, side);
		// Halve repeatedly first; one big bilinear step looks jagged.
		while (current.getWidth() >= SIZE * 2) current = resize(current, current.getWidth() / 2);
		current = resize(current, SIZE);
		return current.getRGB(0, 0, SIZE, SIZE, null, 0, SIZE);
	}

	private static BufferedImage resize(BufferedImage in, int size) {
		BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(in, 0, 0, size, size, null);
		g.dispose();
		return out;
	}
}
