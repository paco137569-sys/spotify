package dev.nowplaying.core;

import java.util.Locale;

public final class Platform {
	private Platform() {
	}

	public static boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
	}
}
