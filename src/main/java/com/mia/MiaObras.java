package com.mia;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Lo que Mía hace con las manos: picar (con grietas), mano secundaria, colocar bloques y construir. */
final class MiaObras {
    private static final int MAX_BLOQUES = 800;
    private static final Set<String> PROHIBIDOS = Set.of("tnt", "bedrock", "command_block",
        "chain_command_block", "repeating_command_block", "spawner", "barrier", "structure_block", "jigsaw");

    record Bloque(BlockPos pos, Item item, boolean reintento) {}

    private MiaObras() {}

    // ---------- picar ----------

    /** Un tick de picar el bloque. Devuelve true cuando se rompe. */
    static boolean picar(MiaManager.Companion c, ServerLevel nivel, BlockPos pos, long ahora) {
        MiaPlayer mia = c.mia;
        if (!pos.equals(c.grieta)) {
            soltar(c);
            c.grieta = pos.immutable();
        }
        c.ultimoPico = ahora;
        if (ahora % 5 == 0) mia.brazo(InteractionHand.MAIN_HAND);
        c.progreso += nivel.getBlockState(pos).getDestroyProgress(mia, nivel, pos);
        if (c.progreso >= 1.0F) {
            soltar(c);
            mia.gameMode.destroyBlock(pos);
            return true;
        }
        nivel.destroyBlockProgress(mia.getId(), pos, (int) (c.progreso * 10.0F));
        return false;
    }

    /** Borra las grietas y olvida el progreso. */
    static void soltar(MiaManager.Companion c) {
        if (c.grieta != null) ((ServerLevel) c.mia.level()).destroyBlockProgress(c.mia.getId(), c.grieta, -1);
        c.grieta = null;
        c.progreso = 0;
    }

    // ---------- mano secundaria ----------

    static int buscar(MiaPlayer mia, Item item) {
        var inv = mia.getInventory();
        for (int j = 0; j < 36; j++) if (inv.getItem(j).is(item)) return j;
        return -1;
    }

    /** Cambia lo que lleva en esa mano por la casilla j de la mochila. */
    static void cambiar(MiaPlayer mia, EquipmentSlot mano, int j) {
        var inv = mia.getInventory();
        ItemStack nuevo = inv.getItem(j).copy();
        ItemStack viejo = mia.getItemBySlot(mano).copy();
        mia.setItemSlot(mano, nuevo);
        inv.setItem(j, viejo);
    }

    /**
     * Si tiene un tótem, siempre lo lleva; si no, escudo; si no, antorchas.
     */
    static void manoSecundaria(MiaManager.Companion c, MiaPlayer mia) {
        if (mia.isUsingItem()) return;
        ItemStack actual = mia.getOffhandItem();
        boolean herida = mia.getHealth() <= 10 || mia.level().getServer().getTickCount() < c.peligroHasta;
        if (mia.getMainHandItem().is(Items.TOTEM_OF_UNDYING) && herida) return; // ya tiene uno en la mano
        // respeta lo que eligió la IA, salvo que su vida corra peligro
        if (!herida && !actual.isEmpty() && mia.level().getServer().getTickCount() < c.manoIaHasta) return;
        int totem = buscar(mia, Items.TOTEM_OF_UNDYING), escudo = buscar(mia, Items.SHIELD);
        boolean tieneTotem = actual.is(Items.TOTEM_OF_UNDYING);
        boolean tieneEscudo = actual.is(Items.SHIELD);
        if (tieneTotem) return;
        if (totem >= 0) {
            cambiar(mia, EquipmentSlot.OFFHAND, totem);
            return;
        }
        if ("construir".equals(c.tarea) || tieneEscudo) return;
        if (escudo >= 0) cambiar(mia, EquipmentSlot.OFFHAND, escudo);
        else if (actual.isEmpty() || (actual.getItem() instanceof BlockItem && !actual.is(Items.TORCH))) {
            int antorcha = buscar(mia, Items.TORCH);
            if (antorcha >= 0) cambiar(mia, EquipmentSlot.OFFHAND, antorcha);
        }
    }

    /** Si está oscuro y lleva antorchas, pone una a sus pies. */
    static void iluminar(MiaManager.Companion c, MiaPlayer mia) {
        ServerLevel nivel = (ServerLevel) mia.level();
        BlockPos pos = mia.blockPosition();
        if (!mia.onGround() || mia.isUsingItem() || nivel.getMaxLocalRawBrightness(pos) > 5) return;
        if (!nivel.getBlockState(pos).canBeReplaced()) return;
        if (mia.getOffhandItem().is(Items.TORCH)) {
            colocar(mia, pos, InteractionHand.OFF_HAND);
            return;
        }
        int j = buscar(mia, Items.TORCH);
        if (j < 0) return;
        cambiar(mia, EquipmentSlot.OFFHAND, j);
        colocar(mia, pos, InteractionHand.OFF_HAND);
        cambiar(mia, EquipmentSlot.OFFHAND, j);
    }

    // ---------- colocar ----------

    /** Coloca el bloque de esa mano apoyándose en un bloque vecino, como un jugador. */
    private static boolean colocar(MiaPlayer mia, BlockPos pos, InteractionHand mano) {
        ServerLevel nivel = (ServerLevel) mia.level();
        if (!nivel.getBlockState(pos).canBeReplaced()) return false;
        for (Direction d : new Direction[]{Direction.DOWN, Direction.NORTH, Direction.SOUTH,
                Direction.WEST, Direction.EAST, Direction.UP}) {
            BlockPos apoyo = pos.relative(d);
            if (nivel.getBlockState(apoyo).canBeReplaced()) continue;
            Direction cara = d.getOpposite();
            Vec3 punto = Vec3.atCenterOf(apoyo).add(cara.getStepX() * 0.5, cara.getStepY() * 0.5, cara.getStepZ() * 0.5);
            mia.setShiftKeyDown(true); // para no abrir cofres ni mesas al apoyarse en ellos
            try {
                mia.gameMode.useItemOn(mia, nivel, mia.getItemInHand(mano), mano,
                    new BlockHitResult(punto, cara, apoyo, false));
            } finally {
                mia.setShiftKeyDown(false);
            }
            if (!nivel.getBlockState(pos).canBeReplaced()) {
                mia.brazo(mano);
                return true;
            }
        }
        return false;
    }

    // ---------- construir ----------

    /**
     * Convierte el plano de la IA en bloques del mundo. Ejes respecto a hacia dónde mira el jugador:
     * x = derecha, y = arriba, z = hacia delante. Las piezas posteriores pisan a las anteriores.
     */
    static int preparar(MiaManager.Companion c, BlockPos jugador, Direction frente, JsonElement plano) {
        if (plano == null || !plano.isJsonArray()) return 0;
        Direction derecha = frente.getClockWise();
        BlockPos origen = jugador.relative(frente, 3);
        Map<BlockPos, Item> mapa = new LinkedHashMap<>();
        for (JsonElement e : plano.getAsJsonArray()) {
            try {
                JsonObject o = e.getAsJsonObject();
                String id = o.get("b").getAsString().replace("minecraft:", "");
                Item item = id.equals("air") ? null : itemDeBloque(id);
                if (item == null && !id.equals("air")) continue;
                JsonArray a = o.getAsJsonArray("de");
                JsonArray b = o.has("a") ? o.getAsJsonArray("a") : a;
                boolean hueco = o.has("hueco") && o.get("hueco").getAsBoolean();
                int[] min = new int[3], max = new int[3];
                int[] tope = {16, 15, 24}, fondo = {-16, 0, 0};
                for (int i = 0; i < 3; i++) {
                    int p = a.get(i).getAsInt(), q = b.get(i).getAsInt();
                    min[i] = Math.max(fondo[i], Math.min(p, q));
                    max[i] = Math.min(tope[i], Math.max(p, q));
                }
                for (int x = min[0]; x <= max[0]; x++)
                    for (int y = min[1]; y <= max[1]; y++)
                        for (int z = min[2]; z <= max[2]; z++) {
                            // hueco = solo las paredes (sin techo ni suelo)
                            if (hueco && x != min[0] && x != max[0] && z != min[2] && z != max[2]) continue;
                            BlockPos pos = origen.relative(derecha, x).relative(frente, z).above(y);
                            if (item == null) mapa.remove(pos);
                            else if (mapa.size() < MAX_BLOQUES || mapa.containsKey(pos)) mapa.put(pos, item);
                        }
            } catch (RuntimeException ex) {
                MiaMod.LOGGER.warn("Mía: pieza de plano no válida: {}", e);
            }
        }
        List<Map.Entry<BlockPos, Item>> orden = new ArrayList<>(mapa.entrySet());
        // de abajo arriba y de lejos a cerca, para no encerrarse sola
        orden.sort(Comparator.<Map.Entry<BlockPos, Item>>comparingInt(en -> en.getKey().getY())
            .thenComparingDouble(en -> -en.getKey().distSqr(jugador)));
        c.obra = new ArrayDeque<>();
        for (var en : orden) c.obra.add(new Bloque(en.getKey(), en.getValue(), false));
        c.obraFrente = frente;
        c.obraFallos = 0;
        c.obraIntento = 0;
        return c.obra.size();
    }

    private static Item itemDeBloque(String id) {
        if (PROHIBIDOS.contains(id)) return null;
        for (Item item : BuiltInRegistries.ITEM) {
            if (item instanceof BlockItem && BuiltInRegistries.ITEM.getKey(item).getPath().equals(id)) return item;
        }
        return null;
    }

    /** Sin materiales gratis: si le faltan tablones pero tiene troncos, fabrica 4. */
    private static int conseguir(MiaPlayer mia, Item item) {
        int j = buscar(mia, item);
        if (j >= 0) return j;
        String id = BuiltInRegistries.ITEM.getKey(item).getPath();
        if (!id.endsWith("_planks")) return -1;
        String madera = id.substring(0, id.length() - "_planks".length());
        var inv = mia.getInventory();
        for (int i = 0; i < 36; i++) {
            String n = BuiltInRegistries.ITEM.getKey(inv.getItem(i).getItem()).getPath();
            if (n.equals(madera + "_log") || n.equals(madera + "_stem")) {
                inv.getItem(i).shrink(1);
                inv.add(new ItemStack(item, 4));
                return buscar(mia, item);
            }
        }
        return -1;
    }

    static void construir(MiaManager.Companion c, long ahora, boolean gratis) {
        MiaPlayer mia = c.mia;
        ServerLevel nivel = (ServerLevel) mia.level();
        Bloque b = c.obra == null ? null : c.obra.peek();
        if (b == null) {
            String fin = c.obraFallos == 0 ? "has terminado de construir"
                : "has terminado de construir, pero " + c.obraFallos + " bloques no se pudieron colocar";
            c.obra = null;
            MiaManager.terminarTarea(c, fin);
            return;
        }
        if (!nivel.getBlockState(b.pos()).canBeReplaced()) { // ya hay algo: no destruye lo que existe
            siguiente(c);
            return;
        }
        if (c.obraIntento == 0) c.obraIntento = ahora;

        Vec3 centro = Vec3.atCenterOf(b.pos());
        double plano = Math.hypot(centro.x - mia.getX(), centro.z - mia.getZ());
        boolean cerca = plano <= 5.0 && plano >= 1.2;
        // si lleva 5 s sin encontrar sitio, lo coloca desde donde esté
        if (!cerca && ahora - c.obraIntento < 100) {
            BlockPos meta = b.pos();
            MiaManager.navegar(c, mia, ahora, meta, p -> {
                double d = Math.hypot(p.getX() - meta.getX(), p.getZ() - meta.getZ());
                return d >= 2 && d <= 4;
            }, false);
            return;
        }
        if (ahora % 4 != 0) return;

        // primero saca el bloque en la mano (se ve), en el siguiente paso lo coloca
        InteractionHand mano = mia.getOffhandItem().is(Items.TOTEM_OF_UNDYING)
            ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        EquipmentSlot hueco = mano == InteractionHand.OFF_HAND ? EquipmentSlot.OFFHAND : EquipmentSlot.MAINHAND;
        if (!mia.getItemInHand(mano).is(b.item())) {
            if (gratis) {
                ItemStack viejo = mia.getItemInHand(mano).copy();
                if (!viejo.isEmpty() && !mia.getInventory().add(viejo)) mia.drop(viejo, false, Prediction.SERVER_ONLY);
                mia.setItemSlot(hueco, new ItemStack(b.item()));
            } else {
                int j = conseguir(mia, b.item());
                if (j < 0) {
                    String falta = new ItemStack(b.item()).getHoverName().getString();
                    c.obra = null;
                    MiaManager.terminarTarea(c, "no puedes seguir construyendo: te falta " + falta);
                    return;
                }
                cambiar(mia, hueco, j);
            }
            return;
        }
        mia.lookAt(EntityAnchorArgument.Anchor.EYES, centro);
        // la orientación de puertas y escaleras depende de hacia dónde mira
        mia.setYRot(c.obraFrente.toYRot());
        mia.setYHeadRot(c.obraFrente.toYRot());
        if (colocar(mia, b.pos(), mano)) {
            if (c.registro != null) c.registro.add(b.pos().getX() + " " + b.pos().getY() + " " + b.pos().getZ()
                + " " + MiaExtra.id(nivel, b.pos()) + " " + nivel.dimension());
        } else {
            if (b.reintento()) c.obraFallos++;
            else c.obra.add(new Bloque(b.pos(), b.item(), true));
        }
        siguiente(c);
    }

    private static void siguiente(MiaManager.Companion c) {
        c.obra.poll();
        c.obraIntento = 0;
        MiaManager.limpiarRuta(c);
    }
}
