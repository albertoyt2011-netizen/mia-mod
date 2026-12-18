package com.mia;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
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
import java.util.function.Predicate;
import java.util.function.Supplier;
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
    /** Mientras es true se tapan los mensajes "Mia se unió al juego" del servidor. */
    private static boolean silencio = false;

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
        final Set<String> faltan = new java.util.LinkedHashSet<>(); // materiales que no tenía
        String faltaAviso;
        BlockPos casaMeta;                 // dónde ponerse dentro de su casa
        long retoHasta;                    // esperando que confirmes el PvP
        boolean aMuerte;
        Entity blanco;                     // a quién apunta con el arco
        BlockPos estorbo;                  // bloque que está quitando para abrirse paso
        String tarea;                      // null | madera
        BlockPos objetivo;
        float progreso;
        BlockPos grieta;
        long ultimoPico;
        // construcción
        java.util.ArrayDeque<MiaObras.Bloque> obra;
        net.minecraft.core.Direction obraFrente;
        int obraFallos;
        long obraIntento;
        BlockPos rutaIni;
        List<String> registro;              // dónde anota los bloques que pone
        List<String> derribo;
        boolean pvp;
        long pvpDesde;
        int golpes, fallidos;
        long vientoHasta, vientoEn;
        double vientoY;
        long peligroHasta;
        long manoIaHasta; // la IA eligió la secundaria: el reflejo no la pisa
        int intentosArbol;
        final Set<BlockPos> ignorados = new HashSet<>();
        // navegación
        List<BlockPos> ruta;
        int rutaIdx;
        long rutaTick;
        BlockPos rutaMeta;
        Vec3 ultPos;
        int atasco;
        int rutaSalto = -1; // índice del punto al que llegó cortando camino
        // vida de jugador (MiaVida): cazar y amortiguar caídas con agua
        Mob presa;
        long cazaIni;
        int cazaSin;
        BlockPos aguaPos;
        long aguaTick;
        long huyeIni, huyeUlt, sinHuir; // huir de un combate perdido
        long mirarProx, mirarHasta;     // mirar alrededor
        float mirarYaw, mirarPitch;
        boolean llovia, vidaBajaAv;     // eventos que comenta
        int rarosPrev = -1;
        // explorar y recoger
        BlockPos exploraMeta;
        long exploraHasta;
        int exploraIntentos;
        double exploraAng = Double.NaN;    // rumbo de exploración: se mantiene entre tramos y tareas
        long recogerHasta;
        // buscar materias primas (MiaRecursos)
        MiaRecursos.Fuente fuente;          // qué bloque busca y cuánto
        Item falta;                         // objeto para el que busca materiales
        int meta;                           // cuántos tiene que juntar en total
        BlockPos veta;                      // bloque que está picando
        long buscaIni;
        final Map<Item, Integer> viajes = new HashMap<>();
        final Set<Item> imposibles = new HashSet<>();
        Item encargo;                       // objeto que le pidieron fabricar
        int cantidad = 1;
        // minar y trabajar sola
        String minaQue = "todo";            // piedra | mena | madera | tierra | id de bloque | todo
        int minaCupo, minados;
        long minaIni, autoEsperaHasta;
        int autoFallos;
        // subir y no cavar de más (MiaSubir)
        int anclaY = MiaSubir.NADA, subirY = MiaSubir.NADA;
        long subirIni, pilarIni;
        boolean subirAndando;
        BlockPos pilar;
        net.minecraft.core.Direction escalera = net.minecraft.core.Direction.NORTH;
        // dormir, botín, túnel de diamantes y Nether
        final MiaCama.Estado cama = new MiaCama.Estado();
        MiaBotin.Estado botin;
        MiaTunel.Estado tunel;
        MiaNether.Estado nether;
        MiaJuego.Estado juego;              // campaña: pasarse el juego (Nether, End, dragón)
        long tunelProx;                     // hasta cuándo no repite el túnel sola
    }

    private static final int META_TRONCOS = 16;
    static final int EN_CAMINO = 0, LLEGO = 1, SIN_RUTA = -1;

    // equipo, de mejor a peor
    private static final Item[] CASCOS = {Items.NETHERITE_HELMET, Items.DIAMOND_HELMET, Items.IRON_HELMET,
        Items.CHAINMAIL_HELMET, Items.GOLDEN_HELMET, Items.TURTLE_HELMET, Items.LEATHER_HELMET};
    private static final Item[] PETOS = {Items.NETHERITE_CHESTPLATE, Items.DIAMOND_CHESTPLATE, Items.IRON_CHESTPLATE,
        Items.CHAINMAIL_CHESTPLATE, Items.GOLDEN_CHESTPLATE, Items.LEATHER_CHESTPLATE};
    private static final Item[] PANTALONES = {Items.NETHERITE_LEGGINGS, Items.DIAMOND_LEGGINGS, Items.IRON_LEGGINGS,
        Items.CHAINMAIL_LEGGINGS, Items.GOLDEN_LEGGINGS, Items.LEATHER_LEGGINGS};
    private static final Item[] BOTAS = {Items.NETHERITE_BOOTS, Items.DIAMOND_BOOTS, Items.IRON_BOOTS,
        Items.CHAINMAIL_BOOTS, Items.GOLDEN_BOOTS, Items.LEATHER_BOOTS};
    private static final EquipmentSlot[] PIEZAS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final Item[][] ARMADURA = {CASCOS, PETOS, PANTALONES, BOTAS};
    static final Item[] ARMAS = {Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD, Items.STONE_SWORD,
        Items.GOLDEN_SWORD, Items.WOODEN_SWORD, Items.NETHERITE_AXE, Items.DIAMOND_AXE, Items.IRON_AXE,
        Items.STONE_AXE, Items.GOLDEN_AXE, Items.WOODEN_AXE};
    private static final Item[] HACHAS = {Items.NETHERITE_AXE, Items.DIAMOND_AXE, Items.IRON_AXE, Items.STONE_AXE,
        Items.GOLDEN_AXE, Items.WOODEN_AXE};

    public static void init() {
        config = MiaConfig.load();
        memory = MiaMemory.load();
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            // la memoria es de cada mundo: un mundo nuevo empieza sin base, sin lugares y con Mía presentándose
            memory = MiaMemory.load(s.getWorldPath(LevelResource.ROOT));
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            for (Companion c : COMPANIONS.values()) quitar(s, c);
            COMPANIONS.clear();
        });
        ServerTickEvents.END_SERVER_TICK.register(MiaManager::alTick);
        // justo antes de recibir daño: si el golpe puede matarla, saca el tótem al instante
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entidad, fuente, cantidad) -> {
            if (entidad instanceof MiaPlayer m) antesDelGolpe(m, cantidad);
            return true;
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, s) -> {
            Companion c = COMPANIONS.remove(handler.getPlayer().getUUID());
            if (c != null) s.execute(() -> quitar(s, c));
        });
        ServerMessageEvents.CHAT_MESSAGE.register((msg, sender, params) ->
            alChat(sender, msg.decoratedContent().getString()));
        // sin avisos de "Mia se unió al juego" cada vez que aparece o reaparece
        ServerMessageEvents.ALLOW_GAME_MESSAGE.register((s, mensaje, overlay) -> !silencio);
        // clic derecho sobre Mía: abre su interfaz
        UseEntityCallback.EVENT.register((jugador, mundo, mano, entidad, golpe) -> {
            if (mano == InteractionHand.MAIN_HAND && entidad instanceof MiaPlayer m && jugador instanceof ServerPlayer sp) {
                abrirInterfaz(sp, m);
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });
    }

    // ---------- ciclo de vida ----------

    private static MiaPlayer aparecer(MinecraftServer srv, ServerPlayer owner) {
        String nombre = "Mia";
        GameProfile perfil = new GameProfile(
            UUID.nameUUIDFromBytes(("Mia:" + owner.getUUID()).getBytes(StandardCharsets.UTF_8)), nombre);
        ServerLevel nivel = (ServerLevel) owner.level();
        // todas las capas de la skin visibles (gorro, chaqueta, mangas): sin cliente vienen apagadas
        ClientInformation base = ClientInformation.createDefault();
        ClientInformation info = new ClientInformation(base.language(), base.viewDistance(), base.chatVisibility(),
            base.chatColors(), 127, base.mainHand(), base.textFilteringEnabled(), base.allowsListing(),
            base.particleStatus());
        MiaPlayer mia = new MiaPlayer(srv, nivel, perfil, info);
        mia.setPos(owner.getX(), owner.getY(), owner.getZ());
        silencio = true;
        try {
            srv.getPlayerList().placeNewPlayer(new MiaConnection(), mia,
                new CommonListenerCookie(perfil, 0, mia.clientInformation(), false));
        } finally {
            silencio = false;
        }
        boolean habiaDatos = cargarDatos(srv, mia); // sin esto aparece vacía y al salir se guarda encima, vacía
        if (mia.isDeadOrDying()) restablecer(mia); // saliste del mundo mientras estaba muerta
        mia.setGameMode(GameType.SURVIVAL);
        mia.teleportTo(nivel, owner.getX() + 1, owner.getY(), owner.getZ(), Set.of(), owner.getYRot(), 0.0F, false);
        MiaMod.LOGGER.info("Mía al entrar: datos guardados {} | mochila: {}", habiaDatos, inventario(mia));
        return mia;
    }

    /** Carga lo que se guardó de Mía: mochila, armadura, vida, hambre... */
    private static boolean cargarDatos(MinecraftServer srv, MiaPlayer mia) {
        try (ProblemReporter.ScopedCollector errores = new ProblemReporter.ScopedCollector(mia.problemPath(), MiaMod.LOGGER)) {
            var datos = srv.getPlayerList().loadPlayerData(mia.nameAndId())
                .map(tag -> TagValueInput.create(errores, mia.registryAccess(), tag));
            datos.ifPresent(mia::load);
            return datos.isPresent();
        }
    }

    /** Quita los restos de la muerte que quedan guardados. */
    private static void restablecer(MiaPlayer mia) {
        mia.setHealth(mia.getMaxHealth());
        mia.deathTime = 0;
        mia.removeAllEffects();
        mia.clearFire();
        mia.setAirSupply(mia.getMaxAirSupply());
        mia.fallDistance = 0;
        mia.getFoodData().setFoodLevel(20);
    }

    private static void quitar(MinecraftServer srv, Companion c) {
        // una Mía muerta ya no está en el mundo, pero sigue en la lista de jugadores
        if (c.mia == null || !srv.getPlayerList().getPlayers().contains(c.mia)) return;
        MiaMod.LOGGER.info("Mía al salir: {} | mochila: {}", c.mia.getUUID(), inventario(c.mia));
        silencio = true;
        try {
            srv.getPlayerList().remove(c.mia);
        } catch (Exception e) {
            MiaMod.LOGGER.warn("No pude retirar a Mía", e);
        } finally {
            silencio = false;
        }
    }

    private static void reaparecer(MinecraftServer srv, ServerPlayer owner, Companion c) {
        MiaMemory.Data mem = memory.of(owner.getUUID());
        boolean murioYendoPorCosas = "botin".equals(c.tarea);
        MiaObras.soltar(c);
        c.obra = null;
        c.derribo = null;
        if (c.pvp) decir(owner, "Me has ganado. Se acabó la pelea.");
        c.pvp = false;
        c.mia.revivir();
        c.mia.setPos(owner.position());
        quitar(srv, c);
        c.mia = aparecer(srv, owner);
        restablecer(c.mia);
        c.muertaTicks = 0;
        c.tarea = null;
        c.objetivo = null;
        c.enemigo = null;
        c.encargo = null;
        c.veta = null;
        c.estorbo = null;
        c.botin = null;
        c.tunel = null;
        c.nether = null;
        MiaSubir.olvidar(c);
        limpiarRuta(c);
        c.evento = "acabas de morir (ya van " + mem.muertes + " veces) y has reaparecido junto al jugador"
            + (c.mia.getInventory().isEmpty() ? ", sin tus cosas. " : ", con tus cosas. ")
            + "Ya os conocéis: no te presentes ni saludes de nuevo.";
        c.evento += MiaCama.alReaparecer(c, mem); // si tiene cama, reaparece en ella
        c.ultimoPensar = srv.getTickCount() - config.pensarCadaSegundos * 20L + 100; // piensa en unos 5 segundos
        if (murioYendoPorCosas) {
            decir(owner, "Otra vez... esta vez no insisto con mis cosas.");
            mem.lugarMuerte = "";
        } else if (c.mia.getInventory().isEmpty()) {
            MiaBotin.iniciar(c, owner, mem, srv.getTickCount(), false);
        }
        memory.save();
    }

    private static void anotarMuerte(ServerPlayer owner, Companion c) {
        MiaMemory.Data mem = memory.of(owner.getUUID());
        mem.muertes++;
        mem.addSuceso("moriste en " + sitio(c.mia));
        mem.lugarMuerte = MiaLugar.guardar((ServerLevel) c.mia.level(), c.mia.blockPosition());
        memory.save();
        decir(owner, "¡Me han matado! Estaba en " + sitio(c.mia) + ". Ahora vuelvo.");
    }

    // ---------- interfaz (clic derecho) ----------

    private static void abrirInterfaz(ServerPlayer jugador, MiaPlayer mia) {
        Companion duena = null;
        for (Companion x : COMPANIONS.values()) if (x.mia == mia) duena = x;
        final Companion c = duena;
        Supplier<String> queHace = () -> c == null ? "—" : quehace(c);
        jugador.openMenu(new SimpleMenuProvider((id, inv, p) -> new MiaMenu(id, inv, mia, queHace), Component.literal("Mia")));
    }

    private static String quehace(Companion c) {
        if (c.pvp) return "peleando contigo";
        if (c.subirY != MiaSubir.NADA) return "saliendo de un hoyo";
        if ("dormir".equals(c.tarea)) return c.mia.isSleeping() ? "durmiendo" : "yendo a su cama";
        if ("tunel".equals(c.tarea)) return "minando en túnel";
        if ("botin".equals(c.tarea)) return "recuperando sus cosas";
        if (c.nether != null) return "preparando el portal al Nether";
        if (c.juego != null) return "pasándose el juego (" + c.juego.fase + ")";
        if ("derribar".equals(c.tarea)) return "derribando";
        if ("minar".equals(c.tarea)) return "minando bloques";
        if ("ir_base".equals(c.tarea)) return "yendo a su base";
        if ("madera".equals(c.tarea)) return "talando árboles";
        if ("cazar".equals(c.tarea)) return "cazando para comer";
        if ("buscar".equals(c.tarea)) return "buscando materiales";
        if ("construir".equals(c.tarea) && c.obra != null) return "construyendo (faltan " + c.obra.size() + ")";
        return switch (c.modo) {
            case "stay" -> "esperando aquí";
            case "free" -> "paseando a su aire";
            default -> "siguiéndote";
        };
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
                    MiaMemory.Data mem = memory.of(owner.getUUID());
                    if (!mem.presentada) {
                        mem.presentada = true;
                        memory.save();
                        decir(owner, "¡Hola! Soy Mía. Háblame escribiendo \"ia hola\" en el chat, o haz clic derecho sobre mí.");
                    }
                } catch (Exception e) {
                    MiaMod.LOGGER.error("No pude crear a Mía", e);
                }
                continue;
            }
            if (c.mia == null) continue;
            try {
                turno(srv, owner, c, ahora);
                if (!c.mia.noMirarEndermans()) enderezarMirada(c, owner);
            } catch (Exception e) {
                MiaMod.LOGGER.warn("Mía (turno)", e);
            }
        }
    }

    private static void turno(MinecraftServer srv, ServerPlayer owner, Companion c, long ahora) {
        MiaPlayer mia = c.mia;
        // la muerte se mira antes que isRemoved(): el juego retira el cuerpo a los 20 ticks
        if (mia.isDeadOrDying()) {
            if (++c.muertaTicks == 1) anotarMuerte(owner, c);
            if (c.muertaTicks >= 60) reaparecer(srv, owner, c);
            return;
        }
        if (mia.isRemoved()) {
            quitar(srv, c);
            COMPANIONS.remove(owner.getUUID());
            return;
        }
        c.muertaTicks = 0;
        mia.parar();
        if (c.faltaAviso != null) {
            decir(owner, "Oye, " + c.faltaAviso.replace("has construido", "he construido").replace("pudiste", "pude")
                .replace("te faltaron", "me faltaron") + ".");
            c.faltaAviso = null;
        }
        // si no tiene nada que comer, no se deja morir de hambre del todo
        if (ahora % 100 == 0 && mia.getFoodData().getFoodLevel() < 6 && !tieneComida(mia)) mia.getFoodData().setFoodLevel(6);

        if (c.pvp) {
            MiaExtra.pvp(c, owner, ahora);
        } else if (MiaArco.disparar(c, mia, owner, ahora)) {
            // apuntando con el arco
        } else if (combatir(c, mia, owner, ahora)) { // defenderse va antes que todo
            // el escudo y la comida los gestiona combatir()
        } else if (owner.containerMenu instanceof MiaMenu) { // el jugador mira su interfaz: se queda quieta y lo mira
            if (mia.isUsingItem() && mia.getUseItem().is(Items.SHIELD)) mia.stopUsingItem();
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, owner.getEyePosition());
        } else {
            if (mia.isUsingItem() && mia.getUseItem().is(Items.SHIELD)) mia.stopUsingItem(); // baja el escudo
            if (ahora % 20 == 0) cuidarse(c, mia);
            if (ahora % 5 == 0) MiaObras.manoSecundaria(c, mia);
            if (ahora % 40 == 0 && c.tarea == null) MiaObras.iluminar(c, mia);
            MiaVida.reflejos(c, mia, ahora);
            if (!mia.isUsingItem()) { // mientras come se queda quieta
                MiaSubir.vigilar(c, owner, ahora);
                if (c.subirY != MiaSubir.NADA) MiaSubir.subir(c, owner, ahora);
                else if (c.tarea != null) hacerTarea(c, mia, owner, ahora);
                else if (!MiaCama.auto(c, mia, owner, memory.of(owner.getUUID()), ahora)
                    && !MiaNether.paso(c, mia, owner, memory.of(owner.getUUID()), ahora)
                    && !MiaJuego.paso(c, mia, owner, memory.of(owner.getUUID()), ahora)) comportamiento(c, mia, owner, ahora);
            }
        }

        if (c.grieta != null && c.ultimoPico != ahora) MiaObras.soltar(c); // dejó de picar: fuera grietas

        if (config.pensarCadaSegundos > 0 && !c.pvp && !c.ocupada && !config.clave.isBlank()
            && (ahora - c.ultimoPensar > config.pensarCadaSegundos * 20L)) {
            pensar(c, owner, null);
        }
    }

    /** Si nadie la está haciendo mirar a ningún sitio, no se queda con la cabeza agachada. */
    private static void enderezarMirada(Companion c, ServerPlayer owner) {
        MiaPlayer mia = c.mia;
        if (mia.isDeadOrDying() || c.pvp || c.enemigo != null || c.blanco != null || c.grieta != null || mia.isUsingItem()) return;
        if (c.tarea != null && !"madera".equals(c.tarea) && !"buscar".equals(c.tarea) && !"ir_base".equals(c.tarea)) return;
        if (Math.abs(mia.getXRot()) <= 25.0F) return;
        // mirando al jugador a propósito: lo hace cada tick, se deja
        double d = owner.level() == mia.level() ? Math.hypot(owner.getX() - mia.getX(), owner.getZ() - mia.getZ()) : 99;
        if (c.tarea == null && (("follow".equals(c.modo) && d <= 4) || ("stay".equals(c.modo) && d < 10))) return;
        mia.setXRot(0.0F);
    }

    // ---------- reflejos: equiparse y comer ----------

    /** Se pone la mejor armadura que lleve en la mochila y un escudo, y come si tiene hambre. */
    private static void cuidarse(Companion c, MiaPlayer mia) {
        equiparSola(mia);
        MiaObras.manoSecundaria(c, mia);
        if (c.enemigo == null && !mia.isUsingItem()) {
            int hambre = mia.getFoodData().getFoodLevel();
            boolean herida = mia.getHealth() < mia.getMaxHealth() - 2;
            // herida: come hasta llenarse del todo, que es lo que hace que se cure sola; muy mal: manzana dorada si no hay otra cosa
            if (herida && hambre < 20) {
                if (!comer(mia, null, false) && mia.getHealth() <= 8) comer(mia, null, true);
            } else if (hambre <= 14) comer(mia, null, false);
        }
    }

    static int rango(ItemStack s, Item[] lista) {
        if (s.isEmpty()) return 99;
        for (int i = 0; i < lista.length; i++) if (s.is(lista[i])) return i;
        return 99;
    }

    /** Lo usa la interfaz: ¿puede ir este objeto en esa pieza de armadura? */
    public static boolean cabeEn(EquipmentSlot pieza, ItemStack s) {
        for (int k = 0; k < PIEZAS.length; k++) {
            if (PIEZAS[k] == pieza) {
                return rango(s, ARMADURA[k]) < 99
                    || (pieza == EquipmentSlot.HEAD && s.is(Items.CARVED_PUMPKIN))
                    || (pieza == EquipmentSlot.CHEST && s.is(Items.ELYTRA));
            }
        }
        return true;
    }

    private static void equiparSola(MiaPlayer mia) {
        var inv = mia.getInventory();
        for (int k = 0; k < PIEZAS.length; k++) {
            int mejorR = rango(mia.getItemBySlot(PIEZAS[k]), ARMADURA[k]), mejorJ = -1;
            for (int j = 0; j < 36; j++) {
                int r = rango(inv.getItem(j), ARMADURA[k]);
                if (r < mejorR) {
                    mejorR = r;
                    mejorJ = j;
                }
            }
            if (mejorJ >= 0) ponerEnEquipo(mia, PIEZAS[k], mejorJ);
        }
    }

    static void equiparMano(MiaPlayer mia, Item[] lista) {
        var inv = mia.getInventory();
        int mejorR = rango(mia.getMainHandItem(), lista), mejorJ = -1;
        for (int j = 0; j < 36; j++) {
            int r = rango(inv.getItem(j), lista);
            if (r < mejorR) {
                mejorR = r;
                mejorJ = j;
            }
        }
        if (mejorJ >= 0) ponerEnEquipo(mia, EquipmentSlot.MAINHAND, mejorJ);
    }

    /** Intercambia lo que lleva en esa pieza con el objeto de la mochila (casilla j). */
    private static void ponerEnEquipo(MiaPlayer mia, EquipmentSlot pieza, int j) {
        var inv = mia.getInventory();
        ItemStack nuevo = inv.getItem(j);
        ItemStack viejo = mia.getItemBySlot(pieza);
        if (nuevo.isEmpty() || nuevo == viejo) return;
        mia.setItemSlot(pieza, nuevo.copy());
        inv.setItem(j, viejo.isEmpty() ? ItemStack.EMPTY : viejo.copy());
    }

    private static boolean malaComida(ItemStack s) {
        return s.is(Items.ROTTEN_FLESH) || s.is(Items.SPIDER_EYE) || s.is(Items.POISONOUS_POTATO)
            || s.is(Items.PUFFERFISH) || s.is(Items.CHORUS_FRUIT) || s.is(Items.CHICKEN)
            || s.is(Items.GOLDEN_APPLE) || s.is(Items.ENCHANTED_GOLDEN_APPLE);
    }

    private static boolean tieneComida(MiaPlayer mia) {
        var inv = mia.getInventory();
        for (int j = 0; j < 36; j++) {
            ItemStack s = inv.getItem(j);
            if (!s.isEmpty() && s.get(DataComponents.FOOD) != null && !malaComida(s)) return true;
        }
        return false;
    }

    /** Elige qué comer (el que le pidió Gemini, o el que mejor le viene) y empieza a comerlo. */
    private static boolean comer(MiaPlayer mia, String nombre) {
        return comer(mia, nombre, false);
    }

    private static boolean comer(MiaPlayer mia, String nombre, boolean urgente) {
        var inv = mia.getInventory();
        int hambre = 20 - mia.getFoodData().getFoodLevel();
        int mejorJ = -1;
        double mejorP = -1;
        for (int j = 0; j < 36; j++) {
            ItemStack s = inv.getItem(j);
            if (s.isEmpty()) continue;
            FoodProperties f = s.get(DataComponents.FOOD);
            if (f == null) continue;
            double p;
            if (nombre != null && !nombre.isBlank()) {
                if (!normalizar(s.getHoverName().getString()).contains(nombre)) continue;
                p = f.nutrition();
            } else {
                if (malaComida(s) && !(urgente && s.is(Items.GOLDEN_APPLE))) continue;
                p = f.nutrition() <= hambre + 2 ? 100 + f.nutrition() : 100 - f.nutrition();
            }
            if (p > mejorP) {
                mejorP = p;
                mejorJ = j;
            }
        }
        if (mejorJ < 0) return false;
        ponerEnEquipo(mia, EquipmentSlot.MAINHAND, mejorJ);
        mia.startUsingItem(InteractionHand.MAIN_HAND);
        return true;
    }

    /** Gemini pide ponerse o llevar en la mano algo concreto de la mochila. */
    private static boolean equiparNombre(MiaPlayer mia, String nombre) {
        if (nombre.contains("totem")) nombre = "totem";
        else if (nombre.contains("escudo")) nombre = "shield";
        else if (nombre.contains("espada")) nombre = "sword";
        var inv = mia.getInventory();
        for (int j = 0; j < 36; j++) {
            ItemStack s = inv.getItem(j);
            if (s.isEmpty() || !normalizar(s.getHoverName().getString()).contains(nombre)) continue;
            EquipmentSlot destino = EquipmentSlot.MAINHAND;
            if (s.is(Items.SHIELD) || s.is(Items.TOTEM_OF_UNDYING)) destino = EquipmentSlot.OFFHAND;
            else for (EquipmentSlot e : PIEZAS) if (cabeEn(e, s)) destino = e;
            ponerEnEquipo(mia, destino, j);
            return true;
        }
        return false;
    }

    // ---------- vista ----------

    private static boolean veMob(ServerLevel nivel, MiaPlayer mia, Mob m) {
        Vec3 ojos = mia.getEyePosition();
        return MiaRuta.ver(nivel, ojos, m.getEyePosition())
            || MiaRuta.ver(nivel, ojos, m.position().add(0, m.getBbHeight() / 2.0, 0));
    }

    // ---------- combate ----------

    private static void antesDelGolpe(MiaPlayer mia, float cantidad) {
        float vida = mia.getHealth() + mia.getAbsorptionAmount();
        // 'cantidad' es el daño antes de la armadura: mejor pecar de precavida
        if (cantidad < vida && vida - cantidad > 6) return;
        for (Companion c : COMPANIONS.values()) {
            if (c.mia == mia) c.peligroHasta = server.getTickCount() + 100;
        }
        if (mia.getMainHandItem().is(Items.TOTEM_OF_UNDYING) || mia.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return;
        int j = MiaObras.buscar(mia, Items.TOTEM_OF_UNDYING);
        if (j < 0) return;
        // si se está cubriendo con la secundaria no suelta el escudo: el tótem va a la otra mano
        boolean cubierta = mia.isUsingItem() && mia.getUsedItemHand() == InteractionHand.OFF_HAND;
        if (!cubierta && mia.isUsingItem()) mia.stopUsingItem();
        MiaObras.cambiar(mia, cubierta ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND, j);
    }

    /** Un proyectil que viene hacia ella (flecha, tridente, bola de fuego...). */
    private static Projectile proyectil(MiaPlayer mia) {
        ServerLevel nivel = (ServerLevel) mia.level();
        List<Projectile> l = nivel.getEntitiesOfClass(Projectile.class, mia.getBoundingBox().inflate(12),
            p -> p.isAlive() && p.getOwner() != mia && p.getDeltaMovement().lengthSqr() > 0.1
                && p.getDeltaMovement().normalize().dot(mia.getEyePosition().subtract(p.position()).normalize()) > 0.9);
        return l.stream().min(Comparator.comparingDouble(p -> p.distanceToSqr(mia))).orElse(null);
    }

    /** Un monstruo con arco, ballesta o tridente que la tiene a tiro. */
    private static Mob tirador(MiaPlayer mia) {
        ServerLevel nivel = (ServerLevel) mia.level();
        List<Mob> l = nivel.getEntitiesOfClass(Mob.class, mia.getBoundingBox().inflate(16), m -> {
            ItemStack arma = m.getMainHandItem();
            return m instanceof Enemy && m.isAlive()
                && (arma.is(Items.BOW) || arma.is(Items.CROSSBOW) || arma.is(Items.TRIDENT))
                && (m.getTarget() == mia || mia.distanceTo(m) < 10) && veMob(nivel, mia, m);
        });
        return l.stream().min(Comparator.comparingDouble(m -> m.distanceToSqr(mia))).orElse(null);
    }

    /** Mano con la que puede cubrirse, o null si no tiene escudo disponible. */
    private static InteractionHand manoEscudo(MiaPlayer mia, boolean peligro) {
        if (mia.getOffhandItem().is(Items.SHIELD)) return InteractionHand.OFF_HAND;
        if (mia.getMainHandItem().is(Items.SHIELD)) return InteractionHand.MAIN_HAND;
        int j = MiaObras.buscar(mia, Items.SHIELD);
        if (j < 0) return null;
        // la secundaria la ocupa un tótem: el escudo va a la principal
        boolean totem = mia.getOffhandItem().is(Items.TOTEM_OF_UNDYING); // el tótem no se quita
        if (totem && !peligro) return null; // sigue peleando con la espada
        if (totem && mia.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) return null;
        MiaObras.cambiar(mia, totem ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND, j);
        return totem ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
    }

    private static void cubrirse(MiaPlayer mia, boolean peligro) {
        if (mia.isUsingItem()) return;
        InteractionHand mano = manoEscudo(mia, peligro);
        if (mano != null && !mia.getCooldowns().isOnCooldown(mia.getItemInHand(mano))) mia.startUsingItem(mano);
    }

    /** Camina de espaldas sin dejar de mirar al enemigo, si hay suelo detrás. */
    private static void retroceder(MiaPlayer mia) {
        Vec3 mira = mia.getLookAngle();
        double largo = Math.hypot(mira.x, mira.z);
        if (largo < 0.01) return;
        BlockPos detras = BlockPos.containing(mia.getX() - mira.x / largo * 0.8, mia.getY() - 0.5,
            mia.getZ() - mira.z / largo * 0.8);
        if (mia.level().getBlockState(detras).getCollisionShape(mia.level(), detras).isEmpty()) return;
        mia.zza = -1.0F;
        mia.setSprinting(false);
        mia.setJumping(mia.horizontalCollision && mia.onGround());
    }

    private static int contarAmenazas(MiaPlayer mia, ServerPlayer owner, double radio) {
        return ((ServerLevel) mia.level()).getEntitiesOfClass(Mob.class, mia.getBoundingBox().inflate(radio),
            x -> amenaza(x, mia, owner)).size();
    }

    /** Se mueve de lado (cambia cada poco) si el suelo lateral es seguro, sin dejar de mirar al enemigo. */
    private static void esquivar(MiaPlayer mia, long ahora) {
        if (!mia.onGround()) return;
        float lado = ((ahora / 25) % 2 == 0) ? 1.0F : -1.0F;
        double rad = Math.toRadians(mia.getYRot());
        for (int i = 0; i < 2; i++, lado = -lado) {
            BlockPos p = BlockPos.containing(mia.getX() + Math.cos(rad) * 0.9 * lado, mia.getY(),
                mia.getZ() + Math.sin(rad) * 0.9 * lado);
            if (!mia.level().getBlockState(p).getCollisionShape(mia.level(), p).isEmpty()) continue; // pared
            if (MiaPuente.caida(mia.level(), p)) continue; // vacío o lava
            mia.xxa = 0.9F * lado;
            return;
        }
    }

    /** Huye del combate: come si ya se ha alejado, corre hacia el jugador o, si no puede, lejos del enemigo. */
    private static boolean huir(Companion c, MiaPlayer mia, ServerPlayer owner, Mob foe, long ahora) {
        if (ahora < c.sinHuir) return false;
        if (c.huyeIni == 0 || ahora - c.huyeUlt > 40) c.huyeIni = ahora;
        c.huyeUlt = ahora;
        if (ahora - c.huyeIni > 200) { // 10 s corriendo sin resultado: planta cara
            c.sinHuir = ahora + 300;
            c.huyeIni = 0;
            return false;
        }
        double d = mia.distanceTo(foe);
        if (d > 6 && !mia.isUsingItem() && comer(mia, null, true)) return true;
        if (owner.level() == mia.level() && mia.distanceTo(owner) > 4 && mia.distanceTo(owner) < 48) {
            BlockPos hint = owner.blockPosition();
            int r = navegar(c, mia, ahora, hint, p -> p.distSqr(hint) <= 9, true);
            return r != LLEGO;
        }
        if (owner.level() == mia.level() && mia.distanceTo(owner) <= 4) return false; // ya está con él: pelean juntos
        Vec3 fuera = mia.position().subtract(foe.position());
        fuera = new Vec3(fuera.x, 0, fuera.z);
        if (fuera.lengthSqr() < 0.01) return false;
        mia.caminarHacia(mia.position().add(fuera.normalize().scale(10)), true);
        return true;
    }

    /** Reflejo: se cubre de proyectiles y pelea contra monstruos que ve (o que tiene pegados). */
    private static boolean combatir(Companion c, MiaPlayer mia, ServerPlayer owner, long ahora) {
        Mob foe = c.enemigo;
        if (foe == null || !foe.isAlive() || foe.level() != mia.level() || mia.distanceTo(foe) > 16 || ahora % 5 == 0) {
            foe = buscarEnemigo(mia, owner, 6.0);
            if (foe == null) foe = tirador(mia);
            c.enemigo = foe;
        }
        Projectile flecha = proyectil(mia);
        if (foe == null && flecha == null) return false;
        boolean peligro = mia.getHealth() <= 6 || ahora < c.peligroHasta;
        double dFoe = foe == null ? 99.0 : mia.distanceTo(foe);
        // si está malherida y el enemigo aún está lejos, termina de comer
        boolean comiendoLejos = peligro && foe != null && dFoe > 5.0 && flecha == null
            && mia.isUsingItem() && !mia.getUseItem().is(Items.SHIELD);
        if (mia.isUsingItem() && !mia.getUseItem().is(Items.SHIELD) && !comiendoLejos) mia.stopUsingItem();
        if (comiendoLejos) {
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, foe.getEyePosition());
            return true;
        }
        if (ahora % 10 == 0) {
            if (!peligro && !mia.isUsingItem()) equiparMano(mia, ARMAS);
            MiaObras.manoSecundaria(c, mia);
        }
        if (flecha != null) { // primero parar el proyectil
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, flecha.position());
            cubrirse(mia, true);
            return true;
        }
        // si va a perder (poca vida sin tótem, o rodeada), huye hacia el jugador o lejos del enemigo
        boolean conTotem = mia.getOffhandItem().is(Items.TOTEM_OF_UNDYING) || mia.getMainHandItem().is(Items.TOTEM_OF_UNDYING)
            || MiaObras.buscar(mia, Items.TOTEM_OF_UNDYING) >= 0;
        boolean rodeada = contarAmenazas(mia, owner, 8.0) >= 3 && mia.getHealth() <= 12;
        if (((peligro && mia.getHealth() <= 8 && !conTotem) || rodeada) && huir(c, mia, owner, foe, ahora)) return true;
        mia.lookAt(EntityAnchorArgument.Anchor.EYES, foe.getEyePosition());
        if (!peligro && MiaExtra.maza(c, foe, ahora)) return true; // mazo con carga de viento
        double d = mia.distanceTo(foe);
        boolean creeper = BuiltInRegistries.ENTITY_TYPE.getKey(foe.getType()).getPath().equals("creeper");
        boolean listo = mia.getAttackStrengthScale(0.5F) >= 1.0F;

        if (d <= 3.0 && listo && veMob((ServerLevel) mia.level(), mia, foe)) { // baja el escudo, golpea y en el siguiente tick se vuelve a cubrir
            if (mia.isUsingItem()) mia.stopUsingItem();
            if (mia.getMainHandItem().is(Items.SHIELD)) equiparMano(mia, ARMAS);
            boolean conEscudo = mia.getOffhandItem().is(Items.SHIELD);
            mia.setSprinting(false);
            if (!conEscudo && mia.onGround()) {
                mia.setJumping(true); // sin escudo busca el golpe crítico
            } else if (conEscudo || mia.getDeltaMovement().y < 0 || mia.isInWater()) {
                mia.attack(foe);
                mia.brazo(InteractionHand.MAIN_HAND);
            }
            return true;
        }
        cubrirse(mia, peligro || creeper);
        if (peligro || (creeper && d < 4.5)) {
            retroceder(mia);
        } else if (d > 2.6) {
            mia.caminarHacia(foe.position(), !mia.isUsingItem());
        } else if (!listo) {
            esquivar(mia, ahora); // mientras recarga el golpe, se mueve de lado en vez de quedarse quieta
        }
        return true;
    }

    /** ¿Hay motivo para pelear con él? A los neutrales los deja en paz si no atacan. */
    static boolean amenaza(Mob m, MiaPlayer mia, ServerPlayer owner) {
        if (!(m instanceof Enemy) || !m.isAlive()) return false;
        if (m.getTarget() == mia || m.getTarget() == owner) return true;
        String t = BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).getPath();
        if (t.equals("enderman") || t.equals("zombified_piglin") || t.equals("piglin")) return false;
        if (t.equals("spider") || t.equals("cave_spider")) return m.level().getMaxLocalRawBrightness(m.blockPosition()) <= 11;
        return true;
    }

    private static Mob buscarEnemigo(MiaPlayer mia, ServerPlayer owner, double radio) {
        ServerLevel nivel = (ServerLevel) mia.level();
        List<Mob> lista = nivel.getEntitiesOfClass(Mob.class, mia.getBoundingBox().inflate(radio),
            m -> amenaza(m, mia, owner) && (mia.distanceTo(m) < 3.0F || veMob(nivel, mia, m)));
        return lista.stream().min(Comparator.comparingDouble(m -> m.distanceToSqr(mia))).orElse(null);
    }

    // ---------- comportamiento y navegación ----------

    static void limpiarRuta(Companion c) {
        c.ruta = null;
        c.rutaMeta = null;
        c.atasco = 0;
    }

    /**
     * Camina hacia 'hint' por un camino que rodea los obstáculos hasta una casilla que cumpla 'meta'.
     * Devuelve EN_CAMINO, LLEGO o SIN_RUTA (no encontró camino: avanza en línea recta como último recurso).
     */
    static int navegar(Companion c, MiaPlayer mia, long ahora, BlockPos hint, Predicate<BlockPos> meta, boolean correr) {
        ServerLevel nivel = (ServerLevel) mia.level();
        BlockPos aqui = mia.blockPosition();
        if (meta.test(aqui)) return LLEGO;

        if (ahora % 20 == 0) { // ¿se ha quedado atascada?
            if (c.ultPos != null && c.ruta != null && c.rutaIdx < c.ruta.size()
                && c.ultPos.distanceToSqr(mia.position()) < 0.04) {
                c.atasco++;
                c.rutaTick = -1000; // recalcula
            } else if (c.ultPos != null && c.ultPos.distanceToSqr(mia.position()) > 0.5) {
                c.atasco = 0;
            }
            c.ultPos = mia.position();
        }

        boolean agotada = c.ruta != null && c.rutaIdx >= c.ruta.size();
        boolean nueva = c.ruta == null || c.rutaMeta == null || ((mia.onGround() || mia.isInWater()) // no recalcula en el aire
            && (c.rutaMeta.distSqr(hint) > 9 || ahora - c.rutaTick > 80 || (agotada && ahora - c.rutaTick >= 10)));
        if (nueva) {
            c.rutaTick = ahora;
            c.rutaMeta = hint;
            c.ruta = MiaRuta.buscar(nivel, aqui, meta, hint, 2500);
            c.rutaIdx = 0;
            c.rutaSalto = -1;
            c.rutaIni = aqui;
        }
        // sin camino por el suelo: hace un puente (solo siguiéndote o yendo a la base)
        boolean puedePuentear = "ir_base".equals(c.tarea) || (c.tarea == null && "follow".equals(c.modo));
        if (puedePuentear && (c.ruta == null || c.rutaIdx >= c.ruta.size())
                && MiaPuente.puente(mia, hint, config.materialesInfinitos)) return EN_CAMINO;
        if (c.ruta == null) {
            mia.caminarRuta(Vec3.atBottomCenterOf(hint), correr);
            return SIN_RUTA;
        }
        if (c.rutaIdx >= c.ruta.size()) return SIN_RUTA; // el camino parcial se acabó y no llegó

        // atajo: va directo al punto más lejano al que llega en línea recta por terreno llano (sin zigzag)
        if (mia.onGround() && !mia.isInWater() && c.ruta.get(c.rutaIdx).getY() == aqui.getY()) {
            int mejor = c.rutaIdx;
            int tope = Math.min(c.ruta.size() - 1, c.rutaIdx + 8);
            for (int i = c.rutaIdx + 1; i <= tope; i++) {
                BlockPos q = c.ruta.get(i);
                if (q.getY() != aqui.getY() || !MiaRuta.lineaLibre(nivel, mia.position(), q)) break;
                mejor = i;
            }
            if (mejor > c.rutaIdx) {
                c.rutaIdx = mejor;
                c.rutaSalto = mejor;
            }
        }
        abrirPuerta(nivel, mia, c.ruta.get(c.rutaIdx));
        BlockPos wp = c.ruta.get(c.rutaIdx);
        Vec3 centro = Vec3.atBottomCenterOf(wp);
        if (Math.hypot(centro.x - mia.getX(), centro.z - mia.getZ()) < 0.65 && Math.abs(mia.getY() - wp.getY()) < 1.3) {
            c.rutaIdx++;
            if (c.rutaIdx >= c.ruta.size()) return EN_CAMINO;
            wp = c.ruta.get(c.rutaIdx);
            centro = Vec3.atBottomCenterOf(wp);
        }
        BlockPos antes = c.rutaIdx > 0 ? c.ruta.get(c.rutaIdx - 1) : c.rutaIni;
        int largo = c.rutaSalto == c.rutaIdx ? 1 : Math.abs(wp.getX() - antes.getX()) + Math.abs(wp.getZ() - antes.getZ());
        if (largo >= 2) {
            mia.saltarHueco(centro, largo >= 3);
        } else {
            mia.caminarRuta(centro, correr);
            if (correr && mia.onGround() && rectaLarga(c, antes)) mia.setJumping(true); // corre saltando
        }
        return EN_CAMINO;
    }

    private static void abrirPuerta(ServerLevel nivel, MiaPlayer mia, BlockPos p) {
        var s = nivel.getBlockState(p);
        if (!s.is(BlockTags.WOODEN_DOORS) || s.getValue(DoorBlock.OPEN) || p.distSqr(mia.blockPosition()) > 4) return;
        ((DoorBlock) s.getBlock()).setOpen(mia, nivel, s, p, true);
        mia.brazo(InteractionHand.MAIN_HAND);
    }

    /** ¿Los próximos 4 pasos van en línea recta y a la misma altura? */
    private static boolean rectaLarga(Companion c, BlockPos antes) {
        if (c.rutaIdx + 3 >= c.ruta.size()) return false;
        BlockPos primero = c.ruta.get(c.rutaIdx);
        int dx = primero.getX() - antes.getX(), dz = primero.getZ() - antes.getZ();
        for (int i = 0; i <= 3; i++) {
            BlockPos p = c.ruta.get(c.rutaIdx + i);
            if (!p.equals(antes.offset(dx * (i + 1), 0, dz * (i + 1)))) return false;
        }
        return true;
    }

    private static void comportamiento(Companion c, MiaPlayer mia, ServerPlayer owner, long ahora) {
        Vec3 o = owner.position();
        boolean mismoNivel = owner.level() == mia.level();
        double limite = "free".equals(c.modo) ? Math.max(96, config.distanciaMaxLibre) : 40; // en modo libre explora lejos
        if (!"stay".equals(c.modo) && (!mismoNivel || mia.distanceTo(owner) > limite)) {
            mia.teleportTo((ServerLevel) owner.level(), o.x, o.y, o.z, Set.of(), mia.getYRot(), mia.getXRot(), false);
            MiaSubir.olvidar(c);
            limpiarRuta(c);
            return;
        }
        double d = Math.hypot(o.x - mia.getX(), o.z - mia.getZ());
        if (c.atasco >= 6 && d > 10 && "follow".equals(c.modo)) { // no hay manera de llegar: se teletransporta con el jugador
            mia.teleportTo((ServerLevel) owner.level(), o.x, o.y, o.z, Set.of(), mia.getYRot(), mia.getXRot(), false);
            MiaSubir.olvidar(c);
            limpiarRuta(c);
            return;
        }
        switch (c.modo) {
            case "follow" -> {
                double alto = o.y - mia.getY();
                if (d > 4 || Math.abs(alto) > 2.5) { // también cuenta si estás arriba o abajo
                    BlockPos hint = owner.blockPosition();
                    int r = navegar(c, mia, ahora, hint,
                        p -> Math.hypot(p.getX() + 0.5 - o.x, p.getZ() + 0.5 - o.z) <= 3.0 && Math.abs(p.getY() - hint.getY()) <= 2,
                        d > 7 || owner.isSprinting());
                    // estás más arriba y no hay camino: construye su subida
                    if (alto > 2.5 && owner.onGround() && (r == SIN_RUTA || c.atasco >= 2)) MiaSubir.empezar(c, hint.getY());
                } else {
                    limpiarRuta(c);
                    MiaVida.mirarAlrededor(c, mia, owner, ahora);
                }
            }
            case "free" -> {
                // trabaja por su cuenta: madera, pico, piedra, menas, mejores herramientas... y explora el mundo
                MiaMinar.progresar(c, mia, owner, ahora);
            }
            default -> { // stay
                if (d < 10) MiaVida.mirarAlrededor(c, mia, owner, ahora);
            }
        }
    }

    // ---------- tareas: talar ----------

    private static void hacerTarea(Companion c, MiaPlayer mia, ServerPlayer owner, long ahora) {
        if ("madera".equals(c.tarea)) talar(c, mia, owner, ahora);
        else if ("minar".equals(c.tarea)) MiaMinar.minar(c, mia, owner, ahora);
        else if ("buscar".equals(c.tarea)) MiaRecursos.buscar(c, owner, ahora);
        else if ("construir".equals(c.tarea)) {
            if (owner.level() != mia.level()) {
                c.tarea = null;
                c.obra = null;
                limpiarRuta(c);
            } else {
                MiaObras.construir(c, ahora, config.materialesInfinitos);
                if (c.tarea == null || ahora % 100 == 0) memory.save();
            }
        } else if ("derribar".equals(c.tarea)) {
            MiaExtra.derribar(c, memory.of(owner.getUUID()), ahora, config.materialesInfinitos);
            if (c.tarea == null || ahora % 100 == 0) memory.save();
        } else if ("cazar".equals(c.tarea)) {
            MiaVida.cazar(c, mia, ahora);
        } else if ("ir_base".equals(c.tarea)) {
            MiaExtra.irBase(c, memory.of(owner.getUUID()), ahora);
        } else if ("dormir".equals(c.tarea)) {
            MiaCama.dormir(c, mia, memory.of(owner.getUUID()), ahora);
        } else if ("tunel".equals(c.tarea)) {
            MiaTunel.tick(c, mia, ahora);
        } else if ("botin".equals(c.tarea)) {
            MiaBotin.tick(c, mia, memory.of(owner.getUUID()), ahora);
        } else c.tarea = null;
    }

    private static void talar(Companion c, MiaPlayer mia, ServerPlayer owner, long ahora) {
        ServerLevel nivel = (ServerLevel) mia.level();
        if (troncos(mia) >= META_TRONCOS) {
            terminarTarea(c, "ya llevas " + META_TRONCOS + " troncos: terminaste de talar");
            return;
        }
        if (ahora % 20 == 0) equiparMano(mia, HACHAS);
        if (c.objetivo != null && !nivel.getBlockState(c.objetivo).is(BlockTags.LOGS)) {
            c.objetivo = null;
            c.progreso = 0;
        }

        // recoge lo que cayó del último tronco
        if (c.objetivo == null && ahora < c.recogerHasta) {
            ItemEntity it = dropCercano(nivel, mia);
            if (it != null && recogerItem(c, mia, ahora, it)) return;
        }

        // solo talará árboles que VE
        if (c.objetivo == null) {
            if (ahora % 10 == 0) {
                BlockPos t = buscarTroncoVisible(nivel, mia, c.ignorados);
                if (t != null) {
                    c.objetivo = t;
                    c.progreso = 0;
                    c.intentosArbol = 0;
                    c.exploraMeta = null;
                    c.exploraIntentos = 0;
                    limpiarRuta(c);
                }
            }
            if (c.objetivo == null) {
                explorar(c, mia, ahora); // no ve ninguno: da una vuelta para buscar
                return;
            }
        }

        if (c.estorbo != null) { // está picando algo que le cierra el paso
            Vec3 e = Vec3.atCenterOf(c.estorbo);
            if (nivel.getBlockState(c.estorbo).isAir() || mia.getEyePosition().distanceToSqr(e) > 20) {
                c.estorbo = null;
            } else {
                mia.lookAt(EntityAnchorArgument.Anchor.EYES, e);
                if (MiaObras.picar(c, nivel, c.estorbo, ahora)) c.estorbo = null;
                return;
            }
        }

        BlockPos pos = c.objetivo;
        Vec3 centro = Vec3.atCenterOf(pos);
        Vec3 ojos = mia.getEyePosition();
        if (ojos.distanceToSqr(centro) <= 16.0 && MiaRuta.ver(nivel, ojos, centro)) {
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, centro);
            // si hay algo en medio (hojas, hierba...), primero quita eso
            BlockHitResult golpe = nivel.clip(new ClipContext(ojos, centro,
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mia));
            if (golpe.getType() != HitResult.Type.MISS && !golpe.getBlockPos().equals(pos)) {
                MiaObras.picar(c, nivel, golpe.getBlockPos(), ahora);
                return;
            }
            if (MiaObras.picar(c, nivel, pos, ahora)) {
                c.objetivo = null;
                c.recogerHasta = ahora + 80;
            }
            return;
        }

        int r = navegar(c, mia, ahora, pos, p -> alcanza(nivel, p, centro), false);
        if (r == SIN_RUTA || c.atasco >= 4) {
            c.atasco = 0;
            c.estorbo = buscarEstorbo(mia, nivel);
            if (c.estorbo == null && ++c.intentosArbol > 3) { // no hay manera de llegar a ese tronco
                c.ignorados.add(pos);
                c.objetivo = null;
                limpiarRuta(c);
            }
        } else if (r == LLEGO) { // está en el sitio pero aún no lo alcanza: reintenta un poco
            limpiarRuta(c);
            if (++c.intentosArbol > 5) {
                c.ignorados.add(pos);
                c.objetivo = null;
            }
        }
    }

    /** Casilla desde la que, de pie, ve el tronco y llega a picarlo. */
    static boolean alcanza(ServerLevel nivel, BlockPos p, Vec3 centro) {
        Vec3 ojos = new Vec3(p.getX() + 0.5, p.getY() + 1.62, p.getZ() + 0.5);
        return ojos.distanceToSqr(centro) <= 12.25 && MiaRuta.ver(nivel, ojos, centro);
    }

    /**
     * Explora en tramos de ~30 bloques manteniendo el rumbo (con pequeñas desviaciones), así se aleja de
     * verdad en vez de dar vueltas en la misma zona. Evita meterse al agua y, si un tramo falla, gira.
     */
    static void explorar(Companion c, MiaPlayer mia, long ahora) {
        ServerLevel nivel = (ServerLevel) mia.level();
        BlockPos aqui = mia.blockPosition();
        boolean llego = c.exploraMeta != null
            && Math.abs(aqui.getX() - c.exploraMeta.getX()) + Math.abs(aqui.getZ() - c.exploraMeta.getZ()) <= 3;
        if (c.exploraMeta == null || llego || ahora > c.exploraHasta) {
            if (++c.exploraIntentos > 10) {
                terminarTarea(c, "no encuentro por aquí lo que andaba buscando: he recorrido varios tramos y nada");
                return;
            }
            ThreadLocalRandom r = ThreadLocalRandom.current();
            if (Double.isNaN(c.exploraAng)) c.exploraAng = r.nextDouble() * Math.PI * 2;
            else if (llego) c.exploraAng += (r.nextDouble() - 0.5) * 0.9;                  // sigue más o menos recto
            else c.exploraAng += (r.nextBoolean() ? 1 : -1) * (1.0 + r.nextDouble());      // el tramo falló: gira
            BlockPos meta = null, ultima = aqui;
            for (int i = 0; i < 8 && meta == null; i++) {
                int x = aqui.getX() + (int) Math.round(Math.cos(c.exploraAng) * 30);
                int z = aqui.getZ() + (int) Math.round(Math.sin(c.exploraAng) * 30);
                int y = aqui.getY();
                boolean agua = false;
                if (nivel.hasChunkAt(new BlockPos(x, y, z))) {
                    y = nivel.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                    agua = !nivel.getFluidState(new BlockPos(x, y - 1, z)).isEmpty();
                }
                ultima = new BlockPos(x, y, z);
                if (agua) c.exploraAng += 0.8; // lago u océano delante: prueba otro rumbo
                else meta = ultima;
            }
            c.exploraMeta = meta != null ? meta : ultima;
            c.exploraHasta = ahora + 400;
            limpiarRuta(c);
        }
        BlockPos meta = c.exploraMeta;
        int r = navegar(c, mia, ahora, meta,
            p -> Math.abs(p.getX() - meta.getX()) + Math.abs(p.getZ() - meta.getZ()) <= 2 && Math.abs(p.getY() - meta.getY()) <= 8,
            false);
        // si por ahí no hay paso, en 1 s prueba otra dirección
        if (r == SIN_RUTA || c.atasco >= 3) c.exploraHasta = Math.min(c.exploraHasta, ahora + 20);
    }

    /** Hojas o tierra que le cierran el paso, para picarlas. */
    private static BlockPos buscarEstorbo(MiaPlayer mia, ServerLevel nivel) {
        Vec3 dir = mia.getLookAngle();
        for (int dy = 0; dy <= 1; dy++) {
            BlockPos p = BlockPos.containing(mia.getX() + dir.x * 0.9, mia.getY() + dy, mia.getZ() + dir.z * 0.9);
            var estado = nivel.getBlockState(p);
            // solo terreno natural: así no rompe tus construcciones
            if (estado.is(BlockTags.LEAVES) || estado.is(Blocks.DIRT) || estado.is(Blocks.GRASS_BLOCK)) return p;
        }
        return null;
    }

    /** El tronco más cercano de los que tiene a la vista (sin bloques sólidos en medio). */
    private static BlockPos buscarTroncoVisible(ServerLevel nivel, MiaPlayer mia, Set<BlockPos> ignorados) {
        BlockPos base = mia.blockPosition();
        Vec3 ojos = mia.getEyePosition();
        List<BlockPos> lista = new ArrayList<>();
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-16, -3, -16), base.offset(16, 10, 16))) {
            if (!nivel.getBlockState(p).is(BlockTags.LOGS) || ignorados.contains(p)) continue;
            lista.add(p.immutable());
        }
        lista.sort(Comparator.comparingDouble(p -> p.distSqr(base)));
        int n = 0;
        for (BlockPos p : lista) {
            if (++n > 40) break;
            if (MiaRuta.ver(nivel, ojos, Vec3.atCenterOf(p))) return p;
        }
        return null;
    }

    private static int troncosVisibles(ServerLevel nivel, MiaPlayer mia) {
        BlockPos base = mia.blockPosition();
        Vec3 ojos = mia.getEyePosition();
        List<BlockPos> lista = new ArrayList<>();
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-16, -3, -16), base.offset(16, 10, 16))) {
            if (nivel.getBlockState(p).is(BlockTags.LOGS)) lista.add(p.immutable());
        }
        lista.sort(Comparator.comparingDouble(p -> p.distSqr(base)));
        int vistos = 0, n = 0;
        for (BlockPos p : lista) {
            if (++n > 40) break;
            if (MiaRuta.ver(nivel, ojos, Vec3.atCenterOf(p))) vistos++;
        }
        return vistos;
    }

    static ItemEntity dropCercano(ServerLevel nivel, MiaPlayer mia) {
        List<ItemEntity> l = nivel.getEntitiesOfClass(ItemEntity.class, mia.getBoundingBox().inflate(10),
            e -> e.isAlive() && !nivel.getFluidState(e.blockPosition()).is(net.minecraft.tags.FluidTags.LAVA));
        return l.stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(mia))).orElse(null);
    }

    /**
     * Va a por un objeto del suelo hasta pisarlo (así lo recoge). Antes se paraba a un bloque de distancia
     * (más abajo o más arriba) y se quedaba quieta sin cogerlo. false = ya lo tiene al alcance.
     */
    static boolean recogerItem(Companion c, MiaPlayer mia, long ahora, ItemEntity it) {
        if (mia.getBoundingBox().inflate(0.8, 0.4, 0.8).intersects(it.getBoundingBox())) return false;
        BlockPos ip = it.blockPosition();
        int r = navegar(c, mia, ahora, ip,
            p -> p.getX() == ip.getX() && p.getZ() == ip.getZ() && (p.getY() == ip.getY() || p.getY() == ip.getY() - 1),
            false);
        if (r == LLEGO || (r != EN_CAMINO && mia.distanceTo(it) < 5.0F)) mia.caminarHacia(it.position(), false);
        return true;
    }

    static int troncos(MiaPlayer mia) {
        int n = 0;
        var inv = mia.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(ItemTags.LOGS)) n += s.getCount();
        }
        return n;
    }

    static void terminarTarea(Companion c, String texto) {
        if ("minar".equals(c.tarea)) c.autoFallos = c.minados > 0 ? 0 : c.autoFallos + 1;
        c.tarea = null;
        c.objetivo = null;
        c.evento = texto;
        c.ultimoPensar = 0; // piensa pronto para comentarlo
        c.autoEsperaHasta = server == null ? 0 : server.getTickCount() + 60;
        limpiarRuta(c);
    }

    /** Empieza a talar sin preguntar (orden del jugador, de la IA o modo libre). */
    static void empezarMadera(Companion c) {
        c.tarea = "madera";
        c.objetivo = null;
        c.progreso = 0;
        c.ignorados.clear();
        c.exploraMeta = null;
        c.exploraIntentos = 0;
        limpiarRuta(c);
    }

    /** Lleva alguna espada o hacha en la mano o en la mochila. */
    static boolean tieneArma(MiaPlayer mia) {
        if (rango(mia.getMainHandItem(), ARMAS) < 99) return true;
        var inv = mia.getInventory();
        for (int i = 0; i < 36; i++) if (rango(inv.getItem(i), ARMAS) < 99) return true;
        return false;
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
        if (normalizar(mensaje).equals("nueva memoria")) memory.reset(sender.getUUID());
        MiaMemory.Data datos = memory.of(sender.getUUID());
        if (MiaExtra.orden(c, sender, datos, normalizar(mensaje))) {
            datos.addCharla("Él: " + mensaje);
            memory.save();
            return;
        }
        if (pideMadera(normalizar(mensaje))) { // orden clara: la cumple sin preguntar a la IA
            MiaMemory.Data mem = memory.of(sender.getUUID());
            c.bloqueoHasta = 0;
            ordenar(c, sender, "madera", true);
            decir(sender, "¡Voy por madera!");
            mem.addCharla("Él: " + mensaje);
            mem.addCharla("Tú: ¡Voy por madera!");
            memory.save();
            return;
        }
        pensar(c, sender, mensaje);
    }

    /** "ve por madera", "tala ese árbol", "consigue troncos"... */
    private static boolean pideMadera(String m) {
        if (m.matches(".*\\b(no|constru\\w*)\\b.*")) return false;
        return m.matches(".*\\b(tala|talar|talate)\\b.*")
            || m.matches(".*\\b(ve|anda|vaya|trae|traeme|consigue|busca|saca|pica|corta|recoge|junta)\\b.*\\b(madera|troncos?|arbol|arboles)\\b.*");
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
            } else if (mensaje == null && c.pendiente != null) {
                MiaMod.LOGGER.info("Mía: descarto un pensamiento propio porque le has escrito mientras pensaba");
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
        ServerLevel nivel = (ServerLevel) mia.level();
        var dim = nivel.dimension();
        String donde = dim == Level.OVERWORLD ? "el Overworld" : dim == Level.NETHER ? "el Nether" : "el End";
        String jugador;
        if (owner.level() != mia.level()) {
            jugador = "en otra dimensión";
        } else {
            boolean lo = MiaRuta.ver(nivel, mia.getEyePosition(), owner.getEyePosition());
            jugador = "a " + Math.round(mia.distanceTo(owner)) + " bloques (" + (lo ? "lo ves" : "no lo ves: hay bloques de por medio") + ")";
        }
        return "Estado: vida=" + Math.round(mia.getHealth()) + "/20, hambre=" + mia.getFoodData().getFoodLevel()
            + "/20 (20=llena), armadura=" + mia.getArmorValue() + "/20, ESTÁS EN " + donde
            + ", luz=" + nivel.getMaxLocalRawBrightness(mia.blockPosition()) + "/15, modo=" + c.modo
            + ", tarea=" + (c.tarea == null ? "ninguna" : c.tarea) + ", troncos=" + troncos(mia)
            + ", pico=" + MiaMinar.mejorPico(mia) + " (0=nada, 1=cualquiera, 2=piedra, 3=hierro, 4=diamante).\n"
            + "Llevas en la mano: " + nombre(mia.getMainHandItem()) + ". Puesto: " + equipo(mia) + ".\n"
            + "Mochila: " + inventario(mia) + ".\n"
            + "Lo que VES ahora (solo lo que tienes a la vista, no lo que está tras paredes o bloques): "
            + criaturas(mia) + "; troncos de árbol a la vista: " + troncosVisibles(nivel, mia)
            + ". El jugador está " + jugador + ".\n"
            + (nivel.dimension() == Level.END ? "Cristales del End que detectas: " + MiaArco.cristales(mia) + ".\n" : "")
            + "Terreno: " + MiaPuente.entorno(mia) + ".\n"
            + "Es de noche: " + (MiaCama.esNoche(nivel, mia.blockPosition()) ? "sí" : "no") + ". Tu cama: "
            + (mem.cama.isBlank() ? "ninguna" : mem.cama) + ". Dónde cayeron tus cosas al morir: "
            + (mem.lugarMuerte.isBlank() ? "ningún sitio pendiente" : mem.lugarMuerte) + ".\n"
            + "Veces que has muerto: " + mem.muertes + "\n"
            + "Tu objetivo: " + (mem.objetivo.isBlank() ? "aún ninguno" : mem.objetivo) + "\n"
            + "Tu posición: " + sitio(mia) + ". Jugador: " + sitio(owner) + ".\n"
            + "Lugares guardados: " + (mem.lugares.isEmpty() ? "ninguno" : mem.lugares.toString()) + "\n"
            + "Cosas que pasaron: " + (mem.sucesos.isEmpty() ? "nada" : String.join("; ", mem.sucesos)) + "\n"
            + "Recuerdas: " + (mem.notas.isEmpty() ? "nada" : String.join("; ", mem.notas)) + "\n"
            + "Charla reciente: " + String.join(" / ", mem.charla) + "\n"
            + "Ya te presentaste al jugador: NO vuelvas a saludar ni a presentarte.\n"
            + (c.evento != null ? "Acaba de pasar: " + c.evento + "\n" : "")
            + (mensaje != null ? "El jugador te dice: " + mensaje
                : "Nadie te habló. Decide tú qué hacer y ACTÚA: si no hay nada mejor, elige una tarea para seguir progresando por tu cuenta (madera, minar o libre). Habla solo si tienes algo nuevo que decir, pero si dices que vas a hacer algo tiene que ir en el campo accion.");
    }

    private static void aplicar(Companion c, ServerPlayer owner, MiaMemory.Data mem, String mensaje, JsonObject r) {
        try {
            aplicarRespuesta(c, owner, mem, mensaje, r);
        } finally {
            vozIA = false;
            memVoz = null;
        }
    }

    private static void aplicarRespuesta(Companion c, ServerPlayer owner, MiaMemory.Data mem, String mensaje, JsonObject r) {
        MiaMod.LOGGER.info("Mía (IA) respondió: {}", r);
        if (mensaje != null) mem.addCharla("Él: " + mensaje);
        String decir = campo(r, "decir"), accion = campo(r, "accion"),
            objetivo = campo(r, "objetivo"), recordar = campo(r, "recordar"),
            comer = campo(r, "comer"), equipar = campo(r, "equipar");
        // si nadie le habló no vuelve a saludar
        if (mensaje == null && normalizar(decir).startsWith("hola")) decir = "";
        if (!decir.isBlank()) {
            mem.addCharla("Tú: " + decir);
            hablar(owner, recortar(decir, 300));
            vozIA = true; // ya habló: sus acciones no dicen nada más
            memVoz = mem;
        }
        if (!objetivo.isBlank()) mem.objetivo = recortar(objetivo, 200);
        if (!recordar.isBlank()) mem.addNota(recortar(recordar, 150));
        String lugar = campo(r, "lugar");
        if (!lugar.isBlank() && (mem.lugares.size() < 40 || mem.lugares.containsKey(lugar))) {
            mem.lugares.put(recortar(lugar, 40), sitio(owner));
        }
        memory.save();
        if (c.mia == null) return;
        if (!equipar.isBlank()) equiparNombre(c.mia, normalizar(equipar));
        String secundaria = campo(r, "secundaria");
        if (!secundaria.isBlank()) equiparSecundaria(c, normalizar(secundaria));
        if (!equipar.isBlank() || !secundaria.isBlank()) { // que la IA sepa lo que pasó de verdad
            mem.addCharla("(Resultado real: principal = " + nombre(c.mia.getMainHandItem())
                + ", secundaria = " + nombre(c.mia.getOffhandItem()) + ")");
            memory.save();
        }
        boolean buscandoMaterial = false;
        String fabricar = campo(r, "fabricar");
        if (!fabricar.isBlank() && mensaje != null) {
            int cantidad = 1;
            try {
                cantidad = Integer.parseInt(campo(r, "cantidad"));
            } catch (NumberFormatException e) {
                // sin cantidad: una vez
            }
            cantidad = Math.max(1, Math.min(64, cantidad));
            String resultado = MiaCraft.pedir(c.mia, fabricar, cantidad);
            Item quiero = MiaCraft.itemPorId(fabricar);
            // si no pudo, sale ella a buscar los materiales (piedra, menas, madera...) y luego lo fabrica
            if (resultado.startsWith("No pudiste") && quiero != null && c.tarea == null) {
                c.encargo = quiero;
                c.cantidad = cantidad;
                c.viajes.clear(); // cada pedido tuyo empieza de cero
                if (MiaRecursos.empezar(c, quiero)) {
                    resultado += " Voy a buscar los materiales.";
                    buscandoMaterial = true;
                } else c.encargo = null;
            }
            mem.addCharla("(Resultado real: " + resultado + ")");
            memory.save();
        }
        if (!comer.isBlank() && !c.mia.isUsingItem()) comer(c.mia, normalizar(comer));
        if (normalizar(accion).equals("construir")) {
            // solo construye si se lo piden
            if (mensaje != null && owner.level() == c.mia.level()) {
                int n = MiaObras.preparar(c, owner.blockPosition(), owner.getDirection(), r.get("plano"));
                if (n > 0) {
                    c.tarea = "construir";
                    c.registro = normalizar(mensaje).contains("base") ? mem.bloquesBase : mem.bloquesObra;
                    c.pvp = false;
                    mem.addSuceso("te pidió construir \"" + recortar(mensaje, 100) + "\" junto a " + sitio(owner));
                    memory.save();
                    c.bloqueoHasta = 0;
                    limpiarRuta(c);
                } else {
                    hablar(owner, "(No me salió un plano válido, pídemelo otra vez.)");
                }
            }
        } else if (!accion.isBlank() && !c.pvp && !buscandoMaterial) ordenar(c, owner, normalizar(accion), mensaje != null);
    }

    /** La IA a veces escribe la acción en español ("talar", "picar piedra"): se acepta igual. */
    private static String aliasAccion(String a) {
        if (a.isEmpty()) return a;
        if (a.matches(".*\\b(dormir|duerme|cama)\\b.*")) return "dormir";
        if (a.matches(".*\\b(tunel|diamantes?|strip)\\b.*")) return "tunel";
        if (a.matches(".*\\b(botin|recuperar|recupera)\\b.*")) return "botin";
        if (a.matches(".*\\b(juego|dragon|campana)\\b.*")) return "juego";
        if (a.matches(".*\\b(nether|portal)\\b.*")) return "nether";
        if (!a.equals("madera") && a.matches(".*\\b(talar?|madera|troncos?|arboles?|chop|wood)\\b.*")) return "madera";
        if (a.matches(".*\\b(minar|mina|mineria|picar|piedra|menas?|cavar|mine|mining)\\b.*")) return "minar";
        if (a.matches(".*\\b(cazar|caza|cazando|hunt)\\b.*")) return "cazar";
        if (a.matches(".*\\b(pasear|explorar|pasea|explora)\\b.*")) return "libre";
        return a;
    }

    private static void ordenar(Companion c, ServerPlayer owner, String accion, boolean delJugador) {
        long ahora = server.getTickCount();
        accion = aliasAccion(normalizar(accion));
        // "sigue" y "quedate" que pidió el jugador se respetan 3 minutos aunque la IA quiera cambiarlos;
        // pero trabajar (madera, minar) NO se bloquea nunca: si dice que va a hacerlo, lo hace.
        boolean cambioDeModo = accion.equals("sigue") || accion.equals("quedate") || accion.equals("casa") || accion.equals("libre");
        boolean bloqueada = !delJugador && cambioDeModo && ahora < c.bloqueoHasta;
        if (!delJugador && c.tarea != null && !accion.equals("inventario")) return; // no interrumpe lo que está haciendo
        switch (accion) {
            case "madera" -> {
                empezarMadera(c);
                if (delJugador) c.bloqueoHasta = 0;
            }
            case "cazar" -> {
                MiaVida.empezarCaza(c, ahora);
                if (delJugador) c.bloqueoHasta = 0;
            }
            case "minar" -> {
                MiaMinar.iniciar(c, "todo", 32);
                if (delJugador) c.bloqueoHasta = 0;
            }
            case "sigue" -> {
                if (bloqueada) return;
                c.tarea = null;
                c.modo = "follow";
                limpiarRuta(c);
                if (delJugador) c.bloqueoHasta = ahora + 3600;
            }
            case "quedate" -> {
                if (bloqueada) return;
                c.tarea = null;
                c.modo = "stay";
                limpiarRuta(c);
                if (delJugador) c.bloqueoHasta = ahora + 3600;
            }
            case "libre" -> {
                if (bloqueada) return;
                c.tarea = null;
                c.modo = "free";
                c.destino = null;
                limpiarRuta(c);
                if (delJugador) c.bloqueoHasta = 0;
            }
            case "casa" -> {
                if (bloqueada) return;
                if (MiaExtra.irCasa(c, memory.of(owner.getUUID())) && delJugador) c.bloqueoHasta = ahora + 3600;
            }
            case "dormir" -> {
                String r = MiaCama.ordenar(c, c.mia, memory.of(owner.getUUID()), ahora);
                if (delJugador) decir(owner, r);
            }
            case "tunel" -> {
                String error = MiaTunel.iniciar(c, c.mia);
                if (error != null && delJugador) decir(owner, error);
            }
            case "botin" -> MiaBotin.iniciar(c, owner, memory.of(owner.getUUID()), ahora, delJugador);
            case "nether" -> {
                if (delJugador) {
                    String error = MiaNether.iniciar(c, c.mia, ahora);
                    decir(owner, error != null ? error : "Vamos al Nether: primero el portal.");
                }
            }
            case "juego" -> {
                if (delJugador) {
                    memory.of(owner.getUUID()).juegoHecho = false;
                    MiaJuego.iniciar(c, c.mia, owner, ahora);
                }
            }
            case "inventario" -> decir(owner, "Mochila: " + inventario(c.mia));
            default -> { /* "nada" u otra cosa: sigue como está */ }
        }
    }

    // ---------- utilidades ----------

    static boolean juegoAuto() {
        return config.pasarseElJuego;
    }

    static MiaMemory.Data memoria(ServerPlayer owner) {
        return memory.of(owner.getUUID());
    }

    static void guardarMemoria() {
        memory.save();
    }

    static boolean materialesInfinitos() {
        return config.materialesInfinitos;
    }

    private static void equiparSecundaria(Companion c, String nombre) {
        MiaPlayer mia = c.mia;
        if (nombre.contains("totem")) nombre = "totem";
        else if (nombre.contains("escudo")) nombre = "shield";
        else if (nombre.contains("antorcha")) nombre = "torch";
        var inv = mia.getInventory();
        boolean puesto = normalizar(mia.getOffhandItem().getHoverName().getString()).contains(nombre);
        for (int j = 0; j < 36 && !puesto; j++) {
            ItemStack s = inv.getItem(j);
            if (s.isEmpty() || !normalizar(s.getHoverName().getString()).contains(nombre)) continue;
            if (mia.isUsingItem()) mia.stopUsingItem();
            MiaObras.cambiar(mia, EquipmentSlot.OFFHAND, j);
            puesto = true;
        }
        if (puesto) c.manoIaHasta = server.getTickCount() + 20L * 120;
    }

    private static String sitio(ServerPlayer p) {
        var dim = p.level().dimension();
        String donde = dim == Level.OVERWORLD ? "Overworld" : dim == Level.NETHER ? "Nether" : "End";
        BlockPos b = p.blockPosition();
        return b.getX() + " " + b.getY() + " " + b.getZ() + " (" + donde + ")";
    }

    private static String nombre(ItemStack s) {
        return s.isEmpty() ? "nada" : s.getHoverName().getString();
    }

    private static String equipo(MiaPlayer mia) {
        return "casco " + nombre(mia.getItemBySlot(EquipmentSlot.HEAD))
            + ", peto " + nombre(mia.getItemBySlot(EquipmentSlot.CHEST))
            + ", pantalones " + nombre(mia.getItemBySlot(EquipmentSlot.LEGS))
            + ", botas " + nombre(mia.getItemBySlot(EquipmentSlot.FEET))
            + ", mano secundaria " + nombre(mia.getItemBySlot(EquipmentSlot.OFFHAND));
    }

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

    /** Criaturas que ve: con línea de visión libre, o pegadas a ella. */
    private static String criaturas(MiaPlayer mia) {
        ServerLevel nivel = (ServerLevel) mia.level();
        Map<String, Integer> cuenta = new TreeMap<>();
        for (Mob m : nivel.getEntitiesOfClass(Mob.class, mia.getBoundingBox().inflate(16))) {
            if (mia.distanceTo(m) >= 3.0F && !veMob(nivel, mia, m)) continue;
            cuenta.merge(m.getType().getDescription().getString() + (m instanceof Enemy ? " (hostil)" : ""), 1, Integer::sum);
        }
        if (cuenta.isEmpty()) return "ninguna criatura";
        List<String> partes = new ArrayList<>();
        cuenta.forEach((k, v) -> partes.add(v + " " + k));
        return String.join(", ", partes.subList(0, Math.min(6, partes.size())));
    }

    // Mientras se aplica una respuesta de la IA que ya habló, los mensajes predeterminados de las
    // acciones ("Voy a subir", "Bajo a por diamantes"...) no se dicen: serían una segunda Mía.
    // Se anotan en su memoria como resultado real para que la IA sepa qué pasó.
    private static boolean vozIA;
    private static MiaMemory.Data memVoz;

    static void decir(ServerPlayer owner, String texto) {
        if (vozIA) {
            if (memVoz != null) {
                memVoz.addCharla("(Resultado real: " + texto + ")");
            }
            return;
        }
        hablar(owner, texto);
    }

    private static void hablar(ServerPlayer owner, String texto) {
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
