package dev.blockbeat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.blockbeat.BeatmapGenerator.Difficulty;
import dev.blockbeat.map.BbMap;
import dev.blockbeat.map.MapStore;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public final class BlockBeatClient implements ClientModInitializer {
	public static final Logger LOG = LoggerFactory.getLogger("blockbeat");
	public static Path songsDir;
	/** Dev/testing: play our side of duels in autoplay. */
	public static boolean duelAutoplay = Boolean.getBoolean("blockbeat.duelauto");

	private static String apiUrl = "https://yay99857.github.io/blockbeat";
	private static String lastKey, lastDiff;
	private static boolean lastAuto, loading;
	private static Screen pendingScreen;

	@Override
	public void onInitializeClient() {
		songsDir = MapStore.root();
		try {
			Files.createDirectories(songsDir);
		} catch (IOException e) {
			LOG.error("Could not create {}", songsDir, e);
		}
		MapStore.mapsDir();
		loadConfig();
		ClientDuels.init();

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(literal("blockbeat")
			.then(playCommand("play", false))
			.then(playCommand("auto", true))
			.then(literal("stop").executes(c -> {
				if (Game.current != null && Game.current.duel) {
					c.getSource().sendError(Component.literal("Num duelo, use /bbduel leave"));
					return 0;
				}
				Game.stop();
				c.getSource().sendFeedback(msg("Parado."));
				return 1;
			}))
			.then(literal("maps").executes(c -> {
				List<MapStore.Entry> maps = MapStore.list();
				List<String> songs = listSongs();
				StringBuilder sb = new StringBuilder();
				for (MapStore.Entry e : maps) {
					sb.append("\n§e").append(e.map().id()).append("§r ").append(e.map().artist()).append(" - ").append(e.map().title()).append(" §7[");
					for (BbMap.Diff d : e.map().difficulties()) sb.append(d.id()).append(' ');
					sb.setLength(sb.length() - 1);
					sb.append("]§r");
				}
				for (String s : songs) sb.append("\n§b").append(s).append("§7 (música solta: mapa gerado na hora)");
				c.getSource().sendFeedback(msg(sb.isEmpty() ? "Nada ainda. Use /blockbeat browse ou coloque músicas em " + songsDir.toAbsolutePath() : "Mapas e músicas:" + sb));
				return 1;
			}))
			.then(literal("browse").executes(c -> {
				pendingScreen = new BrowseScreen(); // opened next tick, after the chat screen closes
				return 1;
			}))
			.then(literal("export").then(argument("song", StringArgumentType.string()).suggests(SONGS).executes(c -> {
				Path song = songsDir.resolve(StringArgumentType.getString(c, "song")).normalize();
				if (!song.startsWith(songsDir) || !Files.isRegularFile(song)) {
					c.getSource().sendError(Component.literal("Música não encontrada."));
					return 0;
				}
				c.getSource().sendFeedback(msg("Gerando mapa…"));
				Minecraft mc = Minecraft.getInstance();
				CompletableFuture.supplyAsync(() -> {
					try {
						return ClientMaps.export(song);
					} catch (IOException e) {
						throw new RuntimeException(e);
					}
				}, Util.backgroundExecutor()).whenComplete((p, err) -> mc.execute(() -> {
					if (mc.player == null) return;
					if (err != null) mc.player.displayClientMessage(Component.literal("[BlockBeat] Erro: " + rootMessage(err)).withStyle(ChatFormatting.RED), false);
					else mc.player.displayClientMessage(msg("Mapa salvo: " + p.getFileName() + " (abra no editor do site para ajustar e enviar)"), false);
				}));
				return 1;
			})))
			.then(literal("offset")
				.executes(c -> {
					c.getSource().sendFeedback(msg("Offset atual: " + Game.offsetMs + " ms (positivo = notas mais tarde)"));
					return 1;
				})
				.then(argument("ms", IntegerArgumentType.integer(-300, 300)).executes(c -> {
					Game.offsetMs = IntegerArgumentType.getInteger(c, "ms");
					saveConfig();
					c.getSource().sendFeedback(msg("Offset = " + Game.offsetMs + " ms"));
					return 1;
				})))
			.then(literal("size")
				.executes(c -> {
					c.getSource().sendFeedback(msg(String.format(java.util.Locale.ROOT, "Tamanho das notas (solo): %.2f blocos (padrão %.2f). Duelos usam sempre o padrão.",
						Game.soloSize, NoteRenderer.DEFAULT_SIZE)));
					return 1;
				})
				.then(argument("blocos", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(NoteRenderer.MIN_SIZE, NoteRenderer.MAX_SIZE)).executes(c -> {
					Game.soloSize = com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "blocos");
					if (Game.current != null && !Game.current.duel) NoteRenderer.SIZE = Game.soloSize;
					saveConfig();
					c.getSource().sendFeedback(msg(String.format(java.util.Locale.ROOT, "Tamanho das notas = %.2f blocos (vale no solo)", Game.soloSize)));
					return 1;
				})))
			.then(literal("api")
				.executes(c -> {
					c.getSource().sendFeedback(msg("Site/API: " + apiUrl));
					return 1;
				})
				.then(argument("url", StringArgumentType.greedyString()).executes(c -> {
					apiUrl = StringArgumentType.getString(c, "url").trim().replaceAll("/+$", "");
					saveConfig();
					c.getSource().sendFeedback(msg("Site/API = " + apiUrl));
					return 1;
				})))));

		WorldRenderEvents.LAST.register(ctx -> {
			ClientDuels.renderWorld(ctx); // depth-tested: other duelists, panels, name plates
			Game g = Game.current;
			if (g == null) return;
			g.frame();
			g.renderWorld(ctx); // clears depth: our notes always visible
		});
		HudRenderCallback.EVENT.register((graphics, delta) -> {
			if (Minecraft.getInstance().options.hideGui) return;
			Game g = Game.current;
			if (g != null) g.renderHud(graphics);
			ClientDuels.renderHud(graphics);
		});
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (Game.current != null && (mc.level == null || mc.player == null)) Game.stop();
			if (pendingScreen != null && mc.screen == null) {
				mc.setScreen(pendingScreen);
				pendingScreen = null;
			}
			if (mc.level != null) ClientDuels.tick(mc);
		});
		AutoTest.init();
	}

	// ------------------------------------------------------------------ config

	public static String apiUrl() {
		return apiUrl;
	}

	private static Path configFile() {
		return songsDir.resolve("client.json");
	}

	private static void loadConfig() {
		try {
			if (Files.isRegularFile(configFile())) {
				JsonObject o = JsonParser.parseString(Files.readString(configFile(), StandardCharsets.UTF_8)).getAsJsonObject();
				if (o.has("apiUrl")) apiUrl = o.get("apiUrl").getAsString();
				if (o.has("offsetMs")) Game.offsetMs = o.get("offsetMs").getAsInt();
				if (o.has("noteSize")) Game.soloSize = Math.max(NoteRenderer.MIN_SIZE, Math.min(NoteRenderer.MAX_SIZE, o.get("noteSize").getAsDouble()));
			}
		} catch (Exception e) {
			LOG.warn("Bad blockbeat/client.json: {}", e.toString());
		}
	}

	private static void saveConfig() {
		JsonObject o = new JsonObject();
		o.addProperty("apiUrl", apiUrl);
		o.addProperty("offsetMs", Game.offsetMs);
		o.addProperty("noteSize", Game.soloSize);
		try {
			Files.writeString(configFile(), o.toString(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			LOG.warn("Could not save client config", e);
		}
	}

	// ------------------------------------------------------------------ play

	private static final SuggestionProvider<FabricClientCommandSource> TARGETS = (c, b) -> {
		for (MapStore.Entry e : MapStore.list()) b.suggest(e.map().id());
		for (String s : listSongs()) b.suggest(s.matches("[0-9A-Za-z_\\-.+]+") ? s : '"' + s + '"');
		return b.buildFuture();
	};
	private static final SuggestionProvider<FabricClientCommandSource> SONGS = (c, b) -> {
		for (String s : listSongs()) b.suggest(s.matches("[0-9A-Za-z_\\-.+]+") ? s : '"' + s + '"');
		return b.buildFuture();
	};
	private static final SuggestionProvider<FabricClientCommandSource> DIFFS = (c, b) -> {
		String key = StringArgumentType.getString(c, "map");
		MapStore.Entry e = MapStore.find(key);
		if (e != null) for (BbMap.Diff d : e.map().difficulties()) b.suggest(d.id());
		else for (Difficulty d : Difficulty.values()) b.suggest(d.name().toLowerCase(Locale.ROOT));
		return b.buildFuture();
	};

	private static LiteralArgumentBuilder<FabricClientCommandSource> playCommand(String name, boolean auto) {
		return literal(name).then(argument("map", StringArgumentType.string()).suggests(TARGETS)
			.executes(c -> run(c, auto, null))
			.then(argument("difficulty", StringArgumentType.word()).suggests(DIFFS)
				.executes(c -> run(c, auto, StringArgumentType.getString(c, "difficulty")))));
	}

	private static int run(CommandContext<FabricClientCommandSource> c, boolean auto, String diff) {
		if (Game.current != null && Game.current.duel && !Game.current.finished) {
			c.getSource().sendError(Component.literal("Você está num duelo."));
			return 0;
		}
		return load(StringArgumentType.getString(c, "map"), diff, auto) ? 1 : 0;
	}

	static void loadForTest(String key) {
		load(key, "normal", true);
	}

	public static void restart() {
		if (lastKey != null) load(lastKey, lastDiff, lastAuto);
	}

	/** key = map id / file name, or a raw song file in blockbeat/. */
	private static boolean load(String key, String diff, boolean auto) {
		Minecraft mc = Minecraft.getInstance();
		if (loading) return false;
		MapStore.Entry entry = MapStore.find(key);
		Path song = entry == null ? songsDir.resolve(key).normalize() : null;
		if (entry == null && (!song.startsWith(songsDir) || !Files.isRegularFile(song))) {
			if (mc.player != null) mc.player.displayClientMessage(Component.literal("[BlockBeat] Não encontrei \"" + key + "\" (veja /blockbeat maps)").withStyle(ChatFormatting.RED), false);
			return false;
		}
		loading = true;
		lastKey = key;
		lastDiff = diff;
		lastAuto = auto;
		Game.stop();
		if (mc.player != null) mc.player.displayClientMessage(msg("Carregando " + key + "…"), false);
		CompletableFuture.supplyAsync(() -> {
			try {
				if (entry != null) {
					BbMap.Diff d = entry.map().diff(diff);
					return new Object[]{entry.map().artist() + " - " + entry.map().title(), d, ClientMaps.loadAudio(entry), entry.map().offsetMs()};
				}
				Difficulty dd = Difficulty.NORMAL;
				if (diff != null) dd = Difficulty.valueOf(diff.toUpperCase(Locale.ROOT));
				AudioData audio = AudioDecoder.decode(song);
				String did = dd.name().toLowerCase(Locale.ROOT);
				return new Object[]{song.getFileName().toString(), new BbMap.Diff(did, did, dd.approach, BeatmapGenerator.generate(audio, dd)), audio, 0};
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}, Util.backgroundExecutor()).whenComplete((res, err) -> mc.execute(() -> {
			loading = false;
			if (mc.player == null) return;
			if (err != null) {
				LOG.error("Failed to load {}", key, err);
				mc.player.displayClientMessage(Component.literal("[BlockBeat] Erro: " + rootMessage(err)).withStyle(ChatFormatting.RED), false);
				return;
			}
			String title = (String) res[0];
			BbMap.Diff d = (BbMap.Diff) res[1];
			AudioData audio = (AudioData) res[2];
			Game.start(Game.solo(title, d.name(), audio, d, (Integer) res[3], auto));
			mc.player.displayClientMessage(msg(String.format("%s · %s · %d notas · %d:%02d%s", title, d.name(), d.notes().size(),
				(int) audio.duration() / 60, (int) audio.duration() % 60, auto ? " · autoplay" : "")), false);
		}));
		return true;
	}

	static String rootMessage(Throwable t) {
		while (t.getCause() != null) t = t.getCause();
		return t.getMessage() != null ? t.getMessage() : t.toString();
	}

	static List<String> listSongs() {
		try (Stream<Path> s = Files.list(songsDir)) {
			List<String> out = new ArrayList<>();
			for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
				String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
				if (n.endsWith(".mp3") || n.endsWith(".ogg") || n.endsWith(".m4a") || n.endsWith(".wav") || n.endsWith(".flac")) out.add(p.getFileName().toString());
			}
			return out;
		} catch (IOException e) {
			return List.of();
		}
	}

	static Component msg(String text) {
		return Component.literal("[BlockBeat] ").withStyle(ChatFormatting.GOLD).append(Component.literal(text).withStyle(ChatFormatting.WHITE));
	}
}
