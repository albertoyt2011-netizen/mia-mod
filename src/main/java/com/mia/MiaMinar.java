package com.mia;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** Minar: elige la herramienta buena para cada bloque (piedra, menas, tierra, madera...) y pica cualquier bloque. */
final class MiaMinar {
    static final Item[] PICOS = {Items.NETHERITE_PICKAXE, Items.DIAMOND_PICKAXE, Items.IRON_PICKAXE,
        Items.STONE_PICKAXE, Items.GOLDEN_PICKAXE, Items.WOODEN_PICKAXE};
    private static final Item[] HACHAS = {Items.NETHERITE_AXE, Items.DIAMOND_AXE, Items.IRON_AXE, Items.STONE_AXE,
        Items.GOLDEN_AXE, Items.WOODEN_AXE};
    private static final Item[] PALAS = {Items.NETHERITE_SHOVEL, Items.DIAMOND_SHOVEL, Items.IRON_SHOVEL,
        Items.STONE_SHOVEL, Items.GOLDEN_SHOVEL, Items.WOODEN_SHOVEL};
    private static final Item[] AZADAS = {Items.NETHERITE_HOE, Items.DIAMOND_HOE, Items.IRON_HOE, Items.STONE_HOE,
        Items.GOLDEN_HOE, Items.WOODEN_HOE};
    private static final Item[] TIJERAS = {Items.SHEARS};
    private static final Item[] ESPADAS = {Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD,
        Items.STONE_SWORD, Items.GOLDEN_SWORD, Items.WOODEN_SWORD};

    /** Bloques que no se tocan nunca. */
    private static final Set<String> PROHIBIDOS = Set.of("bedrock", "barrier", "light", "command_block",
        "chain_command_block", "repeating_command_block", "structure_block", "jigsaw", "spawner", "tnt",
        "end_portal_frame", "end_portal", "nether_portal", "moving_piston", "reinforced_deepslate");

    private MiaMinar() {}

    // ---------- herramientas ----------

    /** Nivel de pico necesario para sacar algo de ese bloque (0 = no hace falta pico). */
    static int nivelPico(BlockState s) {
        if (!s.is(BlockTags.MINEABLE_WITH_PICKAXE)) return 0;
        if (s.is(BlockTags.NEEDS_DIAMOND_TOOL)) return 4;
        if (s.is(BlockTags.NEEDS_IRON_TOOL)) return 3;
        if (s.is(BlockTags.NEEDS_STONE_TOOL)) return 2;
        return 1;
    }

    private static int rangoPico(ItemStack s) {
        if (s.isEmpty()) return 0;
        if (s.is(Items.NETHERITE_PICKAXE) || s.is(Items.DIAMOND_PICKAXE)) return 4;
        if (s.is(Items.IRON_PICKAXE)) return 3;
        if (s.is(Items.STONE_PICKAXE)) return 2;
        if (s.is(Items.GOLDEN_PICKAXE) || s.is(Items.WOODEN_PICKAXE)) return 1;
        return 0;
    }

    /** El mejor pico que lleva encima (0 = ninguno). */
    static int mejorPico(MiaPlayer mia) {
        int mejor = rangoPico(mia.getMainHandItem());
        var inv = mia.getInventory();
        for (int i = 0; i < 36; i++) mejor = Math.max(mejor, rangoPico(inv.getItem(i)));
        return mejor;
    }

    /** Pico que le falta para picar ese nivel de bloque, o null si ya tiene uno que sirve. */
    static Item picoQueFalta(MiaPlayer mia, int nivel) {
        if (mejorPico(mia) >= nivel) return null;
        return switch (nivel) {
            case 1 -> Items.WOODEN_PICKAXE;
            case 2 -> Items.STONE_PICKAXE;
            case 3 -> Items.IRON_PICKAXE;
            case 4 -> Items.DIAMOND_PICKAXE;
            default -> null;
        };
    }

    /** Herramienta que conviene llevar en la mano para picar ese bloque. */
    static Item[] herramienta(BlockState s) {
        if (s.is(BlockTags.MINEABLE_WITH_PICKAXE)) return PICOS;
        if (s.is(BlockTags.MINEABLE_WITH_AXE)) return HACHAS;
        if (s.is(BlockTags.MINEABLE_WITH_SHOVEL)) return PALAS;
        if (s.is(BlockTags.MINEABLE_WITH_HOE)) return AZADAS;
        if (s.is(BlockTags.LEAVES) || s.is(BlockTags.WOOL)) return TIJERAS;
        if (s.is(Blocks.COBWEB) || s.is(Blocks.BAMBOO) || s.is(Blocks.MELON) || s.is(Blocks.PUMPKIN)) return ESPADAS;
        return null;
    }

    /** Se pone en la mano la mejor herramienta que tenga para ese bloque. */
    static void equiparPara(MiaPlayer mia, ServerLevel mundo, BlockPos pos) {
        Item[] lista = herramienta(mundo.getBlockState(pos));
        if (lista != null) MiaManager.equiparMano(mia, lista);
    }

    /** true si tiene con qué picar ese bloque y sacar lo que suelta. */
    static boolean puede(MiaPlayer mia, ServerLevel mundo, BlockPos pos) {
        if (!mundo.hasChunkAt(pos)) return false;
        BlockState s = mundo.getBlockState(pos);
        if (s.isAir() || !s.getFluidState().isEmpty()) return false;
        String id = BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
        if (PROHIBIDOS.contains(id) || id.endsWith("_portal") || id.endsWith("_command_block")) return false;
        int nivel = nivelPico(s);
        if (nivel > 0 && mejorPico(mia) < nivel) return false;
        if (s.requiresCorrectToolForDrops() && nivel > 0 && mejorPico(mia) < nivel) return false;
        return s.getDestroyProgress(mia, mundo, pos) > 0.0F;
    }

    // ---------- qué bloques busca cada tarea ----------

    static boolean vale(BlockState s, String filtro) {
        if (s.isAir() || !s.getFluidState().isEmpty()) return false;
        String id = BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
        if (PROHIBIDOS.contains(id)) return false;
        if (filtro == null || filtro.isBlank() || filtro.equals("todo")) return true;
        if (filtro.equals("piedra")) {
            return id.equals("stone") || id.equals("deepslate") || id.equals("cobblestone")
                || id.equals("cobbled_deepslate") || id.equals("andesite") || id.equals("diorite")
                || id.equals("granite") || id.equals("tuff") || id.equals("calcite");
        }
        if (filtro.equals("mena")) return id.endsWith("_ore");
        if (filtro.equals("madera")) return s.is(BlockTags.LOGS);
        if (filtro.equals("tierra")) return s.is(BlockTags.DIRT) || s.is(Blocks.GRAVEL) || s.is(Blocks.SAND) || s.is(Blocks.CLAY);
        return id.equals(filtro) || id.endsWith("_" + filtro);
    }

    // ---------- tarea "minar" ----------

    /** Empieza a minar bloques de ese tipo (null = cualquiera). */
    static void iniciar(MiaManager.Companion c, String filtro, int cupo) {
        c.tarea = "minar";
        c.minaQue = filtro == null || filtro.isBlank() ? "todo" : filtro;
        c.minaCupo = cupo;
        c.minados = 0;
        c.minaIni = 0;
        c.objetivo = null;
        c.progreso = 0;
        c.ignorados.clear();
        c.exploraMeta = null;
        c.exploraIntentos = 0;
        MiaManager.limpiarRuta(c);
    }

    static void minar(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, long ahora) {
        ServerLevel mundo = (ServerLevel) mia.level();
        if (c.minaIni == 0) c.minaIni = ahora;
        if (c.minados >= c.minaCupo) {
            // antes de acabar: recoge lo que soltó el último bloque (antes se lo dejaba atrás)
            ItemEntity resto = c.objetivo == null && ahora < c.recogerHasta ? MiaManager.dropCercano(mundo, mia) : null;
            if (resto != null && MiaManager.recogerItem(c, mia, ahora, resto)) return;
            if (ahora % 10 != 0) return;
            // si es una veta de menas y quedan más pegadas, las termina todas
            if ("mena".equals(c.minaQue) && c.minados < 48) {
                BlockPos mas = visible(c, mundo, mia);
                if (mas != null && mas.distSqr(mia.blockPosition()) <= 100) c.minaCupo = c.minados + 1;
            }
            if (c.minados >= c.minaCupo) {
                MiaManager.terminarTarea(c, "has minado " + c.minados + " bloques");
                return;
            }
        }
        if (ahora - c.minaIni > 6000) { // 5 minutos sin dar acabado a la tarea
            MiaManager.terminarTarea(c, "has dejado de minar por ahora");
            return;
        }
        if (c.objetivo != null) {
            BlockState est = mundo.getBlockState(c.objetivo);
            if (est.isAir() || !vale(est, c.minaQue) || !puede(mia, mundo, c.objetivo)
                    || !MiaSubir.segura(c, mundo, c.objetivo)) {
                c.objetivo = null;
                c.progreso = 0;
            }
        }

        // recoge lo que cayó del último bloque
        if (c.objetivo == null && ahora < c.recogerHasta) {
            ItemEntity it = MiaManager.dropCercano(mundo, mia);
            if (it != null && MiaManager.recogerItem(c, mia, ahora, it)) return;
        }

        if (c.objetivo == null) {
            if (ahora % 10 == 0) {
                BlockPos b = visible(c, mundo, mia);
                if (b != null) {
                    c.objetivo = b;
                    c.progreso = 0;
                    c.intentosArbol = 0;
                    c.exploraMeta = null;
                    c.exploraIntentos = 0;
                    MiaManager.limpiarRuta(c);
                }
            }
            if (c.objetivo == null) {
                MiaManager.explorar(c, mia, ahora);
                return;
            }
        }

        if (c.estorbo != null) { // algo le cierra el paso
            Vec3 e = Vec3.atCenterOf(c.estorbo);
            if (mundo.getBlockState(c.estorbo).isAir() || mia.getEyePosition().distanceToSqr(e) > 20) {
                c.estorbo = null;
            } else {
                mia.lookAt(EntityAnchorArgument.Anchor.EYES, e);
                if (MiaObras.picar(c, mundo, c.estorbo, ahora)) c.estorbo = null;
                return;
            }
        }

        BlockPos pos = c.objetivo;
        Vec3 centro = Vec3.atCenterOf(pos), ojos = mia.getEyePosition();
        if (ojos.distanceToSqr(centro) <= 16.0 && MiaRuta.ver(mundo, ojos, centro)) {
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, centro);
            BlockHitResult golpe = mundo.clip(new ClipContext(ojos, centro,
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mia));
            if (golpe.getType() != HitResult.Type.MISS && !golpe.getBlockPos().equals(pos)) {
                if (MiaSubir.segura(c, mundo, golpe.getBlockPos())) {
                    MiaObras.picar(c, mundo, golpe.getBlockPos(), ahora);
                } else {
                    c.ignorados.add(pos);
                    c.objetivo = null;
                }
                return;
            }
            if (MiaObras.picar(c, mundo, pos, ahora)) {
                c.minados++;
                c.objetivo = null;
                c.recogerHasta = ahora + 100;
            }
            return;
        }

        int r = MiaManager.navegar(c, mia, ahora, pos, p -> MiaManager.alcanza(mundo, p, centro), false);
        if (r == MiaManager.SIN_RUTA || c.atasco >= 4) {
            c.atasco = 0;
            c.estorbo = buscarEstorbo(mia, mundo);
            if (c.estorbo == null && ++c.intentosArbol > 3) {
                c.ignorados.add(pos);
                c.objetivo = null;
                MiaManager.limpiarRuta(c);
            }
        } else if (r == MiaManager.LLEGO) {
            MiaManager.limpiarRuta(c);
            if (++c.intentosArbol > 5) {
                c.ignorados.add(pos);
                c.objetivo = null;
            }
        }
    }

    /** El bloque más cercano del tipo pedido que ve y puede picar. */
    private static BlockPos visible(MiaManager.Companion c, ServerLevel mundo, MiaPlayer mia) {
        BlockPos base = mia.blockPosition();
        List<BlockPos> lista = new ArrayList<>();
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-16, -8, -16), base.offset(16, 8, 16))) {
            BlockState s = mundo.getBlockState(p);
            if (!vale(s, c.minaQue) || c.ignorados.contains(p)) continue;
            String sitio = p.getX() + " " + p.getY() + " " + p.getZ() + " ";
            if (c.registro != null && c.registro.stream().anyMatch(t -> t.startsWith(sitio))) continue;
            lista.add(p.immutable());
        }
        lista.sort(Comparator.comparingDouble(p -> p.distSqr(base)));
        int n = 0;
        for (BlockPos p : lista) {
            // lo caro se comprueba solo en los más cercanos, para no frenar el servidor
            if (!MiaSubir.segura(c, mundo, p) || !puede(mia, mundo, p)) continue;
            if (++n > 70) break;
            if (MiaRuta.ver(mundo, mia.getEyePosition(), Vec3.atCenterOf(p))) return p;
        }
        return null;
    }

    /** Pica el bloque que la separa de un punto (un objeto encajonado, por ejemplo). false si no puede. */
    static boolean abrirHacia(MiaManager.Companion c, MiaPlayer mia, ServerLevel mundo, Vec3 destino, long ahora) {
        Vec3 ojos = mia.getEyePosition();
        BlockHitResult g = mundo.clip(new ClipContext(ojos, destino, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mia));
        if (g.getType() == HitResult.Type.MISS) return false;
        BlockPos p = g.getBlockPos();
        if (ojos.distanceToSqr(Vec3.atCenterOf(p)) > 16.0 || !puede(mia, mundo, p) || !MiaSubir.segura(c, mundo, p)) return false;
        mia.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(p));
        MiaObras.picar(c, mundo, p, ahora);
        return true;
    }

    /** Tierra, hojas o grava que le impiden llegar al bloque. */
    private static BlockPos buscarEstorbo(MiaPlayer mia, ServerLevel mundo) {
        Vec3 dir = mia.getLookAngle();
        for (int dy = 0; dy <= 1; dy++) {
            BlockPos p = BlockPos.containing(mia.getX() + dir.x * 0.9, mia.getY() + dy, mia.getZ() + dir.z * 0.9);
            BlockState s = mundo.getBlockState(p);
            if (!s.isAir() && s.getCollisionShape(mundo, p).isEmpty()) continue;
            if (s.is(BlockTags.LEAVES) || s.is(Blocks.DIRT) || s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.GRAVEL)
                    || s.is(Blocks.SAND) || s.is(Blocks.TALL_GRASS) || s.is(Blocks.SHORT_GRASS)) return p;
        }
        return null;
    }

    // ---------- modo libre: que progrese ella sola ----------

    static int contar(MiaPlayer mia, Predicate<ItemStack> cual) {
        int n = 0;
        var inv = mia.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && cual.test(s)) n += s.getCount();
        }
        return n;
    }

    /** En modo libre se busca la vida: madera, pico, piedra, menas y mejor equipo. */
    static void progresar(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, long ahora) {
        if (c.tarea != null || ahora < c.autoEsperaHasta) return;
        c.autoEsperaHasta = ahora + 60;

        // primero: con qué picar. Fabrica lo que pueda con lo que ya lleva
        MiaRecursos.fundir(mia, Items.IRON_INGOT);
        MiaRecursos.fundir(mia, Items.COPPER_INGOT);
        MiaRecursos.fundir(mia, Items.GOLD_INGOT);
        mejorarEquipo(mia);

        // con pico de hierro y sin diamantes: a buscarlos en túnel
        if (mejorPico(mia) == 3 && MiaTunel.diamantes(mia) < 3 && ahora >= c.tunelProx
                && mia.level().dimension() == net.minecraft.world.level.Level.OVERWORLD
                && MiaTunel.iniciar(c, mia) == null) return;

        // pico de hierro y diamantes: sigue sola hacia el Nether, el End y el dragón
        if (MiaJuego.alcanzaParaEmpezar(c, mia, owner)) return;

        int troncos = MiaManager.troncos(mia);
        int pico = mejorPico(mia);
        if (troncos < 8 && (pico == 0 || contar(mia, s -> s.is(Items.OAK_PLANKS) || s.is(Items.SPRUCE_PLANKS)
                || s.is(Items.BIRCH_PLANKS) || s.is(Items.JUNGLE_PLANKS) || s.is(Items.ACACIA_PLANKS)
                || s.is(Items.DARK_OAK_PLANKS) || s.is(Items.CHERRY_PLANKS) || s.is(Items.MANGROVE_PLANKS)) < 12)) {
            if (!MiaRecursos.empezar(c, Items.WOODEN_PICKAXE)) MiaManager.empezarMadera(c);
            return;
        }
        if (pico == 0) {
            if (MiaRecursos.empezar(c, Items.WOODEN_PICKAXE)) return;
            MiaManager.empezarMadera(c);
            return;
        }
        if (pico == 1 && contar(mia, s -> s.is(Items.COBBLESTONE)) < 3) {
            iniciar(c, "piedra", 12);
            return;
        }
        if (pico == 2 && contar(mia, s -> s.is(Items.IRON_INGOT) || s.is(Items.RAW_IRON)) < 3) {
            if (MiaRecursos.empezar(c, Items.IRON_PICKAXE)) return;
        }
        if (pico >= 2) {
            // busca menas; si dos veces seguidas no encuentra, pica bloques normales o piedra
            if (c.autoFallos >= 2) iniciar(c, "todo", 16);
            else iniciar(c, "mena", 12);
            return;
        }
        iniciar(c, "piedra", 24);
    }

    /** En la mochila, en las manos o puesto. */
    private static boolean tiene(MiaPlayer mia, Item item) {
        for (var hueco : net.minecraft.world.entity.EquipmentSlot.values()) {
            if (mia.getItemBySlot(hueco).is(item)) return true;
        }
        return MiaObras.buscar(mia, item) >= 0;
    }

    /** Intenta fabricar mejores herramientas y armadura con lo que ya tiene en la mochila. */
    private static void mejorarEquipo(MiaPlayer mia) {
        int hechos = 0;
        Item[] armas = {Items.DIAMOND_PICKAXE, Items.IRON_PICKAXE, Items.STONE_PICKAXE, Items.IRON_SWORD, Items.STONE_SWORD,
            Items.IRON_AXE, Items.STONE_AXE, Items.SHIELD, Items.IRON_HELMET, Items.IRON_CHESTPLATE,
            Items.IRON_LEGGINGS, Items.IRON_BOOTS};
        for (Item it : armas) {
            if (hechos >= 2) break;
            boolean espada = it == Items.IRON_SWORD || it == Items.STONE_SWORD;
            if (tiene(mia, it) || (espada && MiaManager.tieneArma(mia))) continue;
            if (it == Items.STONE_PICKAXE && mejorPico(mia) >= 2) continue;
            if (MiaCraft.fabricar(mia, it, 1) > 0) hechos++;
        }
    }
}
