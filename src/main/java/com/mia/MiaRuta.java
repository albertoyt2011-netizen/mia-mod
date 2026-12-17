package com.mia;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.Predicate;

/** Vista (línea de visión sin atravesar bloques) y búsqueda de caminos que rodea obstáculos. */
public final class MiaRuta {
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** Cambios de altura que puede hacer al avanzar un paso: llano, subir 1, bajar 1 a 3. */
    private static final int[] CAMBIOS = {0, 1, -1, -2, -3};
    private static final int RADIO = 40;

    private MiaRuta() {}

    private static final class Nodo {
        final BlockPos pos;
        final double g, f;

        Nodo(BlockPos pos, double g, double f) {
            this.pos = pos;
            this.g = g;
            this.f = f;
        }
    }

    // ---------- vista ----------

    /** true si desde 'desde' se llega a 'hasta' sin bloques sólidos en medio (las hojas dejan ver un poco). */
    public static boolean ver(ServerLevel nivel, Vec3 desde, Vec3 hasta) {
        Vec3 d = hasta.subtract(desde);
        BlockPos fin = BlockPos.containing(hasta);
        int pasos = Math.max(1, (int) Math.ceil(d.length() / 0.25));
        BlockPos ultimaHoja = null;
        int hojas = 0;
        for (int i = 1; i <= pasos; i++) {
            Vec3 p = desde.add(d.scale((double) i / pasos));
            BlockPos bp = BlockPos.containing(p);
            if (bp.equals(fin)) return true;
            if (!nivel.hasChunkAt(bp)) return false;
            BlockState s = nivel.getBlockState(bp);
            if (s.is(BlockTags.LEAVES)) {
                if (!bp.equals(ultimaHoja)) {
                    ultimaHoja = bp;
                    if (++hojas > 2) return false;
                }
                continue;
            }
            if (!s.getCollisionShape(nivel, bp).isEmpty()) return false;
        }
        return true;
    }

    /**
     * true si puede ir en línea recta (por terreno llano, a la altura de 'hasta') desde 'desde' sin caídas,
     * obstáculos, agua ni puertas: sirve para cortar camino en vez de ir bloque a bloque.
     */
    static boolean lineaLibre(ServerLevel nivel, Vec3 desde, BlockPos hasta) {
        int y = hasta.getY();
        double dx = hasta.getX() + 0.5 - desde.x, dz = hasta.getZ() + 0.5 - desde.z;
        double largo = Math.hypot(dx, dz);
        if (largo < 0.01) return true;
        double ux = dx / largo, uz = dz / largo, px = -uz, pz = ux;
        int pasos = (int) Math.ceil(largo / 0.4);
        for (int i = 1; i <= pasos; i++) {
            double t = Math.min(largo, i * 0.4);
            for (double lado : new double[]{-0.3, 0.0, 0.3}) { // el cuerpo ocupa ~0.6 de ancho
                BlockPos p = BlockPos.containing(desde.x + ux * t + px * lado, y, desde.z + uz * t + pz * lado);
                if (!sePuedeEstar(nivel, p) || !nivel.getFluidState(p).isEmpty()
                        || nivel.getBlockState(p).is(BlockTags.WOODEN_DOORS)
                        || nivel.getBlockState(p.above()).is(BlockTags.WOODEN_DOORS)) return false;
            }
        }
        return true;
    }

    // ---------- caminos ----------

    /**
     * Busca un camino de bloques (A*) desde 'ini' hasta una casilla que cumpla 'meta'.
     * Devuelve la lista de casillas por las que pasar (sin incluir la inicial), una lista vacía si ya
     * está en la meta, el mejor camino parcial si no llega, o null si no puede avanzar nada.
     */
    public static List<BlockPos> buscar(ServerLevel nivel, BlockPos ini, Predicate<BlockPos> meta, BlockPos hint, int maxNodos) {
        if (meta.test(ini)) return new ArrayList<>();
        Map<Long, BlockPos> padre = new HashMap<>();
        Map<Long, Double> costo = new HashMap<>();
        PriorityQueue<Nodo> abierta = new PriorityQueue<>(Comparator.comparingDouble((Nodo a) -> a.f));
        double h0 = distancia(ini, hint);
        abierta.add(new Nodo(ini, 0, h0));
        costo.put(ini.asLong(), 0.0);
        BlockPos mejor = ini;
        double mejorH = h0;
        int visitados = 0;

        while (!abierta.isEmpty() && visitados++ < maxNodos) {
            Nodo a = abierta.poll();
            if (a.g > costo.getOrDefault(a.pos.asLong(), Double.MAX_VALUE)) continue;
            if (meta.test(a.pos)) return reconstruir(padre, a.pos, ini);
            double h = distancia(a.pos, hint);
            if (h < mejorH) {
                mejorH = h;
                mejor = a.pos;
            }
            for (int[] d : DIRS) {
                int x = a.pos.getX() + d[0], z = a.pos.getZ() + d[1];
                if (Math.abs(x - ini.getX()) > RADIO || Math.abs(z - ini.getZ()) > RADIO) continue;
                for (int dy : CAMBIOS) {
                    BlockPos t = new BlockPos(x, a.pos.getY() + dy, z);
                    if (!pasoValido(nivel, a.pos, t, dy)) continue;
                    double g = a.g + 1.0 + (dy != 0 ? 0.5 : 0.0) + (!nivel.getFluidState(t).isEmpty() ? 1.0 : 0.0);
                    if (g < costo.getOrDefault(t.asLong(), Double.MAX_VALUE)) {
                        costo.put(t.asLong(), g);
                        padre.put(t.asLong(), a.pos);
                        abierta.add(new Nodo(t, g, g + distancia(t, hint)));
                    }
                    break; // en cada columna solo cuenta la primera altura válida
                }
                // parkour: saltar un hueco de 1 o 2 bloques
                for (int largo = 2; largo <= 3; largo++) {
                    BlockPos medio = a.pos.offset(d[0] * (largo - 1), 0, d[1] * (largo - 1));
                    if (!libre(nivel, a.pos.above(2)) || !esHueco(nivel, medio)) break;
                    for (int dy = 0; dy >= -1; dy--) {
                        BlockPos t = a.pos.offset(d[0] * largo, dy, d[1] * largo);
                        if (!sePuedeEstar(nivel, t) || !libre(nivel, t.above(dy == 0 ? 2 : 3))) continue;
                        double g = a.g + largo + 1.5;
                        if (g < costo.getOrDefault(t.asLong(), Double.MAX_VALUE)) {
                            costo.put(t.asLong(), g);
                            padre.put(t.asLong(), a.pos);
                            abierta.add(new Nodo(t, g, g + distancia(t, hint)));
                        }
                        break;
                    }
                }
            }
        }
        return mejor.equals(ini) ? null : reconstruir(padre, mejor, ini);
    }

    private static double distancia(BlockPos a, BlockPos b) {
        return Math.sqrt(a.distSqr(b));
    }

    private static List<BlockPos> reconstruir(Map<Long, BlockPos> padre, BlockPos fin, BlockPos ini) {
        List<BlockPos> r = new ArrayList<>();
        BlockPos p = fin;
        while (p != null && !p.equals(ini)) {
            r.add(p);
            p = padre.get(p.asLong());
        }
        Collections.reverse(r);
        return r;
    }

    private static boolean pasoValido(ServerLevel nivel, BlockPos desde, BlockPos t, int dy) {
        if (!sePuedeEstar(nivel, t)) return false;
        if (dy == 1) return libre(nivel, desde.above(2)); // hay que poder saltar
        if (dy < 0) { // cae: la columna por la que baja debe estar libre
            for (int yy = t.getY() + 2; yy <= desde.getY() + 1; yy++) {
                if (!libre(nivel, new BlockPos(t.getX(), yy, t.getZ()))) return false;
            }
        }
        return true;
    }

    /** Columna sin suelo por la que se puede pasar saltando (nunca sobre lava). */
    private static boolean esHueco(ServerLevel nivel, BlockPos p) {
        if (!libre(nivel, p) || !libre(nivel, p.above()) || !libre(nivel, p.above(2))) return false;
        if (!libre(nivel, p.below())) return false;
        for (int i = 2; i <= 6; i++) {
            if (nivel.getFluidState(p.below(i)).is(FluidTags.LAVA)) return false;
        }
        return true;
    }

    private static boolean libre(ServerLevel nivel, BlockPos p) {
        if (!nivel.hasChunkAt(p)) return false;
        BlockState s = nivel.getBlockState(p);
        // las puertas de madera cuentan como paso: las abre al llegar
        return (s.is(BlockTags.WOODEN_DOORS) || s.getCollisionShape(nivel, p).isEmpty()) && !peligro(s) && !nivel.getFluidState(p).is(FluidTags.LAVA);
    }

    /** Casilla donde cabe de pie (cuerpo libre, suelo firme o agua) y sin peligros. */
    static boolean sePuedeEstar(ServerLevel nivel, BlockPos p) {
        if (!libre(nivel, p) || !libre(nivel, p.above())) return false;
        BlockPos suelo = p.below();
        if (!nivel.hasChunkAt(suelo)) return false;
        BlockState s = nivel.getBlockState(suelo);
        if (peligro(s) || nivel.getFluidState(suelo).is(FluidTags.LAVA)) return false;
        if (!nivel.getFluidState(p).isEmpty()) return true; // nadando
        return !s.getCollisionShape(nivel, suelo).isEmpty();
    }

    private static boolean peligro(BlockState s) {
        return s.is(BlockTags.FIRE) || s.is(Blocks.CACTUS) || s.is(Blocks.SWEET_BERRY_BUSH)
            || s.is(Blocks.COBWEB) || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.CAMPFIRE)
            || s.is(Blocks.SOUL_CAMPFIRE) || s.is(Blocks.POWDER_SNOW) || s.is(Blocks.WITHER_ROSE);
    }
}
