package com.mia;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Aparece una Mía por jugador, la mueve cada tick y la conecta con la IA. */
public final class MiaManager {
    private static final Pattern TRIGGER = Pattern.compile(
        "^(?:m[ií]a|ia)(?![a-záéíóúñ])[\\s,:.!¡¿-]*(.*)$",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
    private static final Map<UUID, Companion> COMPANIONS = new HashMap<>();

    private static MinecraftServer server;
    private static MiaConfig config;
    private static MiaMemory memory;

    private MiaManager() {}

    static final class Companion {
        MiaPlayer mia;
        String modo = "follow";            // follow | stay | free
        Vec3 destino;
        long siguienteVuelta, bloqueoHasta, ultimoPensar;
        boolean ocupada;
        String pendiente, evento;
        int muertaTicks;
        Mob enemigo;
        String tarea;                      // null | madera
        BlockPos objetivo;
        float progreso;
        Vec3 ultimaPos;
        final Set<BlockPos> ignorados = new HashSet<>();
    }

    private static final int META_TRONCOS = 16;

    public static void init() {
        config = MiaConfig.load();
        memory = MiaMemory.load();
        ServerLifecycleEvents.SERVER_STARTED.register(s -> server = s);
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            for (Companion c : COMPANIONS.values()) quitar(s, c);
            COMPANIONS.clear();
        });
        ServerTickEvents.END_SERVER_TICK.register(MiaManager::alTick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, s) -> {
            Companion c = COMPANIONS.remove(handler.getPlayer().getUUID());
            if (c != null) s.execute(() -> quitar(s, c));
        });
        ServerMessageEvents.CHAT_MESSAGE.register((msg, sender, params) ->
            alChat(sender, msg.decoratedContent().getString()));
    }

    // ---------- ciclo de vida ----------

    private static MiaPlayer aparecer(MinecraftServer srv, ServerPlayer owner) {
        String nombre = "Mia";
        GameProfile perfil = new GameProfile(
            UUID.nameUUIDFromBytes(("Mia:" + owner.getUUID()).getBytes(StandardCharsets.UTF_8)), nombre);
        ServerLevel nivel = (ServerLevel) owner.level();
        MiaPlayer mia = new MiaPlayer(srv, nivel, perfil, ClientInformation.createDefault());
        mia.setPos(owner.getX(), owner.getY(), owner.getZ());
        srv.getPlayerList().placeNewPlayer(new MiaConnection(), mia,
            new CommonListenerCookie(perfil, 0, mia.clientInformation(), false));
        mia.setGameMode(GameType.SURVIVAL);
        mia.teleportTo(nivel, owner.getX() + 1, owner.getY(), owner.getZ(), Set.of(), owner.getYRot(), 0.0F, false);
        return mia;
    }

    private static void quitar(MinecraftServer srv, Companion c) {
        if (c.mia == null || c.mia.isRemoved()) return;
        try {
            srv.getPlayerList().remove(c.mia);
        } catch (Exception e) {
            MiaMod.LOGGER.warn("No pude retirar a Mía", e);
        }
    }

    private static void reaparecer(MinecraftServer srv, ServerPlayer owner, Companion c) {
        c.mia.revivir();
        c.mia.setPos(owner.position());
        quitar(srv, c);
        c.mia = aparecer(srv, owner);
        c.tarea = null;
        c.objetivo = null;
        c.evento = "acabas de morir y has reaparecido junto al jugador, sin tus cosas";
        c.ultimoPensar = 0; // piensa pronto
    }

    // ---------- tick ----------

    private static void alTick(MinecraftServer srv) {
        long ahora = srv.getTickCount();
        for (ServerPlayer owner : new ArrayList<>(srv.getPlayerList().getPlayers())) {
            if (owner instanceof MiaPlayer) continue;
            Companion c = COMPANIONS.get(owner.getUUID());
            if (c == null) {
                if (owner.tickCount < 60) continue;
                c = new Companion();
                c.ultimoPensar = ahora;
                COMPANIONS.put(owner.getUUID(), c);
                try {
                    c.mia = aparecer(srv, owner);
                    decir(owner, "¡Hola! Soy Mía. Háblame escribiendo \"ia hola\" en el chat.");
                } catch (Exception e) {
                    MiaMod.LOGGER.error("No pude crear a Mía", e);
                }
                continue;
            }
            if (c.mia == null) continue;
            try {
                turno(srv, owner, c, ahora);
            } catch (Exception e) {
                MiaMod.LOGGER.warn("Mía (turno)", e);
            }
        }
    }

    private static void turno(MinecraftServer srv, ServerPlayer owner, Companion c, long ahora) {
        MiaPlayer mia = c.mia;
        if (mia.isRemoved()) {
            COMPANIONS.remove(owner.getUUID());
            return;
        }
        if (mia.isDeadOrDying()) {
            if (++c.muertaTicks == 60) reaparecer(srv, owner, c);
            return;
        }
        c.muertaTicks = 0;
        mia.parar();
        if (ahora % 100 == 0) mia.getFoodData().setFoodLevel(20); // provisional: aún no sabe comer

        if (!combatir(c, mia, ahora)) {
            if (c.tarea != null) hacerTarea(c, mia, owner, ahora);
            else comportamiento(c, mia, owner, ahora);
        }

        if (config.pensarCadaSegundos > 0 && !c.ocupada && !config.clave.isBlank()
            && (ahora - c.ultimoPensar > config.pensarCadaSegundos * 20L)) {
            pensar(c, owner, null);
        }
    }

    /** Reflejo: pelea contra monstruos cercanos. */
    private static boolean combatir(Companion c, MiaPlayer mia, long ahora) {
        Mob foe = c.enemigo;
        if (foe == null || !foe.isAlive() || foe.level() != mia.level() || mia.distanceTo(foe) > 8 || ahora % 5 == 0) {
            foe = buscarEnemigo(mia, 6.0);
            c.enemigo = foe;
        }
        if (foe == null) return false;
        mia.lookAt(EntityAnchorArgument.Anchor.EYES, foe.getEyePosition());
        double d = mia.distanceTo(foe);
        if (d > 2.6) mia.caminarHacia(foe.position(), true);
        if (d <= 3.0 && mia.getAttackStrengthScale(0.5F) >= 1.0F) {
            mia.attack(foe);
        }
        return true;
    }

    private static Mob buscarEnemigo(MiaPlayer mia, double radio) {
        List<Mob> lista = mia.level().getEntitiesOfClass(Mob.class, mia.getBoundingBox().inflate(radio),
            m -> m instanceof Enemy && m.isAlive());
        return lista.stream().min(Comparator.comparingDouble(m -> m.distanceToSqr(mia))).orElse(null);
    }

    private static void comportamiento(Companion c, MiaPlayer mia, ServerPlayer owner, long ahora) {
        Vec3 o = owner.position();
        boolean mismoNivel = owner.level() == mia.level();
        if (!mismoNivel || mia.distanceTo(owner) > 40) {
            mia.teleportTo((ServerLevel) owner.level(), o.x, o.y, o.z, Set.of(), mia.getYRot(), mia.getXRot(), false);
            return;
        }
        double d = Math.hypot(o.x - mia.getX(), o.z - mia.getZ());
        switch (c.modo) {
            case "follow" -> {
                if (d > 4) mia.caminarHacia(o, d > 9 || owner.isSprinting());
                else mia.lookAt(EntityAnchorArgument.Anchor.EYES, owner.getEyePosition());
            }
            case "free" -> {
                if (c.destino == null || ahora >= c.siguienteVuelta) {
                    ThreadLocalRandom r = ThreadLocalRandom.current();
                    double ang = r.nextDouble() * Math.PI * 2, rad = 3 + r.nextDouble() * 9;
                    c.destino = o.add(Math.cos(ang) * rad, 0, Math.sin(ang) * rad);
                    c.siguienteVuelta = ahora + 100 + r.nextInt(100);
                }
                if (Math.hypot(c.destino.x - mia.getX(), c.destino.z - mia.getZ()) > 1.5) mia.caminarHacia(c.destino, false);
            }
            default -> { // stay
                if (d < 10) mia.lookAt(EntityAnchorArgument.Anchor.EYES, owner.getEyePosition());
            }
        }
    }

    // ---------- tareas: talar ----------

    private static void hacerTarea(Companion c, MiaPlayer mia, ServerPlayer owner, long ahora) {
        if ("madera".equals(c.tarea)) talar(c, mia, owner, ahora);
        else c.tarea = null;
    }

    private static void talar(Companion c, MiaPlayer mia, ServerPlayer owner, long ahora) {
        if (owner.level() != mia.level()) { // cambió de dimensión: deja la tarea y vuelve con el jugador
            c.tarea = null;
            return;
        }
        ServerLevel nivel = (ServerLevel) mia.level();
        if (troncos(mia) >= META_TRONCOS) {
            terminarTarea(c, "ya llevas " + META_TRONCOS + " troncos: terminaste de talar");
            return;
        }
        if (c.objetivo != null && !nivel.getBlockState(c.objetivo).is(BlockTags.LOGS)) {
            c.objetivo = null;
            c.progreso = 0;
        }
        if (c.objetivo == null) {
            c.objetivo = buscarTronco(nivel, mia, c.ignorados);
            c.progreso = 0;
            c.ultimaPos = null;
            if (c.objetivo == null) {
                terminarTarea(c, "no hay más árboles a la vista");
                return;
            }
        }
        BlockPos pos = c.objetivo;
        Vec3 centro = Vec3.atCenterOf(pos);
        if (mia.getEyePosition().distanceTo(centro) > 4.0) {
            double h = Math.hypot(centro.x - mia.getX(), centro.z - mia.getZ());
            if (h < 1.6) { // está justo al lado pero no llega (muy alto): prueba con otro tronco
                c.ignorados.add(pos);
                c.objetivo = null;
                return;
            }
            mia.caminarHacia(centro, false);
            if (ahora % 40 == 0) {
                if (c.ultimaPos != null && c.ultimaPos.distanceTo(mia.position()) < 0.5) desatascar(c, mia, nivel, pos);
                c.ultimaPos = mia.position();
            }
        } else {
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, centro);
            BlockState estado = nivel.getBlockState(pos);
            c.progreso += estado.getDestroyProgress(mia, nivel, pos);
            if (c.progreso >= 1.0F) {
                mia.gameMode.destroyBlock(pos);
                c.objetivo = null;
                c.progreso = 0;
            }
        }
    }

    /** Si no avanza: rompe las hojas que le estorban; si no son hojas, descarta ese tronco. */
    private static void desatascar(Companion c, MiaPlayer mia, ServerLevel nivel, BlockPos objetivo) {
        Vec3 dir = mia.getLookAngle();
        for (int dy = 0; dy <= 1; dy++) {
            BlockPos p = BlockPos.containing(mia.getX() + dir.x * 0.9, mia.getY() + dy, mia.getZ() + dir.z * 0.9);
            if (nivel.getBlockState(p).is(BlockTags.LEAVES)) {
                mia.gameMode.destroyBlock(p);
                return;
            }
        }
        c.ignorados.add(objetivo);
        c.objetivo = null;
    }

    private static BlockPos buscarTronco(ServerLevel nivel, MiaPlayer mia, Set<BlockPos> ignorados) {
        BlockPos base = mia.blockPosition();
        BlockPos mejor = null;
        double mejorD = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-20, -4, -20), base.offset(20, 8, 20))) {
            if (!nivel.getBlockState(p).is(BlockTags.LOGS)) continue;
            if (ignorados.contains(p)) continue;
            double d = p.distSqr(base);
            if (d < mejorD) {
                mejorD = d;
                mejor = p.immutable();
            }
        }
        return mejor;
    }

    private static int troncos(MiaPlayer mia) {
        int n = 0;
        var inv = mia.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(ItemTags.LOGS)) n += s.getCount();
        }
        return n;
    }

    private static void terminarTarea(Companion c, String texto) {
        c.tarea = null;
        c.objetivo = null;
        c.modo = "follow";
        c.evento = texto;
        c.ultimoPensar = 0; // piensa pronto para comentarlo
    }

    // ---------- chat e IA ----------

    private static void alChat(ServerPlayer sender, String texto) {
        Matcher m = TRIGGER.matcher(texto.trim());
        if (!m.matches()) return;
        Companion c = COMPANIONS.get(sender.getUUID());
        if (c == null || c.mia == null) {
            decir(sender, "Todavía estoy llegando, dame un momento.");
            return;
        }
        String mensaje = m.group(1).isBlank() ? "hola" : m.group(1).trim();
        if (normalizar(mensaje).startsWith("nueva")) memory.reset(sender.getUUID());
        pensar(c, sender, mensaje);
    }

    private static void pensar(Companion c, ServerPlayer owner, String mensaje) {
        if (config.clave.isBlank()) {
            if (mensaje != null) decir(owner, "Me falta la clave de la API: ponla en config/mia.json y reinicia.");
            return;
        }
        if (c.ocupada) {
            if (mensaje != null) c.pendiente = mensaje;
            return;
        }
        c.ocupada = true;
        c.ultimoPensar = server.getTickCount();
        MiaMemory.Data mem = memory.of(owner.getUUID());
        String prompt = estado(c, owner, mem, mensaje);
        c.evento = null;

        MiaAi.ask(config, prompt).whenComplete((r, err) -> server.execute(() -> {
            c.ocupada = false;
            if (err != null) {
                MiaMod.LOGGER.warn("Mía (IA): {}", err.toString());
                c.ultimoPensar = server.getTickCount() + 400;
                if (mensaje != null) decir(owner, "(No puedo pensar ahora: " + recortar(String.valueOf(err.getMessage()), 140) + ")");
            } else {
                aplicar(c, owner, mem, mensaje, r);
            }
            if (c.pendiente != null) {
                String p = c.pendiente;
                c.pendiente = null;
                pensar(c, owner, p);
            }
        }));
    }

    private static String estado(Companion c, ServerPlayer owner, MiaMemory.Data mem, String mensaje) {
        MiaPlayer mia = c.mia;
        var dim = mia.level().dimension();
        String donde = dim == Level.OVERWORLD ? "el Overworld" : dim == Level.NETHER ? "el Nether" : "el End";
        String lejos = owner.level() == mia.level() ? Math.round(mia.distanceTo(owner)) + " bloques" : "otra dimensión";
        return "Estado: vida=" + Math.round(mia.getHealth()) + "/20, ESTÁS EN " + donde + ", modo=" + c.modo + ", tarea=" + (c.tarea == null ? "ninguna" : c.tarea) + ", troncos=" + troncos(mia)
            + ", mochila=" + inventario(mia) + ", a tu alrededor: " + criaturas(mia) + ", jugador a " + lejos + ".\n"
            + "Tu objetivo: " + (mem.objetivo.isBlank() ? "aún ninguno" : mem.objetivo) + "\n"
            + "Recuerdas: " + (mem.notas.isEmpty() ? "nada" : String.join("; ", mem.notas)) + "\n"
            + "Charla reciente: " + String.join(" / ", mem.charla) + "\n"
            + (c.evento != null ? "Acaba de pasar: " + c.evento + "\n" : "")
            + (mensaje != null ? "El jugador te dice: " + mensaje
                : "Nadie te habló. Decide tú; habla solo si tienes algo nuevo que decir.");
    }

    private static void aplicar(Companion c, ServerPlayer owner, MiaMemory.Data mem, String mensaje, JsonObject r) {
        MiaMod.LOGGER.info("Mía (IA) respondió: {}", r);
        if (mensaje != null) mem.addCharla("Él: " + mensaje);
        String decir = campo(r, "decir"), accion = campo(r, "accion"),
            objetivo = campo(r, "objetivo"), recordar = campo(r, "recordar");
        if (!decir.isBlank()) {
            mem.addCharla("Tú: " + decir);
            decir(owner, recortar(decir, 300));
        }
        if (!objetivo.isBlank()) mem.objetivo = recortar(objetivo, 200);
        if (!recordar.isBlank()) mem.addNota(recortar(recordar, 150));
        memory.save();
        if (c.mia != null && !accion.isBlank()) ordenar(c, owner, normalizar(accion), mensaje != null);
    }

    private static void ordenar(Companion c, ServerPlayer owner, String accion, boolean delJugador) {
        long ahora = server.getTickCount();
        boolean bloqueada = !delJugador && ahora < c.bloqueoHasta; // tras una orden suya, 3 minutos de respeto
        if (!delJugador && c.tarea != null && !accion.equals("inventario")) return; // no interrumpe lo que está haciendo
        switch (accion) {
            case "madera" -> {
                if (bloqueada) return;
                c.tarea = "madera";
                c.objetivo = null;
                c.progreso = 0;
                c.ignorados.clear();
                if (delJugador) c.bloqueoHasta = 0;
            }
            case "sigue" -> {
                if (bloqueada) return;
                c.tarea = null;
                c.modo = "follow";
                if (delJugador) c.bloqueoHasta = ahora + 3600;
            }
            case "quedate" -> {
                if (bloqueada) return;
                c.tarea = null;
                c.modo = "stay";
                if (delJugador) c.bloqueoHasta = ahora + 3600;
            }
            case "libre" -> {
                if (bloqueada) return;
                c.tarea = null;
                c.modo = "free";
                c.destino = null;
                if (delJugador) c.bloqueoHasta = 0;
            }
            case "inventario" -> decir(owner, "Mochila: " + inventario(c.mia));
            default -> { /* "nada" u otra cosa: sigue como está */ }
        }
    }

    // ---------- utilidades ----------

    private static String inventario(MiaPlayer mia) {
        StringBuilder sb = new StringBuilder();
        var inv = mia.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(s.getCount()).append(' ').append(s.getHoverName().getString());
        }
        return sb.length() == 0 ? "vacía" : sb.toString();
    }

    private static String criaturas(MiaPlayer mia) {
        Map<String, Integer> cuenta = new TreeMap<>();
        for (Mob m : mia.level().getEntitiesOfClass(Mob.class, mia.getBoundingBox().inflate(16))) {
            cuenta.merge(m.getType().getDescription().getString() + (m instanceof Enemy ? " (hostil)" : ""), 1, Integer::sum);
        }
        if (cuenta.isEmpty()) return "nada especial";
        List<String> partes = new ArrayList<>();
        cuenta.forEach((k, v) -> partes.add(v + " " + k));
        return String.join(", ", partes.subList(0, Math.min(6, partes.size())));
    }

    private static void decir(ServerPlayer owner, String texto) {
        owner.sendSystemMessage(Component.literal("<Mía> ").withStyle(ChatFormatting.LIGHT_PURPLE)
            .append(Component.literal(texto)));
    }

    private static String campo(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    private static String recortar(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String normalizar(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).trim();
    }
}
