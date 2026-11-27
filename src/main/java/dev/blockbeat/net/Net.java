package dev.blockbeat.net;

import dev.blockbeat.map.BbMap;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** All BlockBeat network payloads (namespace "blockbeat"). */
public final class Net {
	private Net() {}

	static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> payloadType(String path) {
		return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("blockbeat", path));
	}

	public static void register() {
		PayloadTypeRegistry.playC2S().register(TimeSyncC2S.TYPE, TimeSyncC2S.CODEC);
		PayloadTypeRegistry.playS2C().register(TimeSyncS2C.TYPE, TimeSyncS2C.CODEC);
		PayloadTypeRegistry.playS2C().register(DuelStartS2C.TYPE, DuelStartS2C.CODEC);
		PayloadTypeRegistry.playC2S().register(HitC2S.TYPE, HitC2S.CODEC);
		PayloadTypeRegistry.playC2S().register(DuelAbortC2S.TYPE, DuelAbortC2S.CODEC);
		PayloadTypeRegistry.playS2C().register(DuelEventS2C.TYPE, DuelEventS2C.CODEC);
		PayloadTypeRegistry.playS2C().register(DuelEndS2C.TYPE, DuelEndS2C.CODEC);
		PayloadTypeRegistry.playS2C().register(AudioQueryS2C.TYPE, AudioQueryS2C.CODEC);
		PayloadTypeRegistry.playC2S().register(AudioStatusC2S.TYPE, AudioStatusC2S.CODEC);
	}

	// ------------------------------------------------------------------ "do you have this song?"

	/** {@link AudioQueryS2C#mode()}: only look · decode it now so the duel can start · download it from the site if missing. */
	public static final byte MODE_CHECK = 0, MODE_PRELOAD = 1, MODE_FETCH = 2;
	/** {@link AudioStatusC2S#status()}. TIMEOUT is never sent, the server uses it when a client doesn't answer. */
	public static final byte ST_HAVE = 0, ST_MISSING = 1, ST_NO_AUDIO = 2, ST_ERROR = 3, ST_TIMEOUT = 4;

	/** Server asks a client about the audio of a map (identified by the sha256 of the audio bytes). */
	public record AudioQueryS2C(int reqId, byte mode, String mapId, String audioSha256, String title, String apiUrl) implements CustomPacketPayload {
		public static final Type<AudioQueryS2C> TYPE = Net.payloadType("audio_query");
		public static final StreamCodec<FriendlyByteBuf, AudioQueryS2C> CODEC = CustomPacketPayload.codec(
			(p, b) -> {
				b.writeVarInt(p.reqId);
				b.writeByte(p.mode);
				b.writeUtf(p.mapId, 64);
				b.writeUtf(p.audioSha256, 128);
				b.writeUtf(p.title, 256);
				b.writeUtf(p.apiUrl, 512);
			}, b -> new AudioQueryS2C(b.readVarInt(), b.readByte(), b.readUtf(64), b.readUtf(128), b.readUtf(256), b.readUtf(512)));

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	public record AudioStatusC2S(int reqId, byte status, String reason) implements CustomPacketPayload {
		public static final Type<AudioStatusC2S> TYPE = Net.payloadType("audio_status");
		public static final StreamCodec<FriendlyByteBuf, AudioStatusC2S> CODEC = CustomPacketPayload.codec(
			(p, b) -> {
				b.writeVarInt(p.reqId);
				b.writeByte(p.status);
				b.writeUtf(p.reason, 256);
			}, b -> new AudioStatusC2S(b.readVarInt(), b.readByte(), b.readUtf(256)));

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	// ------------------------------------------------------------------ clock sync

	public record TimeSyncC2S(long clientNanos) implements CustomPacketPayload {
		public static final Type<TimeSyncC2S> TYPE = Net.payloadType("time_sync_c2s");
		public static final StreamCodec<FriendlyByteBuf, TimeSyncC2S> CODEC = CustomPacketPayload.codec(
			(p, b) -> b.writeLong(p.clientNanos), b -> new TimeSyncC2S(b.readLong()));

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	public record TimeSyncS2C(long clientNanos, long serverMs) implements CustomPacketPayload {
		public static final Type<TimeSyncS2C> TYPE = Net.payloadType("time_sync_s2c");
		public static final StreamCodec<FriendlyByteBuf, TimeSyncS2C> CODEC = CustomPacketPayload.codec(
			(p, b) -> {
				b.writeLong(p.clientNanos);
				b.writeLong(p.serverMs);
			}, b -> new TimeSyncS2C(b.readLong(), b.readLong()));

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	// ------------------------------------------------------------------ duel

	/** A duelist: where their notes are anchored and what they have scored so far. results[i] = -1 (pending) or 0..3. */
	public record Participant(UUID uuid, String name, double x, double y, double z, float yaw, int score, int combo, byte[] results) {
		void write(FriendlyByteBuf b) {
			b.writeUUID(uuid);
			b.writeUtf(name, 64);
			b.writeDouble(x);
			b.writeDouble(y);
			b.writeDouble(z);
			b.writeFloat(yaw);
			b.writeVarInt(score);
			b.writeVarInt(combo);
			b.writeByteArray(results);
		}

		static Participant read(FriendlyByteBuf b) {
			return new Participant(b.readUUID(), b.readUtf(64), b.readDouble(), b.readDouble(), b.readDouble(), b.readFloat(),
				b.readVarInt(), b.readVarInt(), b.readByteArray(1 << 16));
		}
	}

	public record DuelStartS2C(int duelId, String mapId, String title, String diffId, String audioSha256, double approach, int offsetMs,
							   double duration, long startServerMs, List<BbMap.Note> notes, List<Participant> players) implements CustomPacketPayload {
		public static final Type<DuelStartS2C> TYPE = Net.payloadType("duel_start");
		public static final StreamCodec<FriendlyByteBuf, DuelStartS2C> CODEC = CustomPacketPayload.codec(DuelStartS2C::write, DuelStartS2C::read);

		void write(FriendlyByteBuf b) {
			b.writeVarInt(duelId);
			b.writeUtf(mapId, 64);
			b.writeUtf(title, 256);
			b.writeUtf(diffId, 64);
			b.writeUtf(audioSha256, 128);
			b.writeDouble(approach);
			b.writeVarInt(offsetMs);
			b.writeDouble(duration);
			b.writeLong(startServerMs);
			b.writeVarInt(notes.size());
			for (BbMap.Note n : notes) writeNote(b, n);
			b.writeVarInt(players.size());
			for (Participant p : players) p.write(b);
		}

		static DuelStartS2C read(FriendlyByteBuf b) {
			int id = b.readVarInt();
			String mapId = b.readUtf(64), title = b.readUtf(256), diff = b.readUtf(64), sha = b.readUtf(128);
			double approach = b.readDouble();
			int offset = b.readVarInt();
			double duration = b.readDouble();
			long start = b.readLong();
			int n = b.readVarInt();
			List<BbMap.Note> notes = new ArrayList<>(n);
			for (int i = 0; i < n; i++) notes.add(readNote(b));
			int pc = b.readVarInt();
			List<Participant> ps = new ArrayList<>(pc);
			for (int i = 0; i < pc; i++) ps.add(Participant.read(b));
			return new DuelStartS2C(id, mapId, title, diff, sha, approach, offset, duration, start, notes, ps);
		}

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/** flags: bit 0 = new combo, bit 1 = slider follows. Times are doubles: long songs need ms precision. */
	static void writeNote(FriendlyByteBuf b, BbMap.Note n) {
		b.writeDouble(n.t());
		b.writeFloat(n.yaw());
		b.writeFloat(n.pitch());
		b.writeByte((n.nc() ? 1 : 0) | (n.slider() != null ? 2 : 0));
		if (n.slider() != null) {
			BbMap.Slider s = n.slider();
			b.writeVarInt(s.yaw().length);
			for (int i = 0; i < s.yaw().length; i++) {
				b.writeFloat(s.yaw()[i]);
				b.writeFloat(s.pitch()[i]);
			}
			b.writeVarInt(s.slides());
			b.writeDouble(s.duration());
			b.writeVarInt(s.ticks().length);
			for (float f : s.ticks()) b.writeFloat(f);
		}
	}

	static BbMap.Note readNote(FriendlyByteBuf b) {
		double t = b.readDouble();
		float yaw = b.readFloat(), pitch = b.readFloat();
		int flags = b.readByte();
		BbMap.Slider slider = null;
		if ((flags & 2) != 0) {
			int n = Math.min(b.readVarInt(), BbMap.Slider.MAX_POINTS);
			float[] ys = new float[n], ps = new float[n];
			for (int i = 0; i < n; i++) {
				ys[i] = b.readFloat();
				ps[i] = b.readFloat();
			}
			int slides = Math.max(1, Math.min(64, b.readVarInt()));
			double dur = b.readDouble();
			int tc = Math.min(b.readVarInt(), 64);
			float[] ticks = new float[tc];
			for (int i = 0; i < tc; i++) ticks[i] = b.readFloat();
			if (n >= 2 && dur > 0) slider = new BbMap.Slider(ys, ps, slides, dur, ticks);
		}
		return new BbMap.Note(t, yaw, pitch, (flags & 1) != 0, slider);
	}

	/** A duelist's client reports the judgement of one note (0 = 300, 1 = 100, 2 = 50, 3 = miss). */
	public record HitC2S(int duelId, int note, byte result) implements CustomPacketPayload {
		public static final Type<HitC2S> TYPE = Net.payloadType("hit");
		public static final StreamCodec<FriendlyByteBuf, HitC2S> CODEC = CustomPacketPayload.codec(
			(p, b) -> {
				b.writeVarInt(p.duelId);
				b.writeVarInt(p.note);
				b.writeByte(p.result);
			}, b -> new HitC2S(b.readVarInt(), b.readVarInt(), b.readByte()));

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/** A duelist can't play (e.g. missing the song): the server cancels the duel. */
	public record DuelAbortC2S(int duelId, String reason) implements CustomPacketPayload {
		public static final Type<DuelAbortC2S> TYPE = Net.payloadType("duel_abort");
		public static final StreamCodec<FriendlyByteBuf, DuelAbortC2S> CODEC = CustomPacketPayload.codec(
			(p, b) -> {
				b.writeVarInt(p.duelId);
				b.writeUtf(p.reason, 256);
			}, b -> new DuelAbortC2S(b.readVarInt(), b.readUtf(256)));

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/** Broadcast to everyone watching: a judged note plus the duelist's authoritative running totals. */
	public record DuelEventS2C(int duelId, UUID player, int note, byte result, int score, int combo, int maxCombo, float accuracy)
		implements CustomPacketPayload {
		public static final Type<DuelEventS2C> TYPE = Net.payloadType("duel_event");
		public static final StreamCodec<FriendlyByteBuf, DuelEventS2C> CODEC = CustomPacketPayload.codec(
			(p, b) -> {
				b.writeVarInt(p.duelId);
				b.writeUUID(p.player);
				b.writeVarInt(p.note);
				b.writeByte(p.result);
				b.writeVarInt(p.score);
				b.writeVarInt(p.combo);
				b.writeVarInt(p.maxCombo);
				b.writeFloat(p.accuracy);
			}, b -> new DuelEventS2C(b.readVarInt(), b.readUUID(), b.readVarInt(), b.readByte(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readFloat()));

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/** Duel over (or cancelled when winner is absent and cancelled = true). */
	public record DuelEndS2C(int duelId, boolean cancelled, UUID winner, String summary) implements CustomPacketPayload {
		public static final Type<DuelEndS2C> TYPE = Net.payloadType("duel_end");
		public static final StreamCodec<FriendlyByteBuf, DuelEndS2C> CODEC = CustomPacketPayload.codec(
			(p, b) -> {
				b.writeVarInt(p.duelId);
				b.writeBoolean(p.cancelled);
				b.writeUUID(p.winner == null ? new UUID(0, 0) : p.winner);
				b.writeUtf(p.summary, 1024);
			}, b -> {
				int id = b.readVarInt();
				boolean c = b.readBoolean();
				UUID w = b.readUUID();
				return new DuelEndS2C(id, c, w.getMostSignificantBits() == 0 && w.getLeastSignificantBits() == 0 ? null : w, b.readUtf(1024));
			});

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}
}
