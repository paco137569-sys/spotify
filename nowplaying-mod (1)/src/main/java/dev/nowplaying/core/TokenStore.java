package dev.nowplaying.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * Keeps the Spotify refresh token. Encrypted with DPAPI on Windows; elsewhere a file
 * readable only by the owner. Access tokens are never written to disk.
 */
public final class TokenStore {
	private final Path file;
	private final boolean windows;

	public TokenStore(Path file) {
		this.file = file;
		this.windows = Platform.isWindows();
	}

	public boolean exists() {
		return Files.isRegularFile(file);
	}

	public synchronized void save(String refreshToken) throws IOException {
		byte[] bytes = refreshToken.getBytes(StandardCharsets.UTF_8);
		if (windows) bytes = Dpapi.protect(bytes);
		Files.createDirectories(file.toAbsolutePath().getParent());
		Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
		Files.deleteIfExists(tmp);
		if (!windows && file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
			Files.createFile(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
		}
		Files.write(tmp, bytes);
		Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
	}

	public synchronized String load() throws IOException {
		if (!exists()) return null;
		byte[] bytes = Files.readAllBytes(file);
		if (windows) bytes = Dpapi.unprotect(bytes);
		return new String(bytes, StandardCharsets.UTF_8);
	}

	public synchronized void clear() {
		try {
			Files.deleteIfExists(file);
		} catch (IOException ignored) {
			// Nothing useful to do; the next login overwrites it.
		}
	}
}
