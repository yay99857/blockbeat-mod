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
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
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
		Config.load(songsDir.resolve("client.json"));
		Skin.skinsDir();
		ClientDuels.init();

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(literal("blockbeat")
			.executes(c -> {
				c.getSource().sendFeedback(msg("Commands: /blockbeat play <map>, /blockbeat maps, /blockbeat browse, /blockbeat settings, /blockbeat skin <name>, /blockbeat dim <0-100>"));
				return 1;
			})
			.then(playCommand("play", false))
			.then(playCommand("auto", true))
			.then(literal("stop").executes(c -> {
				if (Game.current != null && Game.current.duel) {
					c.getSource().sendError(Component.literal("In a duel, use /bbduel leave"));
					return 0;
				}
				Game.stop();
				c.getSource().sendFeedback(msg("Stopped."));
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
				for (String s : songs) sb.append("\n§b").append(s).append("§7 (loose song: map generated on the fly)");
				c.getSource().sendFeedback(msg(sb.isEmpty() ? "Nothing yet. Use /blockbeat browse or drop .osz / .mp3 / .ogg files in " + songsDir.toAbsolutePath() : "Maps and songs:" + sb));
				return 1;
			}))
			.then(literal("import").executes(c -> {
				int converted = MapStore.convertPendingOsz();
				int total = MapStore.list().size();
				c.getSource().sendFeedback(msg("Converted " + converted + " .osz archive(s). Total installed maps: " + total));
				return 1;
			}))
			.then(literal("browse").executes(c -> {
				pendingScreen = new BrowseScreen(); // opened next tick, after the chat screen closes
				return 1;
			}))
			.then(literal("settings").executes(c -> {
				pendingScreen = new SettingsScreen(null);
				return 1;
			}))
			.then(literal("skin")
				.executes(c -> {
					Skin cur = Skin.active();
					StringBuilder sb = new StringBuilder("Skin: ").append(cur.displayName()).append(" (").append(cur.id()).append(") · available: ");
					List<Skin> list = Skin.list();
					for (int i = 0; i < list.size(); i++) {
						if (i > 0) sb.append(", ");
						sb.append(list.get(i).id());
					}
					c.getSource().sendFeedback(msg(sb.toString()));
					return 1;
				})
				.then(argument("name", StringArgumentType.word()).suggests(SKINS).executes(c -> {
					String name = StringArgumentType.getString(c, "name");
					if ("reload".equalsIgnoreCase(name)) {
						Skin.reload();
						c.getSource().sendFeedback(msg("Reloaded " + Skin.list().size() + " skins."));
						return 1;
					}
					if (!Skin.select(name)) {
						c.getSource().sendError(Component.literal("Unknown skin \"" + name + "\" (see /blockbeat skin)"));
						return 0;
					}
					Config.save();
					c.getSource().sendFeedback(msg("Skin = " + Skin.active().displayName()));
					return 1;
				})))
			.then(literal("dim")
				.executes(c -> {
					c.getSource().sendFeedback(msg(String.format(Locale.ROOT, "Background dim: %d%% (duel: %d%%)",
						Math.round(Config.bgDim * 100), Math.round(Config.duelDim * 100))));
					return 1;
				})
				.then(argument("percent", IntegerArgumentType.integer(0, 100)).executes(c -> {
					Config.bgDim = IntegerArgumentType.getInteger(c, "percent") / 100f;
					Config.save();
					c.getSource().sendFeedback(msg("Background dim = " + Math.round(Config.bgDim * 100) + "%"));
					return 1;
				})))
			.then(literal("export").then(argument("song", StringArgumentType.string()).suggests(SONGS).executes(c -> {
				Path song = songsDir.resolve(StringArgumentType.getString(c, "song")).normalize();
				if (!song.startsWith(songsDir) || !Files.isRegularFile(song)) {
					c.getSource().sendError(Component.literal("Song not found."));
					return 0;
				}
				c.getSource().sendFeedback(msg("Generating map…"));
				Minecraft mc = Minecraft.getInstance();
				CompletableFuture.supplyAsync(() -> {
					try {
						return ClientMaps.export(song);
					} catch (IOException e) {
						throw new RuntimeException(e);
					}
				}, Util.backgroundExecutor()).whenComplete((p, err) -> mc.execute(() -> {
					if (mc.player == null) return;
					if (err != null) mc.player.displayClientMessage(Component.literal("[BlockBeat] Error: " + rootMessage(err)).withStyle(ChatFormatting.RED), false);
					else mc.player.displayClientMessage(msg("Map saved: " + p.getFileName() + " (tweak it and submit it to the catalogue)"), false);
				}));
				return 1;
			})))
			.then(literal("offset")
				.executes(c -> {
					c.getSource().sendFeedback(msg("Current offset: " + Config.offsetMs + " ms (positive = notes later)"));
					return 1;
				})
				.then(argument("ms", IntegerArgumentType.integer(-300, 300)).executes(c -> {
					Config.offsetMs = IntegerArgumentType.getInteger(c, "ms");
					Config.save();
					c.getSource().sendFeedback(msg("Offset = " + Config.offsetMs + " ms"));
					return 1;
				})))
			.then(literal("size")
				.executes(c -> {
					c.getSource().sendFeedback(msg(String.format(java.util.Locale.ROOT, "Note size (solo): %.2f blocks (default %.2f). Duels always use the default.",
						Config.noteSize, NoteRenderer.DEFAULT_SIZE)));
					return 1;
				})
				.then(argument("blocks", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(NoteRenderer.MIN_SIZE, NoteRenderer.MAX_SIZE)).executes(c -> {
					Config.noteSize = com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "blocks");
					Config.save();
					c.getSource().sendFeedback(msg(String.format(java.util.Locale.ROOT, "Note size = %.2f blocks (solo play)", Config.noteSize)));
					return 1;
				})))
			.then(literal("api")
				.executes(c -> {
					c.getSource().sendFeedback(msg("Site/API: " + Config.apiUrl));
					return 1;
				})
				.then(argument("url", StringArgumentType.greedyString()).executes(c -> {
					Config.apiUrl = StringArgumentType.getString(c, "url").trim().replaceAll("/+$", "");
					Config.save();
					c.getSource().sendFeedback(msg("Site/API = " + Config.apiUrl));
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
		return Config.apiUrl;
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
	private static final SuggestionProvider<FabricClientCommandSource> SKINS = (c, b) -> {
		b.suggest("reload");
		for (Skin s : Skin.list()) b.suggest(s.id());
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
		return literal(name)
			.executes(c -> sendPlayUsage(c, name))
			.then(argument("map", StringArgumentType.string()).suggests(TARGETS)
				.executes(c -> run(c, auto, null))
				.then(argument("difficulty", StringArgumentType.word()).suggests(DIFFS)
					.executes(c -> run(c, auto, StringArgumentType.getString(c, "difficulty")))));
	}

	private static int sendPlayUsage(CommandContext<FabricClientCommandSource> c, String cmd) {
		List<MapStore.Entry> maps = MapStore.list();
		List<String> songs = listSongs();
		MutableComponent out = Component.literal("[BlockBeat] ").withStyle(ChatFormatting.GOLD)
			.append(Component.literal("Usage: /blockbeat " + cmd + " <map> [difficulty]").withStyle(ChatFormatting.WHITE));
		if (maps.isEmpty() && songs.isEmpty()) {
			out.append(Component.literal(" (no maps installed yet — run /blockbeat browse)").withStyle(ChatFormatting.GRAY));
			c.getSource().sendFeedback(out);
			return 1;
		}
		out.append(Component.literal("\nClick to play: ").withStyle(ChatFormatting.GRAY));
		boolean first = true;
		for (MapStore.Entry e : maps) {
			if (!first) out.append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY));
			first = false;
			String id = e.map().id();
			String runCmd = "/blockbeat " + cmd + " " + id;
			out.append(Component.literal("[" + id + "]").withStyle(s -> s
				.withColor(ChatFormatting.YELLOW)
				.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, runCmd))
				.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(e.map().artist() + " - " + e.map().title())))));
		}
		for (String song : songs) {
			if (!first) out.append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY));
			first = false;
			String arg = song.matches("[0-9A-Za-z_\\-.+]+") ? song : '"' + song + '"';
			String runCmd = "/blockbeat " + cmd + " " + arg;
			out.append(Component.literal("[" + song + "]").withStyle(s -> s
				.withColor(ChatFormatting.AQUA)
				.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, runCmd))
				.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Play loose song")))));
		}
		c.getSource().sendFeedback(out);
		return 1;
	}

	private static int run(CommandContext<FabricClientCommandSource> c, boolean auto, String diff) {
		if (Game.current != null && Game.current.duel && !Game.current.finished) {
			c.getSource().sendError(Component.literal("You're in a duel."));
			return 0;
		}
		return load(StringArgumentType.getString(c, "map"), diff, auto) ? 1 : 0;
	}

	static void loadForTest(String key) {
		load(key, "normal", true);
	}

	static void playFromUi(String mapId) {
		load(mapId, null, false);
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
			if (mc.player != null) mc.player.displayClientMessage(Component.literal("[BlockBeat] Couldn't find \"" + key + "\" (see /blockbeat maps)").withStyle(ChatFormatting.RED), false);
			return false;
		}
		loading = true;
		lastKey = key;
		lastDiff = diff;
		lastAuto = auto;
		Game.stop();
		if (mc.player != null) mc.player.displayClientMessage(msg("Loading " + key + "…"), false);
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
				mc.player.displayClientMessage(Component.literal("[BlockBeat] Error: " + rootMessage(err)).withStyle(ChatFormatting.RED), false);
				return;
			}
			String title = (String) res[0];
			BbMap.Diff d = (BbMap.Diff) res[1];
			AudioData audio = (AudioData) res[2];
			Game.start(Game.solo(title, d.name(), audio, d, (Integer) res[3], auto));
			mc.player.displayClientMessage(msg(String.format("%s · %s · %d notes · %d:%02d%s", title, d.name(), d.notes().size(),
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
