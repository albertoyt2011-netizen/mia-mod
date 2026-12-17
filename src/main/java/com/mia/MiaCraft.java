package com.mia;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Fabrica con las recetas del juego, haciendo antes las piezas intermedias (tablones, palos...). */
final class MiaCraft {
    private record Receta(CraftingRecipe datos, ItemStack sale) {}

    private final MiaPlayer mia;
    /** Las recetas se leen una sola vez (antes se releían en cada intento y daba tirones). */
    private static Object recetasDe;
    private static final Map<Item, List<Receta>> recetas = new HashMap<>();
    private List<ItemStack> mochila = new ArrayList<>(); // copia: solo se aplica si todo sale bien
    private int intentos = 4000;
    private boolean mesaCerca; // hay una mesa de trabajo PUESTA a su alcance
    private boolean faltoMesa; // alguna receta necesitaba mesa y no había

    private MiaCraft(MiaPlayer mia) {
        this.mia = mia;
        ServerLevel nivel = (ServerLevel) mia.level();
        var contexto = SlotDisplayContext.fromLevel(nivel);
        var gestor = nivel.getServer().getRecipeManager();
        if (recetasDe != gestor) {
        recetas.clear();
        recetasDe = gestor;
        for (RecipeHolder<?> h : gestor.getRecipes()) {
            if (!(h.value() instanceof CraftingRecipe r) || r.display().isEmpty()) continue;
            ItemStack sale = r.display().get(0).result().resolveForFirstStack(contexto);
            if (!sale.isEmpty()) recetas.computeIfAbsent(sale.getItem(), k -> new ArrayList<>()).add(new Receta(r, sale));
        }
        }
        for (int i = 0; i < 36; i++) mochila.add(mia.getInventory().getItem(i).copy());
        this.mesaCerca = hayMesaPuesta(mia);
    }

    /** Fabrica al menos 'cantidad' con lo que lleva. Las recetas grandes exigen una mesa de trabajo puesta. */
    static int fabricar(MiaPlayer mia, Item item, int cantidad) {
        MiaRecursos.fundirCrudos(mia); // primero funde menas crudas si tiene horno y combustible
        MiaCraft taller = new MiaCraft(mia);
        int hechos = taller.producir(item, cantidad);
        if (hechos == 0 && taller.faltoMesa) {
            // ¿saldría con una mesa? Se comprueba antes de gastar madera en ella
            MiaCraft prueba = new MiaCraft(mia);
            prueba.mesaCerca = true;
            if (prueba.producir(item, 1) > 0 && ponerMesa(mia)) {
                taller = new MiaCraft(mia);
                hechos = taller.producir(item, cantidad);
            }
        }
        if (hechos > 0) for (int i = 0; i < 36; i++) mia.getInventory().setItem(i, taller.mochila.get(i));
        if (hechos == 0) hechos = MiaRecursos.fundir(mia, item); // si no es de mesa, prueba en el horno
        return hechos;
    }

    private int producir(Item item, int cantidad) {
        int hechos = 0;
        while (hechos < cantidad) {
            List<ItemStack> antes = copia();
            intentos = 4000;
            int n = una(item, new HashSet<>());
            if (n == 0) {
                mochila = antes;
                break;
            }
            hechos += n;
        }
        return hechos;
    }

    /** Pone de verdad una mesa de trabajo junto a ella (la fabrica antes si no lleva ninguna). */
    private static boolean ponerMesa(MiaPlayer mia) {
        int j = MiaObras.buscar(mia, Items.CRAFTING_TABLE);
        if (j < 0) {
            if (fabricar(mia, Items.CRAFTING_TABLE, 1) == 0) return false;
            j = MiaObras.buscar(mia, Items.CRAFTING_TABLE);
            if (j < 0) return false;
        }
        ServerLevel nivel = (ServerLevel) mia.level();
        if (mia.isUsingItem()) mia.stopUsingItem();
        BlockPos pies = mia.blockPosition();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos pos = pies.relative(d);
            BlockPos suelo = pos.below();
            if (!nivel.getBlockState(pos).canBeReplaced()) continue;
            if (nivel.getBlockState(suelo).getCollisionShape(nivel, suelo).isEmpty()) continue;
            MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
            boolean puesta = MiaObras.colocar(mia, pos, InteractionHand.MAIN_HAND);
            MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
            if (puesta) return true;
        }
        return false;
    }

    private List<ItemStack> copia() {
        List<ItemStack> l = new ArrayList<>();
        for (ItemStack s : mochila) l.add(s.copy());
        return l;
    }

    /** Aplica una receta de 'item'. Devuelve cuántos salen, o 0 si no se puede. */
    private int una(Item item, Set<Item> enCurso) {
        if (enCurso.size() > 4 || !enCurso.add(item)) return 0; // evita bucles lingote <-> bloque
        try {
            for (Receta r : recetas.getOrDefault(item, List.of())) {
                if (--intentos < 0) return 0;
                List<ItemStack> antes = copia();
                if (preparar(r, enCurso) && meter(r.sale().copy())) return r.sale().getCount();
                mochila = antes;
            }
            return 0;
        } finally {
            enCurso.remove(item);
        }
    }

    private boolean preparar(Receta r, Set<Item> enCurso) {
        List<Ingredient> piezas = r.datos().placementInfo().ingredients();
        if (piezas.isEmpty()) return false;
        boolean grande = r.datos() instanceof ShapedRecipe s ? s.getWidth() > 2 || s.getHeight() > 2 : piezas.size() > 4;
        if (grande && !mesaCerca) { // las recetas de 3x3 solo se hacen en una mesa de trabajo puesta
            faltoMesa = true;
            return false;
        }
        for (Ingredient pieza : piezas) {
            if (gastar(pieza)) continue;
            boolean hecha = false;
            for (var opcion : pieza.items().toList()) {
                if (una(opcion.value(), enCurso) > 0 && gastar(pieza)) {
                    hecha = true;
                    break;
                }
            }
            if (!hecha) return false;
        }
        return true;
    }

    private boolean gastar(Ingredient pieza) {
        for (ItemStack s : mochila) {
            if (s.isEmpty() || s.isDamaged() || s.isEnchanted() || !pieza.test(s)) continue;
            Item usado = s.getItem();
            s.shrink(1);
            // el envase vuelve a la mochila
            if (usado == Items.MILK_BUCKET || usado == Items.WATER_BUCKET) meter(new ItemStack(Items.BUCKET));
            if (usado == Items.HONEY_BOTTLE) meter(new ItemStack(Items.GLASS_BOTTLE));
            return true;
        }
        return false;
    }

    private boolean meter(ItemStack nuevo) {
        for (ItemStack s : mochila) {
            if (ItemStack.isSameItemSameComponents(s, nuevo) && s.getCount() + nuevo.getCount() <= s.getMaxStackSize()) {
                s.grow(nuevo.getCount());
                return true;
            }
        }
        for (int i = 0; i < mochila.size(); i++) {
            if (mochila.get(i).isEmpty()) {
                mochila.set(i, nuevo);
                return true;
            }
        }
        return false;
    }

    /** Hay una mesa de trabajo colocada cerca (llevarla en la mochila no vale). */
    private static boolean hayMesaPuesta(MiaPlayer mia) {
        BlockPos p = mia.blockPosition();
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-4, -2, -4), p.offset(4, 2, 4))) {
            if (mia.level().getBlockState(q).is(Blocks.CRAFTING_TABLE)) return true;
        }
        return false;
    }

    /** Orden de la IA: id en inglés ("stone_pickaxe"). Devuelve lo que pasó de verdad. */
    static String pedir(MiaPlayer mia, String id, int cantidad) {
        Item item = itemPorId(id);
        if (item == null) return "No conozco ningún objeto llamado " + id + ".";
        int n = fabricar(mia, item, Math.max(1, Math.min(64, cantidad)));
        String nombre = new ItemStack(item).getHoverName().getString();
        int total = 0;
        for (int i = 0; i < 36; i++) if (mia.getInventory().getItem(i).is(item)) total += mia.getInventory().getItem(i).getCount();
        return n > 0 ? "Fabricaste " + n + " " + nombre + " (ahora llevas " + total + ")."
            : "No pudiste fabricar " + nombre + ": te faltan materiales o una mesa de trabajo.";
    }

    /** Convierte "minecraft:stone_pickaxe" o "stone pickaxe" en el objeto del juego, o null si no existe. */
    static Item itemPorId(String id) {
        String limpio = id.toLowerCase().replace("minecraft:", "").trim().replace(' ', '_');
        for (Item item : BuiltInRegistries.ITEM) {
            if (BuiltInRegistries.ITEM.getKey(item).getPath().equals(limpio)) return item;
        }
        return null;
    }
}
