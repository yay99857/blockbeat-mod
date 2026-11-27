package dev.blockbeat;

import dev.blockbeat.map.BbMap;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import java.nio.file.Path;

/**
 * Dev-only smoke tests (never active unless the system properties are set):
 * <ul>
 * <li>-Dblockbeat.autotest=&lt;song&gt;: solo autoplay in a fresh world, screenshots, quit.</li>
 * <li>-Dblockbeat.duel=host|guest|spec -Dblockbeat.duel.song=&lt;song&gt;: the host opens a world to LAN, the guest and the
 * spectator join, the host challenges the guest, both duel in autoplay, everyone takes screenshots, quit.</li>
 * </ul>
 */
final class AutoTest {
	private static final int LAN_PORT = 25599;
	private static int stage, ticks, shots;
	private static String role;
	private static String mapId;
	private static boolean sawDuel, muted;

	static void init() {
		String song = System.getProperty("blockbeat.autotest");
		role = System.getProperty("blockbeat.duel");
		if (song == null && role == null) return;
		BlockBeatClient.LOG.info("[autotest] enabled solo={} duel={}", song, role);
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			mc.options.pauseOnLostFocus = false;
			if (role != null && !role.equals("host") && !muted) { // three clients playing the same song at once is just noise
				mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
				muted = true;
			}
			mc.options.tutorialStep = net.minecraft.client.tutorial.TutorialSteps.NONE;
			if ("browse".equals(song)) browse(mc);
			else if ("settings".equals(song)) settingsTest(mc);
			else if (role == null) solo(mc, song);
			else if (role.equals("host")) host(mc);
			else joiner(mc);
		});
	}

	// ------------------------------------------------------------------ solo

	private static final double[] SOLO_SHOTS = {6, 14, 25, 40};

	private static void solo(Minecraft mc, String song) {
		double limit = Double.parseDouble(System.getProperty("blockbeat.autotest.seconds", "50"));
		switch (stage) {
			case 0 -> openWorld(mc, "blockbeat-test");
			case 1 -> {
				if (inWorld(mc) && ++ticks > 120) {
					setupSky(mc);
					ticks = 0;
					stage = 2;
				}
			}
			case 2 -> {
				if (++ticks > 60) {
					BlockBeatClient.loadForTest(song);
					ticks = 0;
					stage = 3;
				}
			}
			case 3 -> {
				Game g = Game.current;
				if (g == null) {
					if (++ticks > 1200) quit(mc, "song never started");
					return;
				}
				double t = g.songTime();
				if (++ticks % 100 == 0) log(g, t);
				if (shots < SOLO_SHOTS.length && t >= SOLO_SHOTS[shots]) shot(mc, "bb_" + (shots++) + ".png");
				if (t >= limit && !g.finished) {
					log(g, t);
					g.finish(mc);
					ticks = 0;
					stage = 4;
				}
			}
			case 4 -> {
				if (++ticks == 20) shot(mc, "bb_results.png");
				if (ticks == 40) quit(mc, null);
			}
			default -> {}
		}
	}

	// ------------------------------------------------------------------ in-game catalogue

	private static void browse(Minecraft mc) {
		switch (stage) {
			case 0 -> openWorld(mc, "blockbeat-test");
			case 1 -> {
				if (inWorld(mc) && ++ticks > 100) {
					mc.setScreen(new BrowseScreen());
					ticks = 0;
					stage = 2;
				}
			}
			case 2 -> {
				if (++ticks == 60) {
					shot(mc, "browse_list.png");
					boolean ok = mc.screen instanceof BrowseScreen b && b.downloadFirst();
					BlockBeatClient.LOG.info("[autotest] browse: download started={}", ok);
				}
				if (ticks == 260) {
					shot(mc, "browse_after.png");
					if (mc.screen instanceof BrowseScreen b) BlockBeatClient.LOG.info("[autotest] browse status: {}", b.status());
					for (var e : dev.blockbeat.map.MapStore.list()) BlockBeatClient.LOG.info("[autotest] installed: {} {}", e.map().id(), e.map().title());
				}
				if (ticks == 290) quit(mc, null);
			}
			default -> {}
		}
	}

	private static void settingsTest(Minecraft mc) {
		switch (stage) {
			case 0 -> openWorld(mc, "blockbeat-test");
			case 1 -> {
				if (inWorld(mc) && ++ticks > 100) {
					Skin.select("clean");
					mc.setScreen(new SettingsScreen(null));
					ticks = 0;
					stage = 2;
				}
			}
			case 2 -> {
				if (++ticks == 25) shot(mc, "settings_visual.png");
				if (ticks == 35) {
					Skin.select("whitecat");
					mc.setScreen(new SettingsScreen(null));
				}
				if (ticks == 60) shot(mc, "settings_whitecat.png");
				if (ticks == 75) quit(mc, null);
			}
			default -> {}
		}
	}

	// ------------------------------------------------------------------ duel: host

	private static void host(Minecraft mc) {
		switch (stage) {
			case 0 -> {
				if (mc.screen instanceof TitleScreen && mc.level == null) {
					String siteMap = System.getProperty("blockbeat.duel.map"); // fetch test: a map that is on the site
					if (siteMap != null) {
						mapId = siteMap;
						BlockBeatClient.LOG.info("[autotest] dueling on site map {}", mapId);
					} else try {
						Path out = ClientMaps.export(BlockBeatClient.songsDir.resolve(System.getProperty("blockbeat.duel.song")));
						mapId = BbMap.read(out).id();
						BlockBeatClient.LOG.info("[autotest] exported {} as {}", out, mapId);
					} catch (Exception e) {
						quit(mc, "export failed: " + e);
						return;
					}
					openWorld(mc, "blockbeat-duel");
				}
			}
			case 1 -> {
				if (inWorld(mc) && ++ticks > 120) {
					var server = mc.getSingleplayerServer();
					boolean ok = server.publishServer(GameType.CREATIVE, true, LAN_PORT);
					server.setUsesAuthentication(false); // dev clients are offline accounts
					BlockBeatClient.LOG.info("[autotest] LAN published: {}", ok);
					setupSky(mc);
					cmd(mc, "execute at @s run fill ~-20 199 ~-20 ~20 199 ~20 minecraft:glass");
					ticks = 0;
					stage = 2;
				}
			}
			case 2 -> {
				int online = mc.getConnection().getOnlinePlayers().size();
				if (++ticks % 100 == 0) BlockBeatClient.LOG.info("[autotest] waiting for players: {}", online);
				if (online >= 3 && ticks > 60) {
					cmd(mc, "execute as @a[name=Guest] at @p[name=Host] run tp @s ~6 ~ ~ 0 0");
					cmd(mc, System.getProperty("blockbeat.spectatorTp", "execute as @a[name=Spectator] at @p[name=Host] run tp @s ~ ~3 ~-15 0 12"));
					cmd(mc, "gamemode creative @a");
					ticks = 0;
					stage = 3;
				}
				if (ticks > 20 * 240) quit(mc, "players never joined");
			}
			case 3 -> {
				if (++ticks == 60) cmd(mc, "bbduel challenge Guest " + mapId + " normal");
				duelShots(mc);
			}
			default -> {}
		}
	}

	// ------------------------------------------------------------------ duel: guest / spectator

	private static void joiner(Minecraft mc) {
		switch (stage) {
			case 0 -> {
				if (mc.level == null && mc.screen instanceof TitleScreen && ++ticks % 100 == 0) {
					ServerData data = new ServerData("blockbeat", "localhost:" + LAN_PORT, ServerData.Type.OTHER);
					ConnectScreen.startConnecting(mc.screen, mc, ServerAddress.parseString(data.ip), data, false, null);
				}
				if (inWorld(mc)) {
					ticks = 0;
					stage = 1;
				}
				if (ticks > 20 * 300) quit(mc, "could not connect");
			}
			case 1 -> {
				ticks++;
				if (role.equals("guest") && !ClientDuels.isDueling(mc.player.getUUID()) && !sawDuel && ticks % 60 == 0) cmd(mc, "bbduel accept");
				duelShots(mc);
			}
			default -> {}
		}
	}

	private static final double[] DUEL_SHOTS = {-2, 8, 16, 26, 38};

	private static int frames;

	/** -Dblockbeat.record=<dir>: save every tick's frame (20 fps) while the duel runs, for trailers. */
	private static void recordFrame(Minecraft mc, ClientDuels.Duel d, double t) {
		String dir = System.getProperty("blockbeat.record");
		if (dir == null || d.over && System.nanoTime() - d.overAt > 4_000_000_000L || t < -1.5) return;
		if (mc.screen != null) mc.setScreen(null); // a menu opened over the camera would ruin the take
		// locked camera: free the mouse so nothing can turn it, face the way the duelists face, slightly down
		mc.mouseHandler.releaseMouse();
		if (mc.player != null && d.sides.length > 0) {
			float yaw = d.sides[0].info.yaw(), pitch = Float.parseFloat(System.getProperty("blockbeat.record.pitch", "2"));
			mc.player.setYRot(yaw);
			mc.player.setXRot(pitch);
			mc.player.yRotO = yaw;
			mc.player.xRotO = pitch;
			mc.player.setYHeadRot(yaw);
		}
		java.io.File out = new java.io.File(dir, String.format("f%05d.png", frames++));
		out.getParentFile().mkdirs();
		com.mojang.blaze3d.platform.NativeImage img = net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget());
		net.minecraft.Util.ioPool().execute(() -> {
			try (img) {
				img.writeToFile(out);
			} catch (java.io.IOException e) {
				BlockBeatClient.LOG.warn("[autotest] frame {} failed: {}", out, e.toString());
			}
		});
	}

	/** Screenshots + exit once the duel this client is watching ends. */
	private static void duelShots(Minecraft mc) {
		ClientDuels.Duel d = ClientDuels.DUELS.values().stream().findFirst().orElse(null);
		if (d == null) {
			if (sawDuel && ++ticks > 100) quit(mc, null);
			return;
		}
		sawDuel = true;
		double t = d.songTime();
		recordFrame(mc, d, t);
		if (role.equals("host") && shots == 3 && t >= DUEL_SHOTS[3] - 1) mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		if (role.equals("host") && shots == 4 && t >= DUEL_SHOTS[4] - 1) mc.options.setCameraType(CameraType.FIRST_PERSON);
		if (shots < DUEL_SHOTS.length && t >= DUEL_SHOTS[shots]) {
			shot(mc, "duel_" + role + "_" + (shots++) + ".png");
		}
		if (mc.level.getGameTime() % 100 == 0) {
			StringBuilder sb = new StringBuilder();
			for (ClientDuels.Side s : d.sides) sb.append(s.info.name()).append('=').append(s.score).append('/').append(s.combo).append("x ");
			BlockBeatClient.LOG.info("[autotest] {} t={} {}", role, String.format("%.1f", t), sb);
		}
		if (d.over) {
			if (d.overAt + 2_000_000_000L < System.nanoTime() && shots < 99) {
				shot(mc, "duel_" + role + "_end.png");
				BlockBeatClient.LOG.info("[autotest] {} result: {}", role, d.summary);
				shots = 99;
			}
			if (d.overAt + 8_000_000_000L < System.nanoTime()) quit(mc, null); // after the 5 s return-to-origin
		}
	}

	// ------------------------------------------------------------------ helpers

	private static void openWorld(Minecraft mc, String world) {
		if (!(mc.screen instanceof TitleScreen) || mc.level != null) return;
		stage = 1;
		if (mc.getLevelSource().levelExists(world)) {
			mc.createWorldOpenFlows().openWorld(world, () -> {});
		} else {
			LevelSettings settings = new LevelSettings(world, GameType.CREATIVE, false, net.minecraft.world.Difficulty.PEACEFUL, true,
				new GameRules(), WorldDataConfiguration.DEFAULT);
			mc.createWorldOpenFlows().createFreshLevel(world, settings, new WorldOptions(20261127L, false, false),
				WorldPresets::createNormalWorldDimensions, new TitleScreen());
		}
	}

	private static boolean inWorld(Minecraft mc) {
		return mc.player != null && mc.level != null && mc.getConnection() != null;
	}

	private static void setupSky(Minecraft mc) {
		cmd(mc, "time set day");
		cmd(mc, "weather clear");
		cmd(mc, "gamerule doDaylightCycle false");
		cmd(mc, "execute at @s run fill ~-1 199 ~-1 ~1 199 ~1 minecraft:glass");
		cmd(mc, "tp @s ~ 200 ~ 0 0");
	}

	private static void cmd(Minecraft mc, String c) {
		mc.player.connection.sendCommand(c);
	}

	private static void quit(Minecraft mc, String error) {
		if (error != null) BlockBeatClient.LOG.error("[autotest] {}", error);
		BlockBeatClient.LOG.info("[autotest] done");
		stage = 999;
		mc.stop();
	}

	private static void log(Game g, double t) {
		BlockBeatClient.LOG.info("[autotest] t={} score={} acc={} combo={} max={} 300={} 100={} 50={} miss={} paused={}",
			String.format("%.2f", t), g.tally.score, String.format("%.2f", g.tally.accuracy() * 100), g.tally.combo, g.tally.maxCombo,
			g.tally.counts[0], g.tally.counts[1], g.tally.counts[2], g.tally.counts[3], g.player.isPaused());
	}

	private static void shot(Minecraft mc, String name) {
		Screenshot.grab(mc.gameDirectory, name, mc.getMainRenderTarget(), c -> BlockBeatClient.LOG.info("[autotest] {}", c.getString()));
	}
}
