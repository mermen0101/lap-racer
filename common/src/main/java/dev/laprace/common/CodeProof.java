package dev.laprace.common;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Whether a mod runs the code of the release: the server sends a fresh random challenge, the mod answers with the
 * SHA-256 of the challenge and all its classes (by name, in order); the server works the same out from the release
 * jar it holds. An answer saved from another time is no good for the next challenge. (It keeps out a changed mod
 * that does not know it is checked; a determined cheater can still feed it the original classes - the server's own
 * checks of the laps stay the backstop.)
 */
public final class CodeProof {
	private CodeProof() {
	}

	/** The classes (name to bytes) of a mod jar or of a classes folder. */
	public static Map<String, byte[]> classes(Path where) throws IOException {
		Map<String, byte[]> out = new TreeMap<>();
		if (Files.isDirectory(where)) {
			try (Stream<Path> s = Files.walk(where)) {
				for (Path p : (Iterable<Path>) s::iterator) {
					if (p.toString().endsWith(".class")) {
						out.put(where.relativize(p).toString().replace('\\', '/'), Files.readAllBytes(p));
					}
				}
			}
		} else {
			try (InputStream in = Files.newInputStream(where)) {
				out.putAll(classes(in));
			}
		}
		return out;
	}

	/** The classes of a jar read from a stream. */
	public static Map<String, byte[]> classes(InputStream jar) throws IOException {
		Map<String, byte[]> out = new TreeMap<>();
		try (ZipInputStream z = new ZipInputStream(jar)) {
			for (ZipEntry e; (e = z.getNextEntry()) != null;) {
				if (!e.isDirectory() && e.getName().endsWith(".class")) {
					out.put(e.getName(), z.readAllBytes());
				}
			}
		}
		return out;
	}

	/** The answer to a challenge: hex SHA-256 of it, then each class's name and bytes in name order. */
	public static String answer(String challenge, Map<String, byte[]> classes) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			md.update(challenge.getBytes(StandardCharsets.UTF_8));
			for (Map.Entry<String, byte[]> e : new TreeMap<>(classes).entrySet()) {
				md.update(e.getKey().getBytes(StandardCharsets.UTF_8));
				md.update((byte) 0);
				md.update(e.getValue());
			}
			StringBuilder sb = new StringBuilder();
			for (byte b : md.digest()) {
				sb.append(String.format("%02x", b));
			}
			return sb.toString();
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
