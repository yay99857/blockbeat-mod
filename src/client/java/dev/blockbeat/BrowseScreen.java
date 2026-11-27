package dev.blockbeat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.blockbeat.map.MapStore;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * In-game beatmap browser powered directly by public osu! beatmap mirrors
 * (catboy.best with automatic fallback to osu.direct). Downloaded .osz archives are
 * converted on the spot into blockbeat/maps/osu-&lt;setId&gt;.bbmap with no external site needed.
 */
public final class BrowseScreen extends Screen {
	static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build();

	record Item(long setId, String mapId, String title, String artist, String creator, double duration,
				int diffCount, double minStar, double maxStar) {}

	private EditBox search;
	private String query = "";
	private boolean rankedOnly = true;
	private int page = 1;
	private int lastPageSize = -1;
	private boolean initialLoaded, hasMore;
	private final List<Item> items = new ArrayList<>();
	private final Set<String> installed = new HashSet<>();
	private final Set<String> busy = new HashSet<>();
	private String status = "Loading…";
	private int fetchGen;

	public BrowseScreen() {
		super(Component.literal("BlockBeat — osu! Beatmaps"));
	}

	private int pageSize() {
		return Math.max(4, Math.min(8, (height - 98) / 24));
	}

	@Override
	protected void init() {
		clearWidgets();
		int w = Math.min(420, width - 20), x0 = (width - w) / 2;
		int ps = pageSize();
		boolean sizeChanged = lastPageSize > 0 && ps != lastPageSize;
		lastPageSize = ps;

		search = new EditBox(font, x0, 24, w - 134, 18, Component.literal("Search osu! beatmaps"));
		search.setValue(query);
		search.setMaxLength(100);
		addRenderableWidget(search);

		addRenderableWidget(Button.builder(Component.literal(rankedOnly ? "Ranked" : "All"), b -> {
			rankedOnly = !rankedOnly;
			page = 1;
			fetch();
		}).bounds(x0 + w - 130, 23, 62, 20).build());

		addRenderableWidget(Button.builder(Component.literal("Search"), b -> submitSearch()).bounds(x0 + w - 64, 23, 64, 20).build());

		refreshInstalled();
		int visible = Math.min(ps, items.size());
		for (int i = 0; i < visible; i++) {
			Item it = items.get(i);
			int y = 50 + i * 24;
			boolean isBusy = busy.contains(it.mapId);
			boolean have = installed.contains(it.mapId);
			String label = isBusy ? "…" : have ? "Play" : "Download";
			Button b = Button.builder(Component.literal(label), btn -> {
				if (installed.contains(it.mapId)) {
					onClose();
					BlockBeatClient.playFromUi(it.mapId);
				} else {
					download(it);
				}
			}).bounds(x0 + w - 64, y, 64, 20).build();
			b.active = !isBusy;
			addRenderableWidget(b);
		}

		int by = height - 26;
		Button prev = Button.builder(Component.literal("<"), b -> {
			if (page > 1) {
				page--;
				fetch();
			}
		}).bounds(x0, by, 26, 20).build();
		prev.active = page > 1;
		Button next = Button.builder(Component.literal(">"), b -> {
			page++;
			fetch();
		}).bounds(x0 + 28, by, 26, 20).build();
		next.active = hasMore;
		addRenderableWidget(prev);
		addRenderableWidget(next);

		addRenderableWidget(Button.builder(Component.literal("Maps"), b -> Util.getPlatform().openPath(MapStore.mapsDir())).bounds(x0 + w - 186, by, 54, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Settings"), b -> minecraft.setScreen(new SettingsScreen(this))).bounds(x0 + w - 128, by, 64, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose()).bounds(x0 + w - 60, by, 60, 20).build());

		if (!initialLoaded || sizeChanged) {
			initialLoaded = true;
			fetch();
		}
	}

	private void refreshInstalled() {
		installed.clear();
		for (MapStore.Entry e : MapStore.list()) installed.add(e.map().id());
	}

	private void submitSearch() {
		query = search.getValue().trim();
		page = 1;
		fetch();
	}

	@Override
	public boolean keyPressed(int key, int scan, int mods) {
		if ((key == 257 || key == 335) && search.isFocused()) {
			submitSearch();
			return true;
		}
		return super.keyPressed(key, scan, mods);
	}

	@Override
	public void render(GuiGraphics g, int mx, int my, float delta) {
		super.render(g, mx, my, delta);
		int w = Math.min(420, width - 20), x0 = (width - w) / 2;
		g.drawCenteredString(font, title, width / 2, 8, 0xFFFACC15);

		int visible = Math.min(pageSize(), items.size());
		for (int i = 0; i < visible; i++) {
			Item it = items.get(i);
			int y = 50 + i * 24;
			g.fill(x0, y - 1, x0 + w - 68, y + 21, 0x80090C12);
			String line1 = font.plainSubstrByWidth(it.artist + " - " + it.title, w - 76);
			String stars = it.minStar == it.maxStar
				? String.format(Locale.ROOT, "%.1f★", it.minStar)
				: String.format(Locale.ROOT, "%.1f–%.1f★", it.minStar, it.maxStar);
			String line2 = font.plainSubstrByWidth(String.format(Locale.ROOT, "%d:%02d · %d diff%s (%s) · by %s",
				(int) it.duration / 60, (int) it.duration % 60, it.diffCount, it.diffCount == 1 ? "" : "s", stars, it.creator), w - 76);
			g.drawString(font, line1, x0 + 4, y + 1, 0xFFFFFFFF, false);
			g.drawString(font, line2, x0 + 4, y + 11, 0xFF94A3B8, false);
		}
		g.drawString(font, "Page " + page, x0 + 60, height - 20, 0xFFCBD5E1, false);
		if (!status.isEmpty()) g.drawCenteredString(font, status, width / 2, height - 40, 0xFF7FD8FF);
	}

	private void fetch() {
		int gen = ++fetchGen;
		int ps = pageSize();
		int offset = (page - 1) * ps;
		String qEnc = query.isEmpty() ? "" : "&query=" + URLEncoder.encode(query, StandardCharsets.UTF_8);
		String statusParam = rankedOnly ? "&status=1" : "";
		String sortParam = query.isEmpty() ? "&sort=play_count:desc" : "";
		String[] urls = {
			"https://catboy.best/api/v2/search?mode=0&limit=" + (ps + 1) + "&offset=" + offset + statusParam + sortParam + qEnc,
			"https://osu.direct/api/v2/search?mode=0&amount=" + (ps + 1) + "&offset=" + offset + statusParam + qEnc
		};
		status = "Loading…";
		rebuildWidgets();

		CompletableFuture.supplyAsync(() -> queryMirrors(urls), Util.backgroundExecutor()).whenComplete((res, err) -> Minecraft.getInstance().execute(() -> {
			if (gen != fetchGen) return;
			items.clear();
			hasMore = false;
			if (err != null) {
				status = "Mirror error: " + BlockBeatClient.rootMessage(err);
				rebuildWidgets();
				return;
			}
			if (res.size() > ps) {
				hasMore = true;
				items.addAll(res.subList(0, ps));
			} else {
				items.addAll(res);
			}
			status = items.isEmpty() ? "No beatmaps found." : "";
			rebuildWidgets();
		}));
	}

	private static List<Item> queryMirrors(String[] urls) {
		Exception last = null;
		for (String url : urls) {
			try {
				HttpRequest req = HttpRequest.newBuilder(URI.create(url))
					.header("User-Agent", "BlockBeat/0.1")
					.timeout(Duration.ofSeconds(12))
					.GET().build();
				HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
				if (r.statusCode() != 200) throw new IllegalStateException("HTTP " + r.statusCode());
				return parseResults(r.body());
			} catch (Exception e) {
				last = e;
			}
		}
		throw new RuntimeException(last != null ? last.getMessage() : "Could not reach osu! mirrors", last);
	}

	private static List<Item> parseResults(String json) {
		JsonElement root = JsonParser.parseString(json);
		JsonArray arr = root.isJsonArray() ? root.getAsJsonArray() : root.getAsJsonObject().getAsJsonArray("data");
		List<Item> out = new ArrayList<>();
		if (arr == null) return out;
		for (JsonElement el : arr) {
			JsonObject m = el.getAsJsonObject();
			long setId = m.get("id").getAsLong();
			String title = str(m, "title", "Untitled");
			String artist = str(m, "artist", "?");
			String creator = str(m, "creator", "?");
			int count = 0;
			double minStar = Double.MAX_VALUE, maxStar = 0, duration = 0;
			if (m.has("beatmaps") && m.get("beatmaps").isJsonArray()) {
				for (JsonElement be : m.getAsJsonArray("beatmaps")) {
					JsonObject b = be.getAsJsonObject();
					boolean isOsu = (b.has("mode_int") && b.get("mode_int").getAsInt() == 0)
						|| (b.has("mode") && "osu".equalsIgnoreCase(b.get("mode").getAsString()));
					if (!isOsu) continue;
					count++;
					double sr = b.has("difficulty_rating") ? b.get("difficulty_rating").getAsDouble() : 0;
					minStar = Math.min(minStar, sr);
					maxStar = Math.max(maxStar, sr);
					if (b.has("total_length")) duration = Math.max(duration, b.get("total_length").getAsDouble());
				}
			}
			if (count == 0) continue;
			if (minStar == Double.MAX_VALUE) minStar = 0;
			out.add(new Item(setId, "osu-" + setId, title, artist, creator, duration, count, minStar, maxStar));
		}
		return out;
	}

	private static String str(JsonObject o, String k, String def) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : def;
	}

	/** Autotest hook. */
	boolean downloadFirst() {
		if (items.isEmpty()) return false;
		download(items.get(0));
		return true;
	}

	String status() {
		return status;
	}

	private void download(Item it) {
		busy.add(it.mapId);
		status = "Downloading & converting " + it.title + "…";
		rebuildWidgets();
		CompletableFuture.supplyAsync(() -> {
			try {
				ClientMaps.downloadOsuSet(it.setId, it.duration);
				return "Installed: " + it.title + " — click Play!";
			} catch (Exception ex) {
				return "Download failed: " + BlockBeatClient.rootMessage(ex);
			}
		}, Util.backgroundExecutor()).whenComplete((msg, err) -> Minecraft.getInstance().execute(() -> {
			busy.remove(it.mapId);
			status = msg != null ? msg : "Download failed.";
			rebuildWidgets();
		}));
	}
}
