package dev.blockbeat;

import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.BitstreamException;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.DecoderException;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;
import net.minecraft.client.sounds.JOrbisAudioStream;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/** Decodes .mp3 (pure Java, bundled JLayer) and .ogg (JOrbis, shipped with Minecraft). */
public final class AudioDecoder {
	private AudioDecoder() {}

	/** Picks the decoder from the file's content (extensions lie: e.g. AAC/M4A downloads renamed to .mp3). */
	public static AudioData decode(Path path) throws IOException {
		Path p = playableFile(path);
		return kind(p) == Kind.OGG ? ogg(p) : mp3(p);
	}

	enum Kind { OGG, MP3, OTHER }

	static Kind kind(Path path) throws IOException {
		byte[] head = new byte[12];
		try (InputStream in = Files.newInputStream(path)) {
			in.readNBytes(head, 0, head.length);
		}
		if (head[0] == 'O' && head[1] == 'g' && head[2] == 'g' && head[3] == 'S') return Kind.OGG;
		boolean id3 = head[0] == 'I' && head[1] == 'D' && head[2] == '3';
		boolean mpegSync = (head[0] & 0xFF) == 0xFF && (head[1] & 0xE0) == 0xE0;
		return id3 || mpegSync ? Kind.MP3 : Kind.OTHER;
	}

	/** The file itself if it really is MP3/OGG; otherwise an OGG converted with ffmpeg (cached). */
	public static Path playableFile(Path path) throws IOException {
		return kind(path) == Kind.OTHER ? convertWithFfmpeg(path) : path;
	}

	private static Path convertWithFfmpeg(Path src) throws IOException {
		Path cacheDir = src.getParent().resolve(".cache");
		Files.createDirectories(cacheDir);
		String base = src.getFileName().toString().replaceAll("\\.[^.]+$", "");
		Path out = cacheDir.resolve(base + "-" + Long.toHexString(Files.size(src) ^ Files.getLastModifiedTime(src).toMillis()) + ".ogg");
		if (Files.isRegularFile(out)) return out;
		// unique temp name: two conversions of the same file (two game instances, or a retry) must not share it
		Path tmp = Files.createTempFile(cacheDir, base, ".tmp.ogg");
		try {
			convert(src, tmp);
			try {
				Files.move(tmp, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException e) {
				if (!Files.isRegularFile(out)) throw e; // otherwise someone else finished the same conversion first
			}
			return out;
		} finally {
			Files.deleteIfExists(tmp);
		}
	}

	private static void convert(Path src, Path tmp) throws IOException {
		Process p;
		try {
			p = new ProcessBuilder("ffmpeg", "-v", "error", "-y", "-i", src.toAbsolutePath().toString(), "-vn", "-c:a", "libvorbis", "-q:a", "6", tmp.toAbsolutePath().toString())
				.redirectErrorStream(true).start();
		} catch (IOException e) {
			throw new IOException("Formato não suportado em " + src.getFileName()
				+ " (não é MP3/OGG de verdade). Instale o ffmpeg ou converta para .ogg.", e);
		}
		String log;
		try {
			log = new String(p.getInputStream().readAllBytes()).trim();
			if (p.waitFor() != 0 || !Files.isRegularFile(tmp) || Files.size(tmp) == 0) throw new IOException("ffmpeg falhou ao converter " + src.getFileName() + ": " + log);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException("Conversão interrompida", e);
		}
	}

	private static AudioData mp3(Path path) throws IOException {
		try (InputStream in = new BufferedInputStream(Files.newInputStream(path), 1 << 16)) {
			Bitstream bitstream = new Bitstream(in);
			Decoder decoder = new Decoder();
			short[] pcm = new short[1 << 22];
			int len = 0, channels = 2, rate = 44100;
			try {
				Header header;
				while ((header = bitstream.readFrame()) != null) {
					try {
						SampleBuffer out = (SampleBuffer) decoder.decodeFrame(header, bitstream);
						channels = decoder.getOutputChannels();
						rate = decoder.getOutputFrequency();
						int n = out.getBufferLength();
						if (len + n > pcm.length) pcm = Arrays.copyOf(pcm, Math.max(pcm.length * 2, len + n));
						System.arraycopy(out.getBuffer(), 0, pcm, len, n);
						len += n;
					} catch (DecoderException e) {
						// skip a corrupt frame and keep going
					}
					bitstream.closeFrame();
				}
			} catch (BitstreamException e) {
				if (len == 0) throw new IOException("MP3 inválido: " + e.getMessage(), e);
			}
			if (len == 0) throw new IOException("MP3 sem áudio: " + path.getFileName());
			return new AudioData(Arrays.copyOf(pcm, len), channels, rate);
		}
	}

	/** Ogg Vorbis via Minecraft's own pure-Java JOrbis decoder (no native memory involved). */
	private static AudioData ogg(Path path) throws IOException {
		try (InputStream in = new BufferedInputStream(Files.newInputStream(path), 1 << 16);
			 JOrbisAudioStream stream = new JOrbisAudioStream(in)) {
			javax.sound.sampled.AudioFormat fmt = stream.getFormat();
			short[][] holder = {new short[1 << 22]};
			int[] len = {0};
			while (stream.readChunk(f -> {
				if (len[0] == holder[0].length) holder[0] = Arrays.copyOf(holder[0], holder[0].length * 2);
				holder[0][len[0]++] = (short) Math.max(-32768, Math.min(32767, Math.round(f * 32767f)));
			})) {
			}
			if (len[0] == 0) throw new IOException("OGG sem áudio: " + path.getFileName());
			return new AudioData(Arrays.copyOf(holder[0], len[0]), fmt.getChannels(), (int) fmt.getSampleRate());
		}
	}
}
