package dev.nowplaying.core;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/** Windows Data Protection API: ciphertext only the current Windows user can decrypt. */
final class Dpapi {
	private static final int UI_FORBIDDEN = 0x1;

	private Dpapi() {
	}

	static byte[] protect(byte[] plain) throws IOException {
		return call("CryptProtectData", plain);
	}

	static byte[] unprotect(byte[] sealed) throws IOException {
		return call("CryptUnprotectData", sealed);
	}

	// DATA_BLOB is { DWORD cbData; BYTE *pbData; }: 16 bytes on 64-bit, pointer at offset 8.
	private static byte[] call(String function, byte[] input) throws IOException {
		try (Arena arena = Arena.ofConfined()) {
			Linker linker = Linker.nativeLinker();
			SymbolLookup crypt32 = SymbolLookup.libraryLookup("crypt32.dll", arena);
			SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32.dll", arena);
			// Both functions take the same pointer/DWORD shape.
			MethodHandle crypt = linker.downcallHandle(crypt32.find(function).orElseThrow(),
					FunctionDescriptor.of(ValueLayout.JAVA_INT,
							ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
							ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
			MethodHandle localFree = linker.downcallHandle(kernel32.find("LocalFree").orElseThrow(),
					FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));

			MemorySegment data = arena.allocate(Math.max(1, input.length));
			data.copyFrom(MemorySegment.ofArray(input).asSlice(0, input.length));
			MemorySegment in = arena.allocate(16, 8);
			in.set(ValueLayout.JAVA_INT, 0, input.length);
			in.set(ValueLayout.ADDRESS, 8, data);
			MemorySegment out = arena.allocate(16, 8);

			MemorySegment nil = MemorySegment.NULL;
			int ok = (int) crypt.invokeExact(in, nil, nil, nil, nil, UI_FORBIDDEN, out);
			if (ok == 0) throw new IOException(function + " failed");

			int length = out.get(ValueLayout.JAVA_INT, 0);
			MemorySegment result = out.get(ValueLayout.ADDRESS, 8);
			byte[] bytes = result.reinterpret(length).toArray(ValueLayout.JAVA_BYTE);
			MemorySegment ignored = (MemorySegment) localFree.invokeExact(result);
			return bytes;
		} catch (IOException e) {
			throw e;
		} catch (Throwable t) {
			throw new IOException("Windows encryption unavailable", t);
		}
	}
}
