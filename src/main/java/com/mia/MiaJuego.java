package com.mia;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Campaña completa: equipo de hierro -> portal al Nether -> varas de blaze -> perlas de ender ->
 * ojos de ender -> fortaleza -> portal del End -> cristales y dragón.
 *
 * No guarda "en qué paso va": cada segundo mira dónde está y qué lleva y decide lo siguiente, así que
 * sobrevive a morir, a recoger el botín y a que el jugador la interrumpa.
 */
final class MiaJuego {
    static final int OJOS = 12;
    private static final long LIMITE_FASE = 36000;   // 30 min en una misma fase y se rinde
    private static final long LIMITE_EQUIPO = 72000;
    private static final int[] GIROS = {0, 1, -1, 2, -2, 3, -3};

    private static final EquipmentSlot[] PIEZAS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final Item[][] BUENAS = {
        {Items.NETHERITE_HELMET, Items.DIAMOND_HELMET, Items.IRON_HELMET},
        {Items.NETHERITE_CHESTPLATE, Items.DIAMOND_CHESTPLATE, Items.IRON_CHESTPLATE},
        {Items.NETHERITE_LEGGINGS, Items.DIAMOND_LEGGINGS, Items.IRON_LEGGINGS},
        {Items.NETHERITE_BOOTS, Items.DIAMOND_BOOTS, Items.IRON_BOOTS}};

    static final class Estado {
        long ini, faseIni, equipoProx, espera;
        boolean equipoListo;
        String fase = "";
        int muertes0, intentosNether, cazas, giro;
        BlockPos portalNether;      // portal por el que bajó (en el Nether)
        BlockPos fortaleza, fortMeta, spawner;
        BlockPos fortin;            // fortaleza del End
        BlockPos marco;             // un marco del portal del End
        double angulo;
        long rondaIni, endIni, sinDragon;
        boolean dragonVisto;
        Mob dragon;
    }

    private MiaJuego() {}

    // ---------- arranque ----------

    /** ¿Ya puede empezar sola? (modo libre, pico de hierro y diamantes, Overworld, y aún no se pasó el juego). */
    static boolean alcanzaParaEmpezar(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner) {
        if (c.juego != null || !MiaManager.juegoAuto()) return false;
        if (mia.level().dimension() != Level.OVERWORLD) return false;
        if (MiaManager.memoria(owner).juegoHecho) return false;
        if (MiaMinar.mejorPico(mia) < 3) return false;
        if (MiaTunel.diamantes(mia) < 3 && !tiene(mia, Items.DIAMOND_PICKAXE)) return false;
        iniciar(c, mia, owner, mia.level().getServer().getTickCount());
        return true;
    }

    static void iniciar(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, long ahora) {
        Estado st = new Estado();
        st.ini = ahora;
        st.faseIni = ahora;
        st.muertes0 = MiaManager.memoria(owner).muertes;
        c.juego = st;
        c.modo = "free";
        c.tarea = null;
        c.nether = null;
        c.obra = null;
        c.viajes.clear();
        c.anclaY = MiaSubir.NADA;
        MiaManager.limpiarRuta(c);
        MiaManager.decir(owner, "Ya tengo pico de hierro y diamantes: me voy a pasar el juego. "
            + "Primero equipo, luego Nether, perlas, la fortaleza y el dragón. Dime \"para\" si quieres detenerme.");
    }

    // ---------- bucle ----------

    /** true si se ha ocupado del turno. */
    static boolean paso(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, MiaMemory.Data mem, long ahora) {
        Estado st = c.juego;
        if (st == null || c.tarea != null || c.nether != null) return false;
        ServerLevel nivel = (ServerLevel) mia.level();
        Level dim = nivel.dimension();

        if (mem.muertes - st.muertes0 >= 4) {
            fin(c, owner, st, "he muerto demasiadas veces en esto; mejor lo hablamos antes de seguir");
            return true;
        }
        if (ahora % 20 == 7) fabricarOjos(mia);

        // lo que suelta un blaze, un enderman... se recoge enseguida
        ItemEntity it = MiaManager.dropCercano(nivel, mia);
        if (it != null && interesa(it.getItem()) && MiaManager.recogerItem(c, mia, ahora, it)) return true;

        if (dim == Level.END) end(c, mia, owner, mem, st, nivel, ahora);
        else if (dim == Level.NETHER) nether(c, mia, owner, st, nivel, ahora);
        else overworld(c, mia, owner, mem, st, nivel, ahora);
        return true;
    }

    private static boolean interesa(ItemStack s) {
        return s.is(Items.BLAZE_ROD) || s.is(Items.BLAZE_POWDER) || s.is(Items.ENDER_PEARL)
            || s.is(Items.ENDER_EYE) || s.is(Items.DIAMOND) || s.is(Items.OBSIDIAN);
    }

    private static void fase(ServerPlayer owner, Estado st, String id, String texto, long ahora) {
        if (id.equals(st.fase)) return;
        st.fase = id;
        st.faseIni = ahora;
        MiaManager.decir(owner, texto);
    }

    private static boolean pasadoDeTiempo(Estado st, long ahora, long limite) {
        return ahora - st.faseIni > limite;
    }

    static void fin(MiaManager.Companion c, ServerPlayer owner, Estado st, String motivo) {
        c.juego = null;
        c.tarea = null;
        MiaManager.limpiarRuta(c);
        MiaManager.decir(owner, "Dejo lo de pasarme el juego: " + motivo + ".");
        MiaManager.memoria(owner).addSuceso("dejó la campaña (" + st.fase + "): " + motivo);
        MiaManager.guardarMemoria();
    }

    // ---------- inventario ----------

    private static int contar(MiaPlayer mia, Item item) {
        return MiaMinar.contar(mia, s -> s.is(item));
    }

    private static boolean tiene(MiaPlayer mia, Item item) {
        for (EquipmentSlot hueco : EquipmentSlot.values()) {
            if (mia.getItemBySlot(hueco).is(item)) return true;
        }
        return MiaObras.buscar(mia, item) >= 0;
    }

    private static boolean tieneAlguno(MiaPlayer mia, Item... lista) {
        for (Item i : lista) if (tiene(mia, i)) return true;
        return false;
    }

    private static boolean conArco(MiaPlayer mia) {
        return tiene(mia, Items.BOW) && contar(mia, Items.ARROW) >= 8;
    }

    /** Ojos que tiene + los que puede fabricar con lo que lleva. */
    private static int potencial(MiaPlayer mia) {
        int ojos = contar(mia, Items.ENDER_EYE), perlas = contar(mia, Items.ENDER_PEARL);
        int polvo = contar(mia, Items.BLAZE_POWDER) + 2 * contar(mia, Items.BLAZE_ROD);
        return ojos + Math.min(perlas, polvo);
    }

    private static void fabricarOjos(MiaPlayer mia) {
        int ojos = contar(mia, Items.ENDER_EYE);
        if (ojos >= OJOS) return;
        int perlas = contar(mia, Items.ENDER_PEARL);
        int polvo = contar(mia, Items.BLAZE_POWDER) + 2 * contar(mia, Items.BLAZE_ROD);
        int n = Math.min(perlas, polvo);
        if (n > 0) MiaCraft.fabricar(mia, Items.ENDER_EYE, Math.min(n, OJOS - ojos));
    }

    private static List<Mob> mobs(ServerLevel nivel, MiaPlayer mia, String tipo, double radio) {
        return nivel.getEntitiesOfClass(Mob.class, mia.getBoundingBox().inflate(radio),
            m -> m.isAlive() && BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).getPath().equals(tipo));
    }

    private static Mob masCercano(ServerLevel nivel, MiaPlayer mia, String tipo, double radio) {
        return mobs(nivel, mia, tipo, radio).stream().min(Comparator.comparingDouble(m -> m.distanceToSqr(mia))).orElse(null);
    }

    private static double horizontal(MiaPlayer mia, BlockPos p) {
        return Math.hypot(p.getX() + 0.5 - mia.getX(), p.getZ() + 0.5 - mia.getZ());
    }

    private static BlockPos parse(String s) {
        if (s == null) return null;
        try {
            String[] t = s.trim().split("[ ,]+");
            return new BlockPos(Integer.parseInt(t[0]), Integer.parseInt(t[1]), Integer.parseInt(t[2]));
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- viajar lejos ----------

    /** Camina hacia 'destino' a tramos de unos 28 bloques (el buscador de caminos solo ve 40). */
    private static int viajar(MiaManager.Companion c, MiaPlayer mia, Estado st, BlockPos destino, long ahora) {
        ServerLevel nivel = (ServerLevel) mia.level();
        BlockPos aqui = mia.blockPosition();
        double dx = destino.getX() - aqui.getX(), dz = destino.getZ() - aqui.getZ();
        double d = Math.hypot(dx, dz);
        if (d <= 3) {
            st.giro = 0;
            return MiaManager.LLEGO;
        }
        double paso = Math.min(d, 28);
        double ang = Math.atan2(dz, dx) + GIROS[st.giro % GIROS.length] * 0.7;
        int x = aqui.getX() + (int) Math.round(Math.cos(ang) * paso);
        int z = aqui.getZ() + (int) Math.round(Math.sin(ang) * paso);
        int y = aqui.getY();
        if (nivel.dimension() == Level.OVERWORLD && nivel.hasChunkAt(new BlockPos(x, y, z))) {
            y = nivel.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        }
        BlockPos hint = new BlockPos(x, y, z);
        int r = MiaManager.navegar(c, mia, ahora, hint,
            p -> Math.abs(p.getX() - x) + Math.abs(p.getZ() - z) <= 2 && Math.abs(p.getY() - hint.getY()) <= 8, d > 12);
        if (r == MiaManager.SIN_RUTA || c.atasco >= 3) {
            st.giro++;
            c.atasco = 0;
            MiaManager.limpiarRuta(c);
        }
        return r;
    }

    // ================= OVERWORLD =================

    private static void overworld(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, MiaMemory.Data mem,
                                  Estado st, ServerLevel nivel, long ahora) {
        if (potencial(mia) < OJOS) {
            fase(owner, st, "equipo", "Primero equiparme bien: espada, armadura de hierro, escudo, comida y bloques.", ahora);
            if (pasadoDeTiempo(st, ahora, LIMITE_EQUIPO)) {
                fin(c, owner, st, "no consigo reunir el equipo");
                return;
            }
            if (equipo(c, mia, st, ahora)) return;
            irAlNether(c, mia, owner, mem, st, ahora);
            return;
        }
        fortin(c, mia, owner, mem, st, nivel, ahora);
    }

    /** true si ha empezado una tarea para conseguir algo que le falta. */
    private static boolean equipo(MiaManager.Companion c, MiaPlayer mia, Estado st, long ahora) {
        if (ahora < st.equipoProx) return !st.equipoListo; // revisando: espera quieta; listo: sigue con lo siguiente
        st.equipoListo = false;
        st.equipoProx = ahora + 40;
        if (!tieneAlguno(mia, Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD) && conseguir(c, mia, Items.IRON_SWORD)) return true;
        if (MiaMinar.mejorPico(mia) < 3 && conseguir(c, mia, Items.IRON_PICKAXE)) return true;
        for (int k = 0; k < PIEZAS.length; k++) {
            if (!tieneAlguno(mia, BUENAS[k]) && conseguir(c, mia, BUENAS[k][2])) return true;
        }
        if (!tiene(mia, Items.SHIELD) && conseguir(c, mia, Items.SHIELD)) return true;
        if (!tiene(mia, Items.BOW)) MiaCraft.fabricar(mia, Items.BOW, 1);
        if (MiaVida.comida(mia) < 6 && st.cazas++ < 4) {
            MiaVida.empezarCaza(c, ahora);
            return true;
        }
        if (contar(mia, Items.COBBLESTONE) < 48 && conseguir(c, mia, Items.COBBLESTONE)) return true;
        st.equipoListo = true;
        st.equipoProx = ahora + 400;
        return false;
    }

    private static boolean conseguir(MiaManager.Companion c, MiaPlayer mia, Item item) {
        if (MiaCraft.fabricar(mia, item, 1) > 0) return false; // ya lo tiene: sigue con lo siguiente
        return MiaRecursos.empezar(c, item);
    }

    private static void irAlNether(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, MiaMemory.Data mem,
                                   Estado st, long ahora) {
        fase(owner, st, "portal", "Voy a por el Nether: portal de obsidiana.", ahora);
        BlockPos conocido = parse(mem.lugares.get("portal al Nether"));
        if (conocido != null && horizontal(mia, conocido) > 20) {
            viajar(c, mia, st, conocido, ahora);
            return;
        }
        if (++st.intentosNether > 3) {
            fin(c, owner, st, "no consigo entrar al Nether (me faltan obsidiana o mechero)");
            return;
        }
        String error = MiaNether.iniciar(c, mia, ahora);
        if (error != null) fin(c, owner, st, error);
    }

    // ---------- fortaleza del End ----------

    private static BlockPos localizarFortin(ServerLevel nivel, BlockPos desde) {
        return nivel.findNearestMapStructure(StructureTags.EYE_OF_ENDER_LOCATED, desde, 100, false);
    }

    private static void fortin(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, MiaMemory.Data mem,
                               Estado st, ServerLevel nivel, long ahora) {
        fase(owner, st, "fortin", "¡Tengo los ojos de ender! Voy a buscar la fortaleza.", ahora);
        if (!conArco(mia) && !tiene(mia, Items.BOW)) {
            MiaCraft.fabricar(mia, Items.BOW, 1);
            if (!tiene(mia, Items.BOW)) {
                fin(c, owner, st, "para los cristales del End necesito un arco y flechas: ponlos en mi mochila y dime \"pasate el juego\"");
                return;
            }
        }
        if (contar(mia, Items.ARROW) < 8) {
            fin(c, owner, st, "me faltan flechas (necesito al menos 8) para los cristales del End");
            return;
        }
        if (pasadoDeTiempo(st, ahora, LIMITE_FASE * 2)) {
            fin(c, owner, st, "no encuentro el portal del End");
            return;
        }
        if (st.fortin == null) {
            BlockPos f = localizarFortin(nivel, mia.blockPosition());
            if (f == null) {
                fin(c, owner, st, "no localizo ninguna fortaleza cerca");
                return;
            }
            st.fortin = f;
            mem.lugares.put("fortaleza del End", f.getX() + " ~ " + f.getZ());
            MiaManager.guardarMemoria();
        }
        if (ahora % 40 == 0 && horizontal(mia, st.fortin) < 60) st.marco = buscarMarco(nivel, mia.blockPosition());
        if (st.marco != null) {
            marcos(c, mia, owner, st, nivel, ahora);
            return;
        }
        if (horizontal(mia, st.fortin) > 14) {
            viajar(c, mia, st, new BlockPos(st.fortin.getX(), mia.getBlockY(), st.fortin.getZ()), ahora);
            return;
        }
        cavar(c, mia, st, nivel, ahora);
    }

    private static BlockPos buscarMarco(ServerLevel nivel, BlockPos base) {
        BlockPos mejor = null;
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-20, -24, -20), base.offset(20, 12, 20))) {
            if (!nivel.hasChunkAt(p) || !nivel.getBlockState(p).is(Blocks.END_PORTAL_FRAME)) continue;
            if (mejor == null || p.distSqr(base) < mejor.distSqr(base)) mejor = p.immutable();
        }
        return mejor;
    }

    /** Escalera hacia abajo hacia el centro de la fortaleza; más abajo de y=-20 sigue en horizontal. */
    private static void cavar(MiaManager.Companion c, MiaPlayer mia, Estado st, ServerLevel nivel, long ahora) {
        BlockPos f = st.fortin;
        double dx = f.getX() + 0.5 - mia.getX(), dz = f.getZ() + 0.5 - mia.getZ();
        Direction base = Math.abs(dx) >= Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST)
            : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
        Direction dir = base;
        for (int i = 0; i < Math.floorMod(st.giro, 4); i++) dir = dir.getClockWise();
        int dy = mia.getBlockY() > -20 ? -1 : 0;
        if (!avanzar(c, mia, nivel, dir, dy, ahora)) {
            st.giro++;     // bloqueada (lava, agua o roca imposible): prueba otro rumbo
            MiaManager.limpiarRuta(c);
        }
    }

    /** Un paso de túnel: pica lo que estorba y avanza. false si no se puede seguir por ahí. */
    private static boolean avanzar(MiaManager.Companion c, MiaPlayer mia, ServerLevel nivel, Direction dir, int dy, long ahora) {
        BlockPos pies = mia.blockPosition();
        BlockPos delante = pies.relative(dir);
        BlockPos[] cavar = dy < 0 ? new BlockPos[]{delante.above(), delante, delante.below()}
            : new BlockPos[]{delante.above(), delante};
        for (BlockPos p : cavar) {
            BlockState s = nivel.getBlockState(p);
            if (!s.getFluidState().isEmpty()) return false;
            if (s.getCollisionShape(nivel, p).isEmpty()) continue;
            if (!MiaMinar.puede(mia, nivel, p) || !MiaSubir.segura(c, nivel, p)) return false;
            MiaManager.equiparMano(mia, MiaMinar.PICOS);
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(p));
            MiaObras.picar(c, nivel, p, ahora);
            return true;
        }
        if (dy < 0 && MiaPuente.caida(nivel, delante)) return false; // lava o caída grande abajo
        mia.caminarHacia(Vec3.atBottomCenterOf(delante), false);
        return true;
    }

    private static void marcos(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, Estado st,
                               ServerLevel nivel, long ahora) {
        fase(owner, st, "marcos", "¡He encontrado el portal del End! Pongo los ojos.", ahora);
        BlockPos centro = st.marco;
        BlockPos abierto = null;
        BlockPos libre = null;
        for (BlockPos p : BlockPos.betweenClosed(centro.offset(-8, -3, -8), centro.offset(8, 3, 8))) {
            BlockState s = nivel.getBlockState(p);
            if (s.is(Blocks.END_PORTAL) && abierto == null) abierto = p.immutable();
            if (s.is(Blocks.END_PORTAL_FRAME) && !s.getValue(EndPortalFrameBlock.HAS_EYE)
                    && (libre == null || p.distSqr(mia.blockPosition()) < libre.distSqr(mia.blockPosition()))) {
                libre = p.immutable();
            }
        }
        if (abierto != null) {
            entrarEnd(c, mia, abierto, ahora);
            return;
        }
        if (libre == null) { // sin marcos vacíos y sin portal: algo raro
            st.marco = null;
            return;
        }
        if (contar(mia, Items.ENDER_EYE) == 0) {
            fin(c, owner, st, "se me acabaron los ojos de ender antes de completar el portal");
            return;
        }
        BlockPos f = libre;
        Vec3 cara = Vec3.atCenterOf(f).add(0, 0.5, 0), ojos = mia.getEyePosition();
        if (ojos.distanceToSqr(cara) > 9.0 || !MiaRuta.ver(nivel, ojos, cara.add(0, 0.2, 0))) {
            MiaManager.navegar(c, mia, ahora, f,
                p -> p.distSqr(f) >= 2 && p.distSqr(f) <= 9 && Math.abs(p.getY() - f.getY()) <= 1, false);
            return;
        }
        if (ahora < st.espera) return;
        st.espera = ahora + 8;
        InteractionHand mano;
        if (mia.getMainHandItem().is(Items.ENDER_EYE)) mano = InteractionHand.MAIN_HAND;
        else if (mia.getOffhandItem().is(Items.ENDER_EYE)) mano = InteractionHand.OFF_HAND;
        else {
            int j = MiaObras.buscar(mia, Items.ENDER_EYE);
            if (j >= 0) MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
            return;
        }
        if (mia.isUsingItem()) mia.stopUsingItem();
        mia.lookAt(EntityAnchorArgument.Anchor.EYES, cara);
        mia.gameMode.useItemOn(mia, nivel, mia.getItemInHand(mano), mano, new BlockHitResult(cara, Direction.UP, f, false));
        mia.brazo(mano);
    }

    private static void entrarEnd(MiaManager.Companion c, MiaPlayer mia, BlockPos portal, long ahora) {
        Vec3 meta = Vec3.atCenterOf(portal);
        double d = Math.hypot(meta.x - mia.getX(), meta.z - mia.getZ());
        if (d > 5) {
            MiaManager.navegar(c, mia, ahora, portal, p -> Math.hypot(p.getX() + 0.5 - meta.x, p.getZ() + 0.5 - meta.z) <= 4
                && Math.abs(p.getY() - portal.getY()) <= 2, false);
            return;
        }
        mia.saltarHueco(meta, true); // salta al portal aunque debajo haya caída
    }

    // ================= NETHER =================

    private static void nether(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, Estado st,
                               ServerLevel nivel, long ahora) {
        if (st.portalNether == null) st.portalNether = portalCerca(nivel, mia, 24);
        int ojos = contar(mia, Items.ENDER_EYE);
        int falta = Math.max(0, OJOS - ojos);
        int polvo = contar(mia, Items.BLAZE_POWDER) + 2 * contar(mia, Items.BLAZE_ROD);
        int perlas = contar(mia, Items.ENDER_PEARL);
        if (pasadoDeTiempo(st, ahora, LIMITE_FASE)) {
            fin(c, owner, st, "se me está haciendo muy largo el Nether");
            return;
        }
        if (polvo < falta) {
            fase(owner, st, "blazes", "Estoy en el Nether: busco la fortaleza para las varas de blaze.", ahora);
            blazes(c, mia, st, nivel, ahora);
        } else if (perlas < falta) {
            fase(owner, st, "perlas", "Ya tengo varas. Ahora perlas de ender: a cazar endermans.", ahora);
            perlas(c, mia, st, nivel, ahora);
        } else {
            fase(owner, st, "volver", "Tengo todo para los ojos de ender. Vuelvo al Overworld.", ahora);
            volver(c, mia, owner, st, nivel, ahora);
        }
    }

    private static BlockPos portalCerca(ServerLevel nivel, MiaPlayer mia, int radio) {
        BlockPos base = mia.blockPosition(), mejor = null;
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-radio, -8, -radio), base.offset(radio, 8, radio))) {
            if (!nivel.hasChunkAt(p) || !nivel.getBlockState(p).is(Blocks.NETHER_PORTAL)) continue;
            if (mejor == null || p.distSqr(base) < mejor.distSqr(base)) mejor = p.immutable();
        }
        return mejor;
    }

    /** Busca un bloque cada 3 casillas (rápido) y devuelve todos los que encuentra. */
    private static List<BlockPos> buscarGrueso(ServerLevel nivel, BlockPos base, net.minecraft.world.level.block.Block bloque, int radio) {
        List<BlockPos> hallados = new ArrayList<>();
        for (int x = -radio; x <= radio; x += 3) {
            for (int z = -radio; z <= radio; z += 3) {
                for (int y = -16; y <= 24; y += 2) {
                    BlockPos p = base.offset(x, y, z);
                    if (nivel.hasChunkAt(p) && nivel.getBlockState(p).is(bloque)) hallados.add(p);
                }
            }
        }
        return hallados;
    }

    private static void blazes(MiaManager.Companion c, MiaPlayer mia, Estado st, ServerLevel nivel, long ahora) {
        Mob blaze = masCercano(nivel, mia, "blaze", 48);
        if (blaze != null) {
            double rango = conArco(mia) ? 14.0 : 5.0;
            if (mia.distanceTo(blaze) > rango) {
                BlockPos h = blaze.blockPosition();
                MiaManager.navegar(c, mia, ahora, h,
                    p -> p.distSqr(h) <= rango * rango && Math.abs(p.getY() - h.getY()) <= 4, false);
            } else {
                mia.lookAt(EntityAnchorArgument.Anchor.EYES, blaze.getEyePosition());
            }
            return;
        }
        if (ahora % 60 == 3) {
            List<BlockPos> ladrillos = buscarGrueso(nivel, mia.blockPosition(), Blocks.NETHER_BRICKS, 54);
            if (!ladrillos.isEmpty()) {
                st.fortaleza = ladrillos.get(0);
                List<BlockPos> sp = buscarGrueso(nivel, mia.blockPosition(), Blocks.SPAWNER, 54);
                st.spawner = sp.isEmpty() ? null : sp.get(0);
                if (st.fortMeta == null || horizontal(mia, st.fortMeta) < 4) {
                    st.fortMeta = ladrillos.get(ThreadLocalRandom.current().nextInt(ladrillos.size()));
                }
            }
        }
        if (st.fortaleza == null) {
            if (c.exploraIntentos > 8) c.exploraIntentos = 0; // explorar() se rinde a los 10 tramos; aquí no
            MiaManager.explorar(c, mia, ahora);
            return;
        }
        if (st.spawner != null) { // espera junto al generador: los blazes salen solos
            BlockPos s = st.spawner;
            if (horizontal(mia, s) > 8) {
                viajar(c, mia, st, s, ahora);
            } else {
                mia.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(s));
            }
            return;
        }
        BlockPos meta = st.fortMeta != null ? st.fortMeta : st.fortaleza;
        if (viajar(c, mia, st, meta, ahora) == MiaManager.LLEGO) st.fortMeta = null; // elige otro rincón
    }

    private static void perlas(MiaManager.Companion c, MiaPlayer mia, Estado st, ServerLevel nivel, long ahora) {
        Mob e = masCercano(nivel, mia, "enderman", 40);
        if (e != null) {
            if (ahora % 10 == 0) MiaManager.equiparMano(mia, MiaManager.ARMAS);
            double d = mia.distanceTo(e);
            if (d <= 3.0) {
                mia.lookAt(EntityAnchorArgument.Anchor.EYES, e.getEyePosition());
                if (mia.getAttackStrengthScale(0.5F) >= 1.0F) {
                    mia.attack(e);
                    mia.brazo(InteractionHand.MAIN_HAND);
                }
            } else {
                BlockPos h = e.blockPosition();
                MiaManager.navegar(c, mia, ahora, h, p -> p.distSqr(h) <= 6 && Math.abs(p.getY() - h.getY()) <= 2, false);
            }
            return;
        }
        if (c.exploraIntentos > 8) c.exploraIntentos = 0;
        MiaManager.explorar(c, mia, ahora);
    }

    private static void volver(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, Estado st,
                               ServerLevel nivel, long ahora) {
        BlockPos meta = portalCerca(nivel, mia, 40);
        if (meta == null) {
            if (st.portalNether != null && horizontal(mia, st.portalNether) > 20) {
                viajar(c, mia, st, st.portalNether, ahora);
            } else {
                fin(c, owner, st, "no encuentro el portal para volver (¿se destruyó?). Ayúdame a salir del Nether");
            }
            return;
        }
        BlockPos m = meta;
        MiaManager.navegar(c, mia, ahora, m, p -> p.equals(m), false); // al llegar se queda dentro hasta que el portal la lleve
    }

    // ================= END =================

    private static void end(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, MiaMemory.Data mem,
                            Estado st, ServerLevel nivel, long ahora) {
        if (st.endIni == 0) st.endIni = ahora;
        fase(owner, st, "end", "¡Estoy en el End! Cristales primero, luego el dragón.", ahora);
        if (pasadoDeTiempo(st, ahora, LIMITE_FASE)) {
            fin(c, owner, st, "el dragón me está durando demasiado");
            return;
        }
        if (ahora % 10 == 0) st.dragon = masCercano(nivel, mia, "ender_dragon", 200);
        int cristales = MiaArco.cristales(mia);
        if (st.dragon != null && st.dragon.isAlive()) {
            st.dragonVisto = true;
            st.sinDragon = 0;
        } else if (st.dragonVisto && cristales == 0 && ++st.sinDragon > 200) {
            victoria(c, owner, mem);
            return;
        }
        double dc = Math.hypot(mia.getX(), mia.getZ());
        if (dc > 75) { // sigue en la plataforma de llegada: puente de bloques hasta la isla
            BlockPos meta = new BlockPos(0, mia.getBlockY(), 0);
            if (MiaPuente.puente(mia, meta, MiaManager.materialesInfinitos())) return;
            mia.caminarHacia(Vec3.atBottomCenterOf(meta), false);
            return;
        }
        if (cristales > 0) {
            rondaCristales(c, mia, st, nivel, ahora);
            return;
        }
        // sin cristales: junto a la fuente, esperando al dragón (cuando se posa, lo golpea)
        BlockPos h = new BlockPos(0, nivel.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0), 0);
        MiaManager.navegar(c, mia, ahora, h, p -> Math.hypot(p.getX(), p.getZ()) <= 7 && Math.abs(p.getY() - h.getY()) <= 6, false);
    }

    /** Da la vuelta a la isla a unos 28 bloques del centro para ver (y disparar a) los cristales de los pilares. */
    private static void rondaCristales(MiaManager.Companion c, MiaPlayer mia, Estado st, ServerLevel nivel, long ahora) {
        int x = (int) Math.round(Math.cos(st.angulo) * 28), z = (int) Math.round(Math.sin(st.angulo) * 28);
        int y = nivel.hasChunkAt(new BlockPos(x, 64, z)) ? nivel.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) : mia.getBlockY();
        BlockPos h = new BlockPos(x, y, z);
        if (st.rondaIni == 0) st.rondaIni = ahora;
        int r = MiaManager.navegar(c, mia, ahora, h,
            p -> Math.abs(p.getX() - x) + Math.abs(p.getZ() - z) <= 3 && Math.abs(p.getY() - h.getY()) <= 6, false);
        if (r == MiaManager.LLEGO || ahora - st.rondaIni > 500 || c.atasco >= 4) {
            st.angulo += 0.6;
            st.rondaIni = 0;
            c.atasco = 0;
            MiaManager.limpiarRuta(c);
        }
    }

    private static void victoria(MiaManager.Companion c, ServerPlayer owner, MiaMemory.Data mem) {
        c.juego = null;
        c.modo = "stay";
        mem.juegoHecho = true;
        mem.addSuceso("derrotó al dragón del End");
        mem.addNota("me pasé el juego: derroté al dragón del End");
        MiaManager.guardarMemoria();
        c.evento = "acabas de derrotar al Ender Dragon: te has pasado el juego";
        c.ultimoPensar = 0;
        MiaManager.decir(owner, "¡El dragón ha caído! Me he pasado el juego. Me quedo aquí esperando.");
    }
}
