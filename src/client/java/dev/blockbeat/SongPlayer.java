package dev.blockbeat;

import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.openal.SOFTSourceLatency;
import org.lwjgl.system.MemoryUtil;

import java.nio.ShortBuffer;

/**
 * Plays a song on its own OpenAL source (sharing Minecraft's OpenAL context) and exposes a
 * smooth, high-resolution song clock. The clock runs on System.nanoTime and is continuously
 * nudged towards what OpenAL reports as actually audible, so input timestamps taken in the
 * GLFW callbacks can be converted to song time with sub-frame precision.
 */
public final class SongPlayer {
	private final int buffer;
	private final int source;
	private final boolean hasLatencyExt;
	public final double duration;

	/** nanoTime at which song position 0 is (or would be) heard. */
	private long startNanos;
	private boolean started, paused, released;
	private double pausedAt;

	public SongPlayer(AudioData data, double leadInSeconds, float gain) {
		this(data, System.nanoTime() + (long) (leadInSeconds * 1e9), gain, true);
	}

	/** @param startNanos System.nanoTime() at which song position 0 must be heard (may be in the past: playback seeks). */
	public SongPlayer(AudioData data, long startNanos, float gain, boolean absolute) {
		duration = data.duration();
		buffer = AL10.alGenBuffers();
		ShortBuffer pcm = MemoryUtil.memAllocShort(data.samples().length);
		try {
			pcm.put(data.samples()).flip();
			AL10.alBufferData(buffer, data.channels() == 2 ? AL10.AL_FORMAT_STEREO16 : AL10.AL_FORMAT_MONO16, pcm, data.sampleRate());
		} finally {
			MemoryUtil.memFree(pcm);
		}
		source = AL10.alGenSources();
		AL10.alSourcei(source, AL10.AL_BUFFER, buffer);
		AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
		AL10.alSource3f(source, AL10.AL_POSITION, 0f, 0f, 0f);
		AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0f);
		AL10.alSourcef(source, AL10.AL_GAIN, gain);
		boolean ext;
		try {
			ext = AL.getCapabilities().AL_SOFT_source_latency;
		} catch (Throwable t) {
			ext = false;
		}
		hasLatencyExt = ext;
		this.startNanos = startNanos;
	}

	/** Song position (seconds) as heard right now. Negative during the lead-in. */
	public double time() {
		return paused ? pausedAt : (System.nanoTime() - startNanos) / 1e9;
	}

	/** Song position at an arbitrary nanoTime stamp (e.g. when a click happened). */
	public double timeAt(long nanos) {
		return paused ? pausedAt : (nanos - startNanos) / 1e9;
	}

	/** Call once per rendered frame. */
	public void update() {
		if (paused || released) return;
		double t = time();
		if (!started) {
			if (t >= 0) {
				if (t >= duration) return;
				AL10.alSourcef(source, AL11.AL_SEC_OFFSET, (float) t);
				AL10.alSourcePlay(source);
				started = true;
			}
			return;
		}
		if (AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING) return;
		double heard;
		if (hasLatencyExt) {
			double[] v = new double[2];
			SOFTSourceLatency.alGetSourcedvSOFT(source, SOFTSourceLatency.AL_SEC_OFFSET_LATENCY_SOFT, v);
			heard = v[0] - v[1];
		} else {
			heard = AL10.alGetSourcef(source, AL11.AL_SEC_OFFSET);
		}
		double diff = heard - t;
		// OpenAL's offset is coarse (mixer-period steps): hard-resync on big drift, otherwise nudge gently.
		if (Math.abs(diff) > 0.08) startNanos -= (long) (diff * 1e9);
		else startNanos -= (long) (diff * 0.02 * 1e9);
	}

	public void pause() {
		if (paused || released) return;
		pausedAt = time();
		paused = true;
		if (started) AL10.alSourcePause(source);
	}

	public void resume() {
		if (!paused || released) return;
		paused = false;
		startNanos = System.nanoTime() - (long) (pausedAt * 1e9);
		if (started) AL10.alSourcePlay(source);
	}

	public boolean isPaused() {
		return paused;
	}

	public void release() {
		if (released) return;
		released = true;
		AL10.alSourceStop(source);
		AL10.alDeleteSources(source);
		AL10.alDeleteBuffers(buffer);
	}
}
