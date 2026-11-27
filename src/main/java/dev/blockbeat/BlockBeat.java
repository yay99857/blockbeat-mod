package dev.blockbeat;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.blockbeat.map.BbMap;
import dev.blockbeat.map.MapStore;
import dev.blockbeat.net.Net;
import dev.blockbeat.server.DuelManager;
import dev.blockbeat.server.ServerConfig;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** Common entrypoint: payloads + the server-side duel system (also runs inside singleplayer's integrated server). */
public final class BlockBeat implements ModInitializer {
	public static final Logger LOG = LoggerFactory.getLogger("blockbeat");

	private static final SuggestionProvider<CommandSourceStack> MAPS = (c, b) -> {
		for (MapStore.Entry e : MapStore.list()) b.suggest(e.map().id());
		return b.buildFuture();
	};
	private static final SuggestionProvider<CommandSourceStack> ARENAS = (c, b) -> {
		for (String a : ServerConfig.ARENAS.keySet()) b.suggest(a);
		return b.buildFuture();
	};

	@Override
	public void onInitialize() {
		Net.register();
		ServerLifecycleEvents.SERVER_STARTING.register(s -> ServerConfig.load());
		ServerTickEvents.END_SERVER_TICK.register(DuelManager::tick);

		ServerPlayNetworking.registerGlobalReceiver(Net.TimeSyncC2S.TYPE, (p, ctx) ->
			ServerPlayNetworking.send(ctx.player(), new Net.TimeSyncS2C(p.clientNanos(), DuelManager.now())));
		ServerPlayNetworking.registerGlobalReceiver(Net.HitC2S.TYPE, (p, ctx) -> DuelManager.onHit(ctx.player(), p));
		ServerPlayNetworking.registerGlobalReceiver(Net.DuelAbortC2S.TYPE, (p, ctx) -> DuelManager.onAbort(ctx.player(), p));
		ServerPlayNetworking.registerGlobalReceiver(Net.AudioStatusC2S.TYPE, (p, ctx) -> DuelManager.onAudioStatus(ctx.player(), p));

		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, env) -> dispatcher.register(literal("bbduel")
			.then(literal("challenge").then(argument("player", EntityArgument.player())
				.then(argument("map", StringArgumentType.string()).suggests(MAPS)
					.executes(c -> challenge(c, null, null))
					.then(argument("difficulty", StringArgumentType.word())
						.executes(c -> challenge(c, StringArgumentType.getString(c, "difficulty"), null))
						.then(argument("arena", StringArgumentType.word()).suggests(ARENAS)
							.executes(c -> challenge(c, StringArgumentType.getString(c, "difficulty"), StringArgumentType.getString(c, "arena"))))))))
			.then(literal("accept").executes(c -> DuelManager.accept(c.getSource().getPlayerOrException())))
			.then(literal("decline").executes(c -> DuelManager.decline(c.getSource().getPlayerOrException())))
			.then(literal("leave").executes(c -> DuelManager.leave(c.getSource().getPlayerOrException())))
			.then(literal("fetch").then(argument("map", StringArgumentType.string()).suggests(MAPS)
				.executes(c -> DuelManager.fetch(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "map")))))
			.then(literal("maps").executes(c -> {
				StringBuilder sb = new StringBuilder();
				for (MapStore.Entry e : MapStore.list()) {
					sb.append("\n- ").append(e.map().id()).append(": ").append(e.map().artist()).append(" - ").append(e.map().title()).append(" [");
					for (BbMap.Diff d : e.map().difficulties()) sb.append(d.id()).append(' ');
					sb.setLength(sb.length() - 1);
					sb.append(']');
				}
				c.getSource().sendSystemMessage(Component.literal(sb.isEmpty() ? "Nenhum mapa em blockbeat/maps do servidor." : "Mapas do servidor:" + sb));
				return 1;
			}))
			.then(literal("arena").requires(s -> s.hasPermission(2))
				.then(literal("set").then(argument("name", StringArgumentType.word()).executes(c -> {
					ServerPlayer p = c.getSource().getPlayerOrException();
					String name = StringArgumentType.getString(c, "name");
					ServerConfig.ARENAS.put(name, new ServerConfig.Arena(name, p.level().dimension().location().toString(),
						p.getX(), p.getY(), p.getZ(), Math.round(p.getYRot() / 90f) * 90f));
					ServerConfig.saveArenas();
					c.getSource().sendSuccess(() -> Component.literal("Arena '" + name + "' salva aqui (os duelistas ficam 13 blocos à esquerda/direita, olhando para frente)."), true);
					return 1;
				})))
				.then(literal("remove").then(argument("name", StringArgumentType.word()).suggests(ARENAS).executes(c -> {
					boolean ok = ServerConfig.ARENAS.remove(StringArgumentType.getString(c, "name")) != null;
					ServerConfig.saveArenas();
					c.getSource().sendSystemMessage(Component.literal(ok ? "Arena removida." : "Arena não existe.").withStyle(ok ? ChatFormatting.WHITE : ChatFormatting.RED));
					return ok ? 1 : 0;
				})))
				.then(literal("list").executes(c -> {
					c.getSource().sendSystemMessage(Component.literal("Arenas: " + (ServerConfig.ARENAS.isEmpty() ? "nenhuma" : String.join(", ", ServerConfig.ARENAS.keySet()))));
					return 1;
				})))
			.then(literal("reload").requires(s -> s.hasPermission(2)).executes(c -> {
				ServerConfig.load();
				c.getSource().sendSuccess(() -> Component.literal("Config do BlockBeat recarregada."), true);
				return 1;
			}))));
	}

	private static int challenge(CommandContext<CommandSourceStack> c, String diff, String arena) throws CommandSyntaxException {
		return DuelManager.challenge(c.getSource().getPlayerOrException(), EntityArgument.getPlayer(c, "player"),
			StringArgumentType.getString(c, "map"), diff, arena);
	}
}
