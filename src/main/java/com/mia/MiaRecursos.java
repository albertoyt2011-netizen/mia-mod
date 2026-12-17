package com.mia;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/** Cuando le falta algo, sale a buscar la materia prima como un jugador (madera, piedra, menas...). */
final class MiaRecursos {
    /** nivel: pico necesario para sacar algo (0 = sin pico, 1 = cualquiera, 2 = piedra, 3 = hierro, 4 = diamante). */
    record Fuente(Predicate<BlockState> bloque, Predicate<ItemStack> recoge, int cantidad, boolean pico, int nivel) {}

    private static final String[] MADERAS = {"dark_oak", "pale_oak", "oak", "spruce", "birch", "jungle", "acacia",
        "mangrove", "cherry"};

    private MiaRecursos() {}

    private static String id(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
    }

    private static String idBloque(BlockState s) {
        return BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
    }

    private static int contar(MiaPlayer mia, Predicate<ItemStack> cual) {
        return MiaMinar.contar(mia, cual);
    }

    private static Fuente troncos(String madera) {
        Predicate<ItemStack> cuenta = s -> madera == null
            ? id(s).endsWith("_log") : id(s).equals(madera + "_log");
        return new Fuente(b -> b.is(BlockTags.LOGS)
            && (madera == null || idBloque(b).equals(madera + "_log")),
            cuenta, 6, false, 0);
    }

    private static Fuente piedra() {
        return new Fuente(b -> b.is(Blocks.STONE) || b.is(Blocks.DEEPSLATE) || b.is(Blocks.COBBLESTONE),
            s -> s.is(Items.COBBLESTONE) || s.is(Items.COBBLED_DEEPSLATE), 16, true, 1);
    }

    private static Fuente carbon() {
        return new Fuente(b -> b.is(Blocks.COAL_ORE) || b.is(Blocks.DEEPSLATE_COAL_ORE), s -> s.is(Items.COAL), 4, true, 1);
    }

    private static Fuente hierro() {
        return new Fuente(b -> b.is(Blocks.IRON_ORE) || b.is(Blocks.DEEPSLATE_IRON_ORE),
            s -> s.is(Items.RAW_IRON) || s.is(Items.IRON_INGOT), 4, true, 2);
    }

    private static Fuente cobre() {
        return new Fuente(b -> b.is(Blocks.COPPER_ORE) || b.is(Blocks.DEEPSLATE_COPPER_ORE),
            s -> s.is(Items.RAW_COPPER) || s.is(Items.COPPER_INGOT), 4, true, 2);
    }

    private static Fuente oro() {
        return new Fuente(b -> b.is(Blocks.GOLD_ORE) || b.is(Blocks.DEEPSLATE_GOLD_ORE),
            s -> s.is(Items.RAW_GOLD) || s.is(Items.GOLD_INGOT), 4, true, 3);
    }

    private static Fuente redstone() {
        return new Fuente(b -> b.is(Blocks.REDSTONE_ORE) || b.is(Blocks.DEEPSLATE_REDSTONE_ORE),
            s -> s.is(Items.REDSTONE), 4, true, 3);
    }

    private static Fuente lapis() {
        return new Fuente(b -> b.is(Blocks.LAPIS_ORE) || b.is(Blocks.DEEPSLATE_LAPIS_ORE),
            s -> s.is(Items.LAPIS_LAZULI), 4, true, 2);
    }

    private static Fuente diamante() {
        return new Fuente(b -> b.is(Blocks.DIAMOND_ORE) || b.is(Blocks.DEEPSLATE_DIAMOND_ORE),
            s -> s.is(Items.DIAMOND), 3, true, 3);
    }

    private static Fuente esmeralda() {
        return new Fuente(b -> b.is(Blocks.EMERALD_ORE) || b.is(Blocks.DEEPSLATE_EMERALD_ORE),
            s -> s.is(Items.EMERALD), 3, true, 3);
    }

    private static Fuente obsidiana() {
        return new Fuente(b -> b.is(Blocks.OBSIDIAN), s -> s.is(Items.OBSIDIAN), 2, true, 4);
    }

    private static Fuente arena() {
        return new Fuente(b -> b.is(Blocks.SAND) || b.is(Blocks.RED_SAND), s -> s.is(Items.SAND), 12, false, 0);
    }

    private static Fuente grava() {
        return new Fuente(b -> b.is(Blocks.GRAVEL), s -> s.is(Items.GRAVEL) || s.is(Items.FLINT), 8, false, 0);
    }

    private static Fuente tierra() {
        return new Fuente(b -> b.is(Blocks.DIRT) || b.is(Blocks.GRASS_BLOCK) || b.is(Blocks.COARSE_DIRT),
            s -> s.is(Items.DIRT), 16, false, 0);
    }

    private static Fuente arcilla() {
        return new Fuente(b -> b.is(Blocks.CLAY), s -> s.is(Items.CLAY_BALL), 8, false, 0);
    }

    private static Fuente tierraProfunda() {
        return new Fuente(b -> b.is(Blocks.DEEPSLATE), s -> s.is(Items.COBBLED_DEEPSLATE), 12, true, 1);
    }

    /** Qué tiene que ir a buscar para conseguir ese objeto, o null si no sabe. */
    private static Fuente fuente(MiaPlayer mia, Item item) {
        String n = BuiltInRegistries.ITEM.getKey(item).getPath();
        // materiales de horno
        if (n.equals("glass")) {
            if (!tieneHorno(mia)) return piedra(); // primero un horno
            if (contar(mia, s -> s.is(Items.SAND)) == 0) return arena();
            return troncos(null); // combustible
        }
        if (n.equals("iron_ingot") || n.equals("iron_nugget")) return hierro();
        if (n.equals("gold_ingot")) return oro();
        if (n.equals("copper_ingot")) return cobre();
        if (n.equals("stone")) return piedra();
        if (n.equals("torch")) return contar(mia, s -> s.is(Items.COAL) || s.is(Items.CHARCOAL)) == 0 ? carbon() : troncos(null);
        if (n.equals("charcoal")) return troncos(null);
        if (n.equals("furnace") || n.startsWith("cobblestone") || n.equals("cobbled_deepslate")) return piedra();
        if (n.startsWith("deepslate")) return tierraProfunda();
        if (n.equals("obsidian")) return obsidiana();
        if (n.startsWith("iron_")) return hierro();
        if (n.startsWith("golden_") || n.startsWith("gold_")) return oro();
        if (n.startsWith("diamond_")) return diamante();
        if (n.startsWith("copper_")) return cobre();
        if (n.startsWith("stone_") && (n.endsWith("_pickaxe") || n.endsWith("_axe") || n.endsWith("_sword")
                || n.endsWith("_shovel") || n.endsWith("_hoe"))) {
            return contar(mia, s -> s.is(Items.COBBLESTONE)) < 3 ? piedra() : troncos(null);
        }
        if (n.contains("redstone")) return redstone();
        if (n.contains("lapis")) return lapis();
        if (n.equals("emerald") || n.startsWith("emerald_")) return esmeralda();
        if (n.equals("coal") || n.startsWith("coal_")) return carbon();
        if (n.equals("raw_iron")) return hierro();
        if (n.equals("raw_gold")) return oro();
        if (n.equals("raw_copper")) return cobre();
        if (n.equals("flint") || n.equals("gravel")) return grava();
        if (n.equals("clay") || n.equals("clay_ball") || n.equals("brick")) return arcilla();
        if (n.equals("dirt") || n.equals("grass_block")) return tierra();
        if (n.equals("sand") || n.equals("red_sand")) return arena();
        for (String m : MADERAS) if (n.startsWith(m + "_")) return troncos(m);
        if (n.startsWith("wooden_") || n.equals("chest") || n.equals("crafting_table") || n.equals("ladder")
                || n.equals("stick") || n.equals("bowl") || n.equals("shield")) return troncos(null);
        // cualquier otro bloque del juego: va a por ese mismo bloque
        if (item instanceof BlockItem bi) {
            Block b = bi.getBlock();
            BlockState def = b.defaultBlockState();
            int nivel = MiaMinar.nivelPico(def);
            boolean pico = nivel > 0;
            return new Fuente(s -> s.is(b), s -> s.is(item), 8, pico, nivel);
        }
        return null;
    }

    private static boolean tieneHorno(MiaPlayer mia) {
        return contar(mia, s -> s.is(Items.FURNACE)) > 0;
    }

    /** Funde en el horno lo que tenga (arena, menas crudas, piedra) para conseguir 'objetivo'. Devuelve cuántos hizo. */
    static int fundir(MiaPlayer mia, Item objetivo) {
        if (!tieneHorno(mia)) return 0;
        String n = BuiltInRegistries.ITEM.getKey(objetivo).getPath();
        Item entrada = switch (n) {
            case "glass" -> Items.SAND;
            case "iron_ingot" -> Items.RAW_IRON;
            case "gold_ingot" -> Items.RAW_GOLD;
            case "copper_ingot" -> Items.RAW_COPPER;
            case "stone" -> Items.COBBLESTONE;
            case "cooked_beef" -> Items.BEEF;
            case "cooked_porkchop" -> Items.PORKCHOP;
            case "cooked_chicken" -> Items.CHICKEN;
            case "cooked_mutton" -> Items.MUTTON;
            case "cooked_rabbit" -> Items.RABBIT;
            case "baked_potato" -> Items.POTATO;
            default -> null;
        };
        if (entrada == null) return 0;
        var inv = mia.getInventory();
        ItemStack ent = null, fuego = null;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(entrada)) ent = s;
            if (s.is(Items.COAL) || s.is(Items.CHARCOAL)) fuego = s;
            else if (fuego == null && id(s).endsWith("_log")) fuego = s;
        }
        if (ent == null || fuego == null) return 0;
        boolean carbon = fuego.is(Items.COAL) || fuego.is(Items.CHARCOAL);
        int n2 = Math.min(ent.getCount(), carbon ? 8 : 1);
        ent.shrink(n2);
        fuego.shrink(1);
        inv.add(new ItemStack(objetivo, n2));
        return n2;
    }

    /** Funde menas crudas en lingotes si tiene horno y combustible. */
    static void fundirCrudos(MiaPlayer mia) {
        fundir(mia, Items.IRON_INGOT);
        fundir(mia, Items.GOLD_INGOT);
        fundir(mia, Items.COPPER_INGOT);
    }

    /** Empieza a buscar lo necesario para 'item'. false si no sabe o ya lo intentó demasiado. */
    static boolean empezar(MiaManager.Companion c, Item item) {
        MiaPlayer mia = c.mia;
        if (c.viajes.merge(item, 1, Integer::sum) > 12) return false;
        String nombreItem = BuiltInRegistries.ITEM.getKey(item).getPath();
        // para lingotes: si ya tiene la mena cruda pero no horno o combustible, va a por eso
        if (nombreItem.equals("iron_ingot") || nombreItem.equals("gold_ingot") || nombreItem.equals("copper_ingot")) {
            if (!tieneHorno(mia) && MiaCraft.fabricar(mia, Items.FURNACE, 1) == 0) return empezarFuente(c, item, piedra());
            Fuente fr = fuente(mia, item);
            if (fr != null && contar(mia, fr.recoge()) > 0) return empezarFuente(c, item, troncos(null));
        }
        if (nombreItem.startsWith("iron_") || nombreItem.startsWith("golden_")) {
            if (!tieneHorno(mia) && MiaCraft.fabricar(mia, Items.FURNACE, 1) == 0) return empezarFuente(c, item, piedra());
            boolean crudo = contar(mia, s -> s.is(Items.RAW_IRON) || s.is(Items.RAW_GOLD)) > 0;
            boolean lingotes = contar(mia, s -> s.is(Items.IRON_INGOT) || s.is(Items.GOLD_INGOT)) >= 3;
            if (crudo && !lingotes) return empezarFuente(c, item, troncos(null)); // falta combustible para fundir
        }
        Fuente f = fuente(mia, item);
        if (f == null) return false;
        if (f.pico() && f.nivel() > 0) {
            Item pico = MiaMinar.picoQueFalta(mia, f.nivel());
            if (pico != null) {
                if (MiaCraft.fabricar(mia, pico, 1) > 0) {
                    // ya se lo fabricó
                } else if (pico != item && empezar(c, pico)) {
                    c.falta = item;
                    c.encargo = pico;
                    c.cantidad = 1;
                    c.faltaAviso = "me falta " + new ItemStack(item).getHoverName().getString()
                        + ", primero voy a por " + new ItemStack(pico).getHoverName().getString();
                    return true;
                } else {
                    // sin pico bueno: al menos consigue piedra/madera básica
                    f = troncos(null);
                }
            }
        }
        return empezarFuente(c, item, f);
    }

    private static boolean empezarFuente(MiaManager.Companion c, Item item, Fuente f) {
        MiaPlayer mia = c.mia;
        c.fuente = f;
        c.falta = item;
        c.meta = contar(mia, f.recoge()) + f.cantidad();
        c.tarea = "buscar";
        c.veta = null;
        c.buscaIni = 0;
        c.ignorados.clear();
        c.exploraMeta = null;
        c.exploraIntentos = 0;
        c.faltaAviso = "me falta " + new ItemStack(item).getHoverName().getString() + ", voy a buscar materiales";
        MiaManager.limpiarRuta(c);
        return true;
    }

    static void buscar(MiaManager.Companion c, ServerPlayer owner, long ahora) {
        MiaPlayer mia = c.mia;
        ServerLevel nivel = (ServerLevel) mia.level();
        Fuente f = c.fuente;
        if (c.buscaIni == 0) c.buscaIni = ahora;
        if (f == null || ahora - c.buscaIni > 4800) {
            volver(c, owner, false);
            return;
        }
        if (contar(mia, f.recoge()) >= c.meta) {
            volver(c, owner, true);
            return;
        }
        if (ahora % 10 == 0 && f.pico()) MiaManager.equiparMano(mia, MiaMinar.PICOS);

        if (c.veta != null && (!f.bloque().test(nivel.getBlockState(c.veta)) || !MiaMinar.puede(mia, nivel, c.veta)
                || !MiaSubir.segura(c, nivel, c.veta))) {
            c.veta = null;
        }
        if (c.veta == null && ahora < c.recogerHasta) { // recoge lo que cayó
            ItemEntity caido = MiaManager.dropCercano(nivel, mia);
            if (caido != null && mia.distanceTo(caido) > 1.0F) {
                BlockPos p = caido.blockPosition();
                MiaManager.navegar(c, mia, ahora, p, q -> q.distSqr(p) <= 2, false);
                return;
            }
        }
        if (c.veta == null) {
            if (ahora % 10 == 0) c.veta = visible(c, nivel, f);
            if (c.veta == null) { // sigue caminando en cada tick (antes solo 1 de cada 10)
                if (c.exploraIntentos >= 8) volver(c, owner, false);
                else MiaManager.explorar(c, mia, ahora);
                return;
            }
        }

        BlockPos pos = c.veta;
        Vec3 centro = Vec3.atCenterOf(pos), ojos = mia.getEyePosition();
        if (ojos.distanceToSqr(centro) <= 16) {
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, centro);
            BlockHitResult golpe = nivel.clip(new ClipContext(ojos, centro,
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mia));
            BlockPos toca = golpe.getType() == HitResult.Type.MISS ? pos : golpe.getBlockPos();
            if (MiaRuta.ver(nivel, ojos, centro)) {
                if (!toca.equals(pos) && !MiaSubir.segura(c, nivel, toca)) {
                    c.ignorados.add(pos);
                    c.veta = null;
                    return;
                }
                if (MiaObras.picar(c, nivel, toca, ahora) && toca.equals(pos)) {
                    c.veta = null;
                    c.recogerHasta = ahora + 60;
                }
                return;
            }
        }
        int r = MiaManager.navegar(c, mia, ahora, pos, p -> MiaManager.alcanza(nivel, p, centro), false);
        if (r != MiaManager.EN_CAMINO || c.atasco >= 4) {
            c.atasco = 0;
            c.ignorados.add(pos);
            c.veta = null;
        }
    }

    /** El bloque más cercano de esa clase que tiene a la vista, puede picar y que no puso ella. */
    private static BlockPos visible(MiaManager.Companion c, ServerLevel nivel, Fuente f) {
        BlockPos base = c.mia.blockPosition();
        List<BlockPos> lista = new ArrayList<>();
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-16, -8, -16), base.offset(16, 8, 16))) {
            BlockState s = nivel.getBlockState(p);
            if (!f.bloque().test(s) || c.ignorados.contains(p) || p.equals(base.below())) continue;
            if (!MiaMinar.puede(c.mia, nivel, p) || !MiaSubir.segura(c, nivel, p)) continue;
            lista.add(p.immutable());
        }
        lista.sort(Comparator.comparingDouble(p -> p.distSqr(base)));
        int n = 0;
        for (BlockPos p : lista) {
            if (++n > 70) break;
            String sitio = p.getX() + " " + p.getY() + " " + p.getZ() + " ";
            if (c.registro != null && c.registro.stream().anyMatch(s -> s.startsWith(sitio))) continue;
            if (MiaRuta.ver(nivel, c.mia.getEyePosition(), Vec3.atCenterOf(p))) return p;
        }
        return null;
    }

    /** Vuelve a lo que estaba haciendo: la obra, el encargo o el objeto que le pidieron. */
    private static void volver(MiaManager.Companion c, ServerPlayer owner, boolean conseguido) {
        Item item = c.falta;
        c.veta = null;
        if (!conseguido && item != null) c.imposibles.add(item);
        MiaManager.limpiarRuta(c);
        if (c.obra != null) {
            c.tarea = "construir";
            c.obraIntento = 0;
        } else if (c.encargo != null) {
            Item enc = c.encargo;
            if (MiaCraft.fabricar(c.mia, enc, 1) > 0) {
                c.encargo = null;
                MiaManager.decir(owner, "Listo, ya fabriqué " + new ItemStack(enc).getHoverName().getString() + ".");
                if (c.falta != null && c.falta != enc && empezar(c, c.falta)) return; // ahora va a por lo que pidió
                MiaManager.terminarTarea(c, "has conseguido los materiales y fabricado lo que te pidieron");
            } else if (!conseguido || !empezar(c, enc)) {
                c.encargo = null;
                MiaManager.terminarTarea(c, "no has conseguido los materiales para fabricarlo");
            }
        } else if (item != null && MiaCraft.fabricar(c.mia, item, 1) > 0) {
            // era para sí misma (una herramienta para progresar): ya la tiene
            MiaManager.terminarTarea(c, "has conseguido " + new ItemStack(item).getHoverName().getString());
        } else {
            c.tarea = null;
        }
    }
}
