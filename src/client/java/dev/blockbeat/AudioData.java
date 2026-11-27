package dev.blockbeat;

/** Decoded PCM audio: interleaved signed 16-bit samples. */
public record AudioData(short[] samples, int channels, int sampleRate) {
	public double duration() {
		return samples.length / (double) channels / sampleRate;
	}
}
