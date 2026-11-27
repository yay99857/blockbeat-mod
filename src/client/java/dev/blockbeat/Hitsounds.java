package dev.blockbeat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import org.lwjgl.openal.AL10;
import org.lwjgl.system.MemoryUtil;

import java.nio.ShortBuffer;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Low-latency OpenAL hitsounds with 3 clean built-in synth kits (crisp, soft, drum),
 * a Minecraft note-block kit, silence (off), and optional custom skin audio overrides.
 */
public final class Hitsounds {
	public enum Kind { HIT, TICK, REVERSE, BREAK }

	private static final int RATE = 44100;
	private static final int POOL_SIZE = 8;

	private static boolean initialized;
	private static int[] sources;
	private static int sourceCursor;

	private static final Map<String, int[]> builtinBuffers = new HashMap<>();
	private static final int[] customBuffers = new int[Kind.values().length];
	private static String loadedSkinId = "";

	private Hitsounds() {}

	private static void ensureInit() {
		if (initialized) return;
		initialized = true;
		try {
			sources = new int[POOL_SIZE];
			for (int i = 0; i < POOL_SIZE; i++) {
				int src = AL10.alGenSources();
				AL10.alSourcei(src, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
				AL10.alSource3f(src, AL10.AL_POSITION, 0f, 0f, 0f);
				AL10.alSourcef(src, AL10.AL_ROLLOFF_FACTOR, 0f);
				sources[i] = src;
			}
			builtinBuffers.put("crisp", new int[]{
				uploadMono(synthCrispHit()),
				uploadMono(synthTick(2400, 0.018, 0.38)),
				uploadMono(synthReverse(1350, 1750)),
				uploadMono(synthComboBreak())
			});
			builtinBuffers.put("soft", new int[]{
				uploadMono(synthSoftHit()),
				uploadMono(synthTick(1700, 0.020, 0.30)),
				uploadMono(synthReverse(950, 1250)),
				uploadMono(synthComboBreak())
			});
			builtinBuffers.put("drum", new int[]{
				uploadMono(synthDrumHit()),
				uploadMono(synthTick(2100, 0.018, 0.36)),
				uploadMono(synthReverse(1100, 1450)),
				uploadMono(synthComboBreak())
			});
		} catch (Throwable t) {
			BlockBeatClient.LOG.warn("Could not initialize OpenAL hitsounds: {}", t.toString());
			sources = null;
		}
	}

	public static void reloadForSkin(Skin skin) {
		ensureInit();
		if (skin == null || skin.id().equals(loadedSkinId)) return;
		loadedSkinId = skin.id();
		clearCustomBuffers();
		loadCustom(Kind.HIT, skin.hitsoundFile("hitnormal"));
		loadCustom(Kind.TICK, skin.hitsoundFile("slidertick"));
		loadCustom(Kind.REVERSE, skin.hitsoundFile("sliderreverse"));
		loadCustom(Kind.BREAK, skin.hitsoundFile("combobreak"));
	}

	private static void loadCustom(Kind kind, Path file) {
		if (file == null) return;
		try {
			AudioData d = AudioDecoder.decode(file);
			int buf = AL10.alGenBuffers();
			ShortBuffer pcm = MemoryUtil.memAllocShort(d.samples().length);
			try {
				pcm.put(d.samples()).flip();
				AL10.alBufferData(buf, d.channels() == 2 ? AL10.AL_FORMAT_STEREO16 : AL10.AL_FORMAT_MONO16, pcm, d.sampleRate());
			} finally {
				MemoryUtil.memFree(pcm);
			}
			customBuffers[kind.ordinal()] = buf;
		} catch (Throwable t) {
			BlockBeatClient.LOG.warn("Failed to load custom hitsound {}: {}", file.getFileName(), t.toString());
		}
	}

	private static void clearCustomBuffers() {
		for (int i = 0; i < customBuffers.length; i++) {
			if (customBuffers[i] != 0) {
				try {
					AL10.alDeleteBuffers(customBuffers[i]);
				} catch (Throwable ignored) {}
				customBuffers[i] = 0;
			}
		}
	}

	public static void playHit(int result) {
		float pitch = result == Scoring.R300 ? 1.02f : result == Scoring.R100 ? 0.96f : 0.90f;
		play(Kind.HIT, pitch, 1.0f);
	}

	public static void playSliderHead() {
		play(Kind.HIT, 1.05f, 0.9f);
	}

	public static void playTick() {
		play(Kind.TICK, 1.0f, 0.65f);
	}

	public static void playReverse() {
		play(Kind.REVERSE, 1.0f, 0.85f);
	}

	public static void playComboBreak() {
		play(Kind.BREAK, 1.0f, 0.9f);
	}

	public static void preview() {
		play(Kind.HIT, 1.0f, 1.0f);
	}

	private static void play(Kind kind, float pitch, float relGain) {
		Minecraft mc = Minecraft.getInstance();
		float master = mc.options.getSoundSourceVolume(SoundSource.MASTER);
		float vol = Config.hitsoundVolume * master * relGain;
		if (vol <= 0.005f || "off".equals(Config.hitsoundKit)) return;

		Skin skin = Skin.active();
		reloadForSkin(skin);

		if ("minecraft".equals(Config.hitsoundKit) && customBuffers[kind.ordinal()] == 0) {
			switch (kind) {
				case HIT -> mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_HAT.value(), 1.25f * pitch, Mth.clamp(vol * 0.85f, 0f, 1f)));
				case TICK -> mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_HAT.value(), 1.8f, Mth.clamp(vol * 0.45f, 0f, 1f)));
				case REVERSE -> mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_HAT.value(), 1.5f, Mth.clamp(vol * 0.7f, 0f, 1f)));
				case BREAK -> mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASEDRUM.value(), 0.65f, Mth.clamp(vol, 0f, 1f)));
			}
			return;
		}

		ensureInit();
		if (sources == null) return;
		int buf = customBuffers[kind.ordinal()];
		if (buf == 0) {
			int[] set = builtinBuffers.getOrDefault(Config.hitsoundKit, builtinBuffers.get("crisp"));
			if (set == null) return;
			buf = set[kind.ordinal()];
		}
		if (buf == 0) return;

		try {
			int src = sources[sourceCursor];
			sourceCursor = (sourceCursor + 1) % sources.length;
			AL10.alSourceStop(src);
			AL10.alSourcei(src, AL10.AL_BUFFER, buf);
			AL10.alSourcef(src, AL10.AL_PITCH, pitch);
			AL10.alSourcef(src, AL10.AL_GAIN, Mth.clamp(vol, 0f, 1f));
			AL10.alSourcePlay(src);
		} catch (Throwable ignored) {}
	}

	public static void release() {
		if (!initialized) return;
		initialized = false;
		try {
			if (sources != null) {
				for (int s : sources) {
					AL10.alSourceStop(s);
					AL10.alDeleteSources(s);
				}
			}
			clearCustomBuffers();
			for (int[] set : builtinBuffers.values()) {
				for (int b : set) if (b != 0) AL10.alDeleteBuffers(b);
			}
			builtinBuffers.clear();
		} catch (Throwable ignored) {}
		sources = null;
	}

	// ------------------------------------------------------------------ procedural PCM kits (44.1 kHz mono)

	private static int uploadMono(short[] pcm) {
		int buf = AL10.alGenBuffers();
		ShortBuffer sb = MemoryUtil.memAllocShort(pcm.length);
		try {
			sb.put(pcm).flip();
			AL10.alBufferData(buf, AL10.AL_FORMAT_MONO16, sb, RATE);
		} finally {
			MemoryUtil.memFree(sb);
		}
		return buf;
	}

	/** Crisp osu!-style transient click + tight resonant wood/membrane tap. */
	private static short[] synthCrispHit() {
		int n = (int) (RATE * 0.042);
		short[] out = new short[n];
		long seed = 0x517CC1B727220A95L;
		for (int i = 0; i < n; i++) {
			double t = i / (double) RATE;
			double attack = Math.min(1.0, i / 12.0);
			// sharp transient burst (first 3ms)
			seed = seed * 6364136223846793005L + 1442695040888963407L;
			double noise = ((seed >> 33) / (double) Integer.MAX_VALUE) * Math.exp(-t * 950.0);
			// clean two-mode tap
			double body = Math.sin(2 * Math.PI * (1180 + 700 * Math.exp(-t * 420.0)) * t) * Math.exp(-t * 140.0);
			double low = Math.sin(2 * Math.PI * 320.0 * t) * Math.exp(-t * 180.0);
			double s = attack * (0.48 * body + 0.24 * low + 0.28 * noise);
			out[i] = (short) Mth.clamp(Math.round(s * 26000), -32767, 32767);
		}
		return out;
	}

	/** Soft warm tap that stays gentle in dense streams. */
	private static short[] synthSoftHit() {
		int n = (int) (RATE * 0.045);
		short[] out = new short[n];
		long seed = 0x243F6A8885A308D3L;
		for (int i = 0; i < n; i++) {
			double t = i / (double) RATE;
			double attack = Math.min(1.0, i / 18.0);
			seed = seed * 6364136223846793005L + 1442695040888963407L;
			double noise = ((seed >> 33) / (double) Integer.MAX_VALUE) * Math.exp(-t * 700.0);
			double body = Math.sin(2 * Math.PI * (760 + 260 * Math.exp(-t * 320.0)) * t) * Math.exp(-t * 115.0);
			double s = attack * (0.62 * body + 0.14 * noise);
			out[i] = (short) Mth.clamp(Math.round(s * 24000), -32767, 32767);
		}
		return out;
	}

	/** Tight snare/rimshot hit. */
	private static short[] synthDrumHit() {
		int n = (int) (RATE * 0.058);
		short[] out = new short[n];
		long seed = 0x9E3779B97F4A7C15L;
		for (int i = 0; i < n; i++) {
			double t = i / (double) RATE;
			double attack = Math.min(1.0, i / 10.0);
			seed = seed * 6364136223846793005L + 1442695040888963407L;
			double noise = ((seed >> 33) / (double) Integer.MAX_VALUE) * Math.exp(-t * 140.0);
			double body = Math.sin(2 * Math.PI * (220 + 280 * Math.exp(-t * 220.0)) * t) * Math.exp(-t * 85.0);
			double rim = Math.sin(2 * Math.PI * 1650.0 * t) * Math.exp(-t * 260.0);
			double s = attack * (0.45 * body + 0.25 * rim + 0.30 * noise);
			out[i] = (short) Mth.clamp(Math.round(s * 25000), -32767, 32767);
		}
		return out;
	}

	private static short[] synthTick(double freq, double dur, double amp) {
		int n = (int) (RATE * dur);
		short[] out = new short[n];
		for (int i = 0; i < n; i++) {
			double t = i / (double) RATE;
			double env = Math.min(1.0, i / 8.0) * Math.exp(-t * 220.0);
			double s = env * Math.sin(2 * Math.PI * freq * t) * amp;
			out[i] = (short) Mth.clamp(Math.round(s * 26000), -32767, 32767);
		}
		return out;
	}

	private static short[] synthReverse(double f1, double f2) {
		int n = (int) (RATE * 0.036);
		short[] out = new short[n];
		for (int i = 0; i < n; i++) {
			double t = i / (double) RATE;
			double f = t < 0.015 ? f1 : f2;
			double env = Math.min(1.0, i / 10.0) * Math.exp(-t * 140.0);
			double s = env * Math.sin(2 * Math.PI * f * t) * 0.52;
			out[i] = (short) Mth.clamp(Math.round(s * 25000), -32767, 32767);
		}
		return out;
	}

	private static short[] synthComboBreak() {
		int n = (int) (RATE * 0.16);
		short[] out = new short[n];
		double phase = 0;
		for (int i = 0; i < n; i++) {
			double t = i / (double) RATE;
			double f = 175.0 - 105.0 * (t / 0.16);
			phase += 2 * Math.PI * f / RATE;
			double env = Math.min(1.0, i / 40.0) * Math.exp(-t * 20.0);
			double s = env * (0.7 * Math.sin(phase) + 0.25 * Math.sin(phase * 1.49));
			out[i] = (short) Mth.clamp(Math.round(s * 24000), -32767, 32767);
		}
		return out;
	}
}
