package dev.blockbeat;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.blockbeat.map.MapStore;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * In-game catalogue. The site is static (GitHub Pages), so the whole index comes from {@code /api/v1/maps.json}
 * once and search/pagination happen here. Downloads go to blockbeat/maps.
 */
public final class BrowseScreen extends Screen {
	static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).followRedirects(HttpClient.Redirect.NORMAL).build();
	static final int PAGE_SIZE = 8;

	record Item(String id, String title, String artist, String mapper, double duration, String diffs, boolean removed, String haystack) {}

	private EditBox search;
	private String query = "";
	private int page = 1, total;
	private final List<Item> all = new ArrayList<>();
	private final List<Item> items = new ArrayList<>();
	private boolean loaded;
	private final Set<String> busy = new HashSet<>();
	private String status = "Carregando…";

	public BrowseScreen() {
		super(Component.literal("BlockBeat — Mapas"));
	}

	@Override
	protected void init() {
		int w = Math.min(420, width - 20), x0 = (width - w) / 2;
		search = new EditBox(font, x0, 28, w - 70, 18, Component.literal("Buscar"));
		search.setValue(query);
		search.setMaxLength(100);
		addRenderableWidget(search);
		addRenderableWidget(Button.builder(Component.literal("Buscar"), b -> {
			query = search.getValue().trim();
			page = 1;
			apply();
		}).bounds(x0 + w - 66, 27, 66, 20).build());

		Set<String> installed = new HashSet<>();
		for (MapStore.Entry e : MapStore.list()) installed.add(e.map().id());
		for (int i = 0; i < items.size(); i++) {
			Item it = items.get(i);
			int y = 56 + i * 24;
			boolean have = installed.contains(it.id);
			String label = busy.contains(it.id) ? "…" : have ? "Instalado" : it.removed ? "Sem áudio" : "Baixar";
			Button b = Button.builder(Component.literal(label), btn -> download(it)).bounds(x0 + w - 66, y, 66, 20).build();
			b.active = !have && !busy.contains(it.id);
			addRenderableWidget(b);
		}
		int pages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
		Button prev = Button.builder(Component.literal("<"), b -> {
			page--;
			apply();
		}).bounds(x0, height - 28, 30, 20).build();
		prev.active = page > 1;
		Button next = Button.builder(Component.literal(">"), b -> {
			page++;
			apply();
		}).bounds(x0 + 34, height - 28, 30, 20).build();
		next.active = page < pages;
		addRenderableWidget(prev);
		addRenderableWidget(next);
		addRenderableWidget(Button.builder(Component.literal("Fechar"), b -> onClose()).bounds(x0 + w - 66, height - 28, 66, 20).build());
		if (!loaded && status.equals("Carregando…")) fetch();
	}

	@Override
	public boolean keyPressed(int key, int scan, int mods) {
		if ((key == 257 || key == 335) && search.isFocused()) { // Enter
			query = search.getValue().trim();
			page = 1;
			apply();
			return true;
		}
		return super.keyPressed(key, scan, mods);
	}

	@Override
	public void render(GuiGraphics g, int mx, int my, float delta) {
		super.render(g, mx, my, delta);
		int w = Math.min(420, width - 20), x0 = (width - w) / 2;
		g.drawCenteredString(font, title, width / 2, 10, 0xFFFFD23F);
		for (int i = 0; i < items.size(); i++) {
			Item it = items.get(i);
			int y = 56 + i * 24;
			g.fill(x0, y - 1, x0 + w - 70, y + 21, 0x80000000);
			String line1 = font.plainSubstrByWidth(it.artist + " - " + it.title, w - 78);
			String line2 = font.plainSubstrByWidth(String.format("%d:%02d · %s · por %s%s", (int) it.duration / 60, (int) it.duration % 60, it.diffs, it.mapper,
				it.removed ? " · áudio removido" : ""), w - 78);
			g.drawString(font, line1, x0 + 4, y + 1, 0xFFFFFFFF, false);
			g.drawString(font, line2, x0 + 4, y + 11, it.removed ? 0xFFFF8080 : 0xFFAAAAAA, false);
		}
		int pages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
		g.drawString(font, "Página " + page + "/" + pages + " · " + total + " mapas", x0 + 70, height - 22, 0xFFAAAAAA, false);
		if (!status.isEmpty()) g.drawCenteredString(font, status, width / 2, height - 44, 0xFFFFD23F);
	}

	static String fold(String s) {
		return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT);
	}

	private void fetch() {
		status = "Carregando…";
		String url = BlockBeatClient.apiUrl() + "/api/v1/maps.json";
		HTTP.sendAsync(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofString())
			.whenComplete((r, e) -> Minecraft.getInstance().execute(() -> {
				all.clear();
				if (e != null || r.statusCode() != 200) {
					status = "Não consegui falar com " + BlockBeatClient.apiUrl() + (e != null ? "" : " (HTTP " + r.statusCode() + ")");
					items.clear();
					rebuildWidgets();
					return;
				}
				try {
					JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
					for (JsonElement el : o.getAsJsonArray("items")) {
						JsonObject m = el.getAsJsonObject();
						StringBuilder diffs = new StringBuilder();
						for (JsonElement d : m.getAsJsonArray("difficulties")) {
							if (!diffs.isEmpty()) diffs.append('/');
							diffs.append(d.getAsJsonObject().get("name").getAsString());
						}
						String title = m.get("title").getAsString(), artist = m.get("artist").getAsString(), mapper = m.get("mapper").getAsString();
						StringBuilder hay = new StringBuilder(title).append(' ').append(artist).append(' ').append(mapper);
						if (m.has("tags")) for (JsonElement tg : m.getAsJsonArray("tags")) hay.append(' ').append(tg.getAsString());
						all.add(new Item(m.get("id").getAsString(), title, artist, mapper, m.get("duration").getAsDouble(), diffs.toString(),
							m.has("status") && "removed".equals(m.get("status").getAsString()), fold(hay.toString())));
					}
					loaded = true;
					apply();
				} catch (RuntimeException ex) {
					status = "Resposta inválida do site.";
					items.clear();
					rebuildWidgets();
				}
			}));
	}

	/** Search + pagination over the index (local: the site is static). */
	private void apply() {
		items.clear();
		String[] words = fold(query).trim().split("\\s+");
		List<Item> hits = new ArrayList<>();
		for (Item it : all) {
			boolean ok = true;
			for (String wd : words) if (!wd.isEmpty() && !it.haystack.contains(wd)) ok = false;
			if (ok) hits.add(it);
		}
		total = hits.size();
		int pages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
		page = Math.max(1, Math.min(page, pages));
		items.addAll(hits.subList((page - 1) * PAGE_SIZE, Math.min(total, page * PAGE_SIZE)));
		status = !loaded ? status : items.isEmpty() ? "Nenhum mapa encontrado." : "";
		rebuildWidgets();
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
		busy.add(it.id);
		status = "Baixando " + it.title + "…";
		rebuildWidgets();
		Path dir = MapStore.mapsDir();
		Path tmp = dir.resolve(it.id + ".bbmap.part");
		Path out = dir.resolve(it.id + ".bbmap");
		String url = BlockBeatClient.apiUrl() + "/api/v1/maps/" + URLEncoder.encode(it.id, StandardCharsets.UTF_8) + "/download" + (it.removed ? "?noaudio=1" : "");
		HTTP.sendAsync(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(2)).GET().build(), HttpResponse.BodyHandlers.ofFile(tmp))
			.whenComplete((r, e) -> {
				String msg;
				if (e != null) msg = "Falha no download: " + e.getMessage();
				else if (r.statusCode() != 200) msg = r.statusCode() == 451 ? "Áudio removido a pedido do detentor dos direitos." : "Falha no download (HTTP " + r.statusCode() + ")";
				else {
					try {
						dev.blockbeat.map.BbMap.read(tmp); // validate before installing
						Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
						msg = "Instalado: " + it.title + (it.removed ? " (sem áudio: coloque o seu)" : "");
					} catch (Exception ex) {
						msg = "Pacote inválido: " + ex.getMessage();
					}
				}
				try {
					Files.deleteIfExists(tmp);
				} catch (Exception ignored) {
				}
				String fm = msg;
				Minecraft.getInstance().execute(() -> {
					busy.remove(it.id);
					status = fm;
					rebuildWidgets();
				});
			});
	}
}
